package ru.vzljot.platform.identity;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class IdentityRepository {
    private final JdbcTemplate jdbc;

    IdentityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    Optional<UserRow> findUser(String normalizedUsername) {
        return findUser(normalizedUsername, false);
    }

    Optional<UserRow> findUserForUpdate(String normalizedUsername) {
        return findUser(normalizedUsername, true);
    }

    private Optional<UserRow> findUser(String normalizedUsername, boolean lock) {
        var users = jdbc.query("""
                SELECT id, username, display_name, password_hash, enabled,
                       force_password_change, failed_login_count, locked_until, version
                FROM app_user WHERE lower(username) = ?
                """ + (lock ? " FOR UPDATE" : ""), this::mapUser, normalizedUsername);
        return users.stream().findFirst();
    }

    Optional<UserRow> findUser(UUID id) {
        return findUser(id, false);
    }

    Optional<UserRow> findUserForUpdate(UUID id) {
        return findUser(id, true);
    }

    private Optional<UserRow> findUser(UUID id, boolean lock) {
        var users = jdbc.query("""
                SELECT id, username, display_name, password_hash, enabled,
                       force_password_change, failed_login_count, locked_until, version
                FROM app_user WHERE id = ?
                """ + (lock ? " FOR UPDATE" : ""), this::mapUser, id);
        return users.stream().findFirst();
    }

    Set<RoleCode> roles(UUID userId) {
        var roles = jdbc.queryForList("SELECT role_code FROM user_role WHERE user_id = ?", String.class, userId);
        var result = EnumSet.noneOf(RoleCode.class);
        roles.stream().map(RoleCode::valueOf).forEach(result::add);
        return Set.copyOf(result);
    }

    void recordFailedLogin(UserRow user, int nextCount, Instant lockedUntil) {
        jdbc.update("""
                UPDATE app_user
                SET failed_login_count = ?, locked_until = ?, updated_at = now(), version = version + 1
                WHERE id = ?
                """, nextCount, timestamp(lockedUntil), user.id());
    }

    void clearFailedLogins(UUID userId) {
        jdbc.update("""
                UPDATE app_user SET failed_login_count = 0, locked_until = NULL, updated_at = now(), version = version + 1
                WHERE id = ? AND (failed_login_count <> 0 OR locked_until IS NOT NULL)
                """, userId);
    }

    void createSession(UUID id, String tokenHash, UUID userId, Instant now, Instant idleExpiry,
                       Instant absoluteExpiry, String ipAddress, String userAgent) {
        jdbc.update("""
                INSERT INTO application_session
                    (id, token_hash, user_id, created_at, last_seen_at, idle_expires_at,
                     absolute_expires_at, ip_address, user_agent)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, id, tokenHash, userId, timestamp(now), timestamp(now), timestamp(idleExpiry),
                timestamp(absoluteExpiry), ipAddress, userAgent);
    }

    Optional<SessionRow> findActiveSession(String tokenHash, Instant now) {
        var rows = jdbc.query("""
                SELECT s.id AS session_id, s.user_id, s.absolute_expires_at,
                       u.username, u.display_name, u.enabled, u.force_password_change
                FROM application_session s
                JOIN app_user u ON u.id = s.user_id
                WHERE s.token_hash = ? AND s.revoked_at IS NULL AND s.idle_expires_at > ?
                  AND s.absolute_expires_at > ? AND u.enabled = true
                """, (rs, rowNum) -> new SessionRow(
                        rs.getObject("session_id", UUID.class),
                        rs.getObject("user_id", UUID.class),
                        rs.getTimestamp("absolute_expires_at").toInstant(),
                        rs.getString("username"), rs.getString("display_name"),
                        rs.getBoolean("force_password_change")), tokenHash, timestamp(now), timestamp(now));
        return rows.stream().findFirst();
    }

    Optional<SessionRow> findActiveSession(UUID sessionId, Instant now) {
        return jdbc.query("""
                SELECT s.id AS session_id, s.user_id, s.absolute_expires_at,
                       u.username, u.display_name, u.force_password_change
                FROM application_session s JOIN app_user u ON u.id=s.user_id
                WHERE s.id=? AND s.revoked_at IS NULL AND s.idle_expires_at>?
                  AND s.absolute_expires_at>? AND u.enabled
                """, (rs, row) -> new SessionRow(rs.getObject("session_id", UUID.class),
                rs.getObject("user_id", UUID.class), rs.getTimestamp("absolute_expires_at").toInstant(),
                rs.getString("username"), rs.getString("display_name"), rs.getBoolean("force_password_change")),
                sessionId, timestamp(now), timestamp(now)).stream().findFirst();
    }

    void touchSession(UUID sessionId, Instant idleExpiresAt) {
        jdbc.update("UPDATE application_session SET last_seen_at = now(), idle_expires_at = ? WHERE id = ?",
                timestamp(idleExpiresAt), sessionId);
    }

    void revokeSession(String tokenHash, String reason) {
        jdbc.update("""
                UPDATE application_session SET revoked_at = now(), revoke_reason = ?
                WHERE token_hash = ? AND revoked_at IS NULL
                """, reason, tokenHash);
    }

    void revokeUserSessions(UUID userId, String reason) {
        jdbc.update("""
                UPDATE application_session SET revoked_at = now(), revoke_reason = ?
                WHERE user_id = ? AND revoked_at IS NULL
                """, reason, userId);
    }

    void changePassword(UUID userId, String passwordHash) {
        jdbc.update("""
                UPDATE app_user
                SET password_hash = ?, force_password_change = false, password_changed_at = now(),
                    updated_at = now(), version = version + 1
                WHERE id = ?
                """, passwordHash, userId);
    }

    void createReauthenticationProof(UUID id, String proofHash, UUID sessionId, String action,
                                     Instant createdAt, Instant expiresAt) {
        jdbc.update("""
                INSERT INTO reauthentication_proof(id, proof_hash, session_id, action, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, proofHash, sessionId, action, timestamp(createdAt), timestamp(expiresAt));
    }

    void auditLogin(String username, UUID userId, String outcome, String ipAddress, String userAgent) {
        jdbc.update("""
                INSERT INTO login_audit(id, username_attempted, user_id, outcome, occurred_at, ip_address, user_agent)
                VALUES (?, ?, ?, ?, now(), ?, ?)
                """, UUID.randomUUID(), username, userId, outcome, safe(ipAddress, 64), safe(userAgent, 500));
    }

    boolean userExists() {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM app_user)", Boolean.class));
    }

    void createBootstrapAdmin(UUID id, String username, String displayName, String passwordHash, Instant now) {
        jdbc.update("""
                INSERT INTO app_user
                    (id, username, display_name, password_hash, enabled, force_password_change,
                     password_changed_at, created_at, updated_at)
                VALUES (?, ?, ?, ?, true, true, ?, ?, ?)
                """, id, username, displayName, passwordHash, timestamp(now), timestamp(now), timestamp(now));
        List.of(RoleCode.VIEWER, RoleCode.ADMINISTRATOR).forEach(role -> jdbc.update("""
                INSERT INTO user_role(user_id, role_code, granted_at) VALUES (?, ?, ?)
                """, id, role.name(), timestamp(now)));
    }

    private UserRow mapUser(ResultSet rs, int rowNum) throws SQLException {
        var locked = rs.getTimestamp("locked_until");
        return new UserRow(rs.getObject("id", UUID.class), rs.getString("username"),
                rs.getString("display_name"), rs.getString("password_hash"), rs.getBoolean("enabled"),
                rs.getBoolean("force_password_change"), rs.getInt("failed_login_count"),
                locked == null ? null : locked.toInstant(), rs.getInt("version"));
    }

    static String safe(String value, int maxLength) {
        return value == null ? null : value.substring(0, value.offsetByCodePoints(0, Math.min(maxLength, value.codePointCount(0, value.length()))));
    }

    private Timestamp timestamp(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    record UserRow(UUID id, String username, String displayName, String passwordHash, boolean enabled,
                   boolean forcePasswordChange, int failedLoginCount, Instant lockedUntil, int version) {}

    record SessionRow(UUID sessionId, UUID userId, Instant absoluteExpiresAt, String username,
                      String displayName, boolean forcePasswordChange) {}
}
