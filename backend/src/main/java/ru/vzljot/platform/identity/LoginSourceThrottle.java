package ru.vzljot.platform.identity;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Locale;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.Sha256;

@Service
class LoginSourceThrottle {
    private final JdbcTemplate jdbc;
    private final LoginThrottleProperties properties;
    private final Clock clock;

    LoginSourceThrottle(JdbcTemplate jdbc, LoginThrottleProperties properties, Clock clock) {
        this.jdbc = jdbc;
        this.properties = properties;
        this.clock = clock;
    }

    // Reserve before hashing a password. The short, independent transaction releases
    // the source row lock before authentication and survives a later login rollback.
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean reserve(String ipAddress) {
        var source = ipAddress == null || ipAddress.isBlank() ? "unknown" : ipAddress.strip().toLowerCase(Locale.ROOT);
        var now = Timestamp.from(clock.instant());
        var expiry = Timestamp.from(now.toInstant().plus(properties.window()));
        return !jdbc.query("""
                INSERT INTO login_source_throttle(source_hash, window_expires_at, attempt_count)
                VALUES (?, ?, 1)
                ON CONFLICT (source_hash) DO UPDATE SET
                    window_expires_at = CASE WHEN login_source_throttle.window_expires_at <= ?
                        THEN EXCLUDED.window_expires_at ELSE login_source_throttle.window_expires_at END,
                    attempt_count = CASE WHEN login_source_throttle.window_expires_at <= ?
                        THEN 1 ELSE login_source_throttle.attempt_count + 1 END
                WHERE login_source_throttle.window_expires_at <= ? OR login_source_throttle.attempt_count < ?
                RETURNING attempt_count
                """, (rs, row) -> rs.getInt(1), Sha256.hex(source), expiry, now, now, now,
                properties.maxAttempts()).isEmpty();
    }

    @Scheduled(fixedDelayString = "${app.security.login-source.cleanup-delay-ms:60000}",
            initialDelayString = "${app.security.login-source.cleanup-delay-ms:60000}")
    @Transactional
    public void cleanup() {
        // Bounded maintenance; skip rows reserved by concurrent login transactions.
        jdbc.update("""
                DELETE FROM login_source_throttle WHERE source_hash IN (
                    SELECT source_hash FROM login_source_throttle WHERE window_expires_at <= ?
                    ORDER BY window_expires_at, source_hash LIMIT 5000 FOR UPDATE SKIP LOCKED
                )
                """, Timestamp.from(clock.instant()));
    }
}
