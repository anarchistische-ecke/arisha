package ru.vzljot.platform.identity;

import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;

@Component
public class ActionReauthenticationProofs {
    private final JdbcTemplate jdbc;

    ActionReauthenticationProofs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Instant consume(AuthenticatedUser actor, String action, String proof, Instant now) {
        if (proof == null || proof.isBlank() || proof.length() > 200) throw required();
        var time = Timestamp.from(now);
        return jdbc.query("""
            UPDATE reauthentication_proof SET consumed_at=? WHERE proof_hash=? AND session_id=? AND action=?
            AND consumed_at IS NULL AND created_at<=? AND expires_at>?
            RETURNING created_at
            """, (rs, row) -> rs.getTimestamp(1).toInstant(), time, Sha256.hex(proof), actor.sessionId(),
            action, time, time).stream().findFirst().orElseThrow(ActionReauthenticationProofs::required);
    }

    private static ApiException required() {
        return new ApiException(HttpStatus.FORBIDDEN, "REAUTHENTICATION_REQUIRED", "Подтвердите пароль для этой операции.");
    }
}
