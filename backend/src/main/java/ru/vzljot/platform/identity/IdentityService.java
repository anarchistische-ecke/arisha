package ru.vzljot.platform.identity;

import static java.util.stream.Collectors.toUnmodifiableSet;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;

@Service
public class IdentityService {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final IdentityRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final IdentityProperties properties;
    private final Clock clock;
    private final String dummyPasswordHash;
    private final TransactionTemplate loginTransactions;
    private final LoginSourceThrottle sourceThrottle;

    IdentityService(IdentityRepository repository, PasswordEncoder passwordEncoder,
                    IdentityProperties properties, Clock clock, PlatformTransactionManager transactionManager,
                    LoginSourceThrottle sourceThrottle) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
        this.clock = clock;
        this.sourceThrottle = sourceThrottle;
        this.dummyPasswordHash = passwordEncoder.encode(randomToken());
        this.loginTransactions = new TransactionTemplate(transactionManager);
        this.loginTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public LoginResult login(String username, String password, String ipAddress, String userAgent) {
        var normalized = normalizeUsername(username);
        if (normalized.length() > 120) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Логин не должен превышать 120 символов.");
        }
        var allowed = sourceThrottle.reserve(ipAddress);
        // A rejected attempt is a committed security outcome. Throw only after commit.
        var outcome = loginTransactions.execute(status -> {
            if (!allowed) {
                repository.auditLogin(normalized, null, "FAILED_SOURCE_THROTTLED", ipAddress, userAgent);
                return new LoginOutcome(null, new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_SOURCE_THROTTLED",
                        "Слишком много попыток входа с этого адреса. Повторите попытку через несколько минут."));
            }
            return loginAttempt(normalized, password, ipAddress, userAgent);
        });
        if (outcome.rejection() != null) throw outcome.rejection();
        return outcome.result();
    }

    private LoginOutcome loginAttempt(String normalized, String password, String ipAddress, String userAgent) {
        var user = repository.findUserForUpdate(normalized);
        if (user.isEmpty()) {
            passwordEncoder.matches(password, dummyPasswordHash);
            repository.auditLogin(normalized, null, "FAILED_UNKNOWN_USER", ipAddress, userAgent);
            return new LoginOutcome(null, invalidCredentials());
        }
        var found = user.orElseThrow();
        var now = clock.instant();
        if (!found.enabled()) {
            passwordEncoder.matches(password, dummyPasswordHash);
            repository.auditLogin(normalized, found.id(), "FAILED_DISABLED", ipAddress, userAgent);
            return new LoginOutcome(null, invalidCredentials());
        }
        if (found.lockedUntil() != null && found.lockedUntil().isAfter(now)) {
            repository.auditLogin(normalized, found.id(), "FAILED_LOCKED", ipAddress, userAgent);
            return new LoginOutcome(null, new ApiException(HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_TEMPORARILY_LOCKED",
                    "Учетная запись временно заблокирована. Повторите попытку позже."));
        }
        if (!passwordEncoder.matches(password, found.passwordHash())) {
            var nextCount = (found.lockedUntil() != null ? 0 : found.failedLoginCount()) + 1;
            var lockUntil = nextCount >= properties.maxFailedLogins() ? now.plus(properties.lockDuration()) : null;
            repository.recordFailedLogin(found, nextCount, lockUntil);
            repository.auditLogin(normalized, found.id(), lockUntil == null ? "FAILED_PASSWORD" : "LOCKED", ipAddress, userAgent);
            return new LoginOutcome(null, invalidCredentials());
        }
        repository.clearFailedLogins(found.id());
        var result = createSession(found, ipAddress, userAgent);
        repository.auditLogin(normalized, found.id(), "SUCCEEDED", ipAddress, userAgent);
        return new LoginOutcome(result, null);
    }

    private LoginResult createSession(IdentityRepository.UserRow user, String ipAddress, String userAgent) {
        var now = clock.instant();
        var token = randomToken();
        var sessionId = UUID.randomUUID();
        repository.createSession(sessionId, Sha256.hex(token), user.id(), now,
                now.plus(properties.idleTimeout()), now.plus(properties.absoluteTimeout()),
                IdentityRepository.safe(ipAddress, 64), IdentityRepository.safe(userAgent, 500));
        return new LoginResult(token, principal(user, sessionId));
    }

    private record LoginOutcome(LoginResult result, ApiException rejection) {}

    @Transactional
    public Optional<AuthenticatedUser> authenticate(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        var now = clock.instant();
        return repository.findActiveSession(Sha256.hex(token), now).map(session -> {
            var nextIdleExpiry = min(now.plus(properties.idleTimeout()), session.absoluteExpiresAt());
            repository.touchSession(session.sessionId(), nextIdleExpiry);
            var roles = repository.roles(session.userId());
            return new AuthenticatedUser(session.userId(), session.sessionId(), session.username(),
                    session.displayName(), roles, permissions(roles), session.forcePasswordChange());
        });
    }

    /** Streaming guards recheck the current session/roles without extending idle expiry. */
    @Transactional(readOnly = true)
    public Optional<AuthenticatedUser> currentSession(UUID sessionId) {
        return repository.findActiveSession(sessionId, clock.instant()).map(session -> {
            var roles = repository.roles(session.userId());
            return new AuthenticatedUser(session.userId(), session.sessionId(), session.username(),
                    session.displayName(), roles, permissions(roles), session.forcePasswordChange());
        });
    }

    @Transactional
    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            repository.revokeSession(Sha256.hex(token), "USER_LOGOUT");
        }
    }

    @Transactional
    public LoginResult changePassword(AuthenticatedUser principal, String currentPassword, String newPassword,
                                      String currentToken, String ipAddress, String userAgent) {
        validateNewPassword(newPassword);
        var user = repository.findUserForUpdate(principal.userId()).orElseThrow(this::invalidCredentials);
        if (!passwordEncoder.matches(currentPassword, user.passwordHash())) {
            throw invalidCredentials();
        }
        if (passwordEncoder.matches(newPassword, user.passwordHash())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_UNCHANGED",
                    "Новый пароль должен отличаться от текущего.");
        }
        repository.changePassword(user.id(), passwordEncoder.encode(newPassword));
        repository.revokeUserSessions(user.id(), "PASSWORD_CHANGED");
        repository.auditLogin(user.username(), user.id(), "PASSWORD_CHANGED", ipAddress, userAgent);
        repository.clearFailedLogins(user.id());
        return createSession(repository.findUser(user.id()).orElseThrow(), ipAddress, userAgent);
    }

    @Transactional
    public ReauthenticationResult reauthenticate(AuthenticatedUser principal, String password, String action) {
        var user = repository.findUser(principal.userId()).orElseThrow(this::invalidCredentials);
        if (!passwordEncoder.matches(password, user.passwordHash())) {
            throw invalidCredentials();
        }
        var rawProof = randomToken();
        var now = clock.instant();
        var expiresAt = now.plus(properties.reauthenticationTimeout());
        repository.createReauthenticationProof(UUID.randomUUID(), Sha256.hex(rawProof), principal.sessionId(),
                action, now, expiresAt);
        return new ReauthenticationResult(rawProof, action, expiresAt);
    }

    private AuthenticatedUser principal(IdentityRepository.UserRow user, UUID sessionId) {
        var roles = repository.roles(user.id());
        return new AuthenticatedUser(user.id(), sessionId, user.username(), user.displayName(), roles,
                permissions(roles), user.forcePasswordChange());
    }

    private Set<String> permissions(Set<RoleCode> roles) {
        return roles.stream().flatMap(role -> role.permissions().stream()).collect(toUnmodifiableSet());
    }

    private String normalizeUsername(String username) {
        return username == null ? "" : username.strip().toLowerCase(Locale.ROOT);
    }

    private void validateNewPassword(String password) {
        if (password == null || password.codePointCount(0, password.length()) < 12) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "PASSWORD_TOO_SHORT",
                    "Пароль должен содержать не менее 12 символов.");
        }
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "Неверный логин или пароль.");
    }

    private String randomToken() {
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private Instant min(Instant left, Instant right) {
        return left.isBefore(right) ? left : right;
    }

    public record LoginResult(String token, AuthenticatedUser user) {}
    public record ReauthenticationResult(String proof, String action, Instant expiresAt) {}
}
