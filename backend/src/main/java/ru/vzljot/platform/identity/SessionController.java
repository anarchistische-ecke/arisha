package ru.vzljot.platform.identity;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.ResponseStatus;

@RestController
@RequestMapping("/api/v1/session")
class SessionController {
    private final IdentityService identityService;
    private final IdentityProperties properties;
    private final SessionAuthenticationFilter sessionFilter;

    SessionController(IdentityService identityService, IdentityProperties properties,
                      SessionAuthenticationFilter sessionFilter) {
        this.identityService = identityService;
        this.properties = properties;
        this.sessionFilter = sessionFilter;
    }

    @GetMapping
    SessionResponse session(Authentication authentication, CsrfToken csrfToken) {
        csrfToken.getToken();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            return SessionResponse.anonymous();
        }
        return SessionResponse.authenticated(user);
    }

    @PostMapping("/login")
    SessionResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest,
                          HttpServletResponse servletResponse) {
        var result = identityService.login(request.username(), request.password(), clientIp(servletRequest),
                servletRequest.getHeader("User-Agent"));
        setSessionCookie(servletResponse, result.token());
        return SessionResponse.authenticated(result.user());
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(HttpServletRequest request, HttpServletResponse response) {
        identityService.logout(sessionFilter.cookieValue(request));
        clearSessionCookie(response);
    }

    @PostMapping("/change-password")
    SessionResponse changePassword(@Valid @RequestBody ChangePasswordRequest request, Authentication authentication,
                                   HttpServletRequest servletRequest, HttpServletResponse servletResponse) {
        var user = (AuthenticatedUser) authentication.getPrincipal();
        var result = identityService.changePassword(user, request.currentPassword(), request.newPassword(),
                sessionFilter.cookieValue(servletRequest), clientIp(servletRequest),
                servletRequest.getHeader("User-Agent"));
        setSessionCookie(servletResponse, result.token());
        return SessionResponse.authenticated(result.user());
    }

    @PostMapping("/reauthenticate")
    ReauthenticationResponse reauthenticate(@Valid @RequestBody ReauthenticationRequest request,
                                            Authentication authentication) {
        var result = identityService.reauthenticate((AuthenticatedUser) authentication.getPrincipal(),
                request.password(), request.action());
        return new ReauthenticationResponse(result.proof(), result.action(), result.expiresAt());
    }

    private void setSessionCookie(HttpServletResponse response, String value) {
        var cookie = ResponseCookie.from(properties.cookieName(), value)
                .httpOnly(true).secure(properties.secureCookie()).sameSite("Lax").path("/")
                .maxAge(properties.absoluteTimeout()).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearSessionCookie(HttpServletResponse response) {
        var cookie = ResponseCookie.from(properties.cookieName(), "")
                .httpOnly(true).secure(properties.secureCookie()).sameSite("Lax").path("/").maxAge(0).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private String clientIp(HttpServletRequest request) {
        // ForwardedHeaderFilter resolves the address supplied by the sole trusted
        // edge proxy. Never independently parse a client-provided header here.
        return request.getRemoteAddr();
    }

    record LoginRequest(@NotBlank @Size(max = 120) String username, @NotBlank String password) {
        @Override public String toString() { return "LoginRequest[credentials redacted]"; }
    }
    record ChangePasswordRequest(@NotBlank String currentPassword, @NotBlank String newPassword) {
        @Override public String toString() { return "ChangePasswordRequest[credentials redacted]"; }
    }
    record ReauthenticationRequest(@NotBlank String password, @NotBlank @Size(max = 100) String action) {
        @Override public String toString() { return "ReauthenticationRequest[credentials redacted]"; }
    }
    record ReauthenticationResponse(String proof, String action, Instant expiresAt) {}

    record SessionResponse(boolean authenticated, String id, String username, String displayName,
                           Set<RoleCode> roles, Set<String> permissions, boolean forcePasswordChange) {
        static SessionResponse anonymous() {
            return new SessionResponse(false, null, null, null, Set.of(), Set.of(), false);
        }

        static SessionResponse authenticated(AuthenticatedUser user) {
            return new SessionResponse(true, user.userId().toString(), user.username(), user.displayName(),
                    user.roles(), user.permissions(), user.forcePasswordChange());
        }
    }
}
