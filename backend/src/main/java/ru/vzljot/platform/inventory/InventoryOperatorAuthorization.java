package ru.vzljot.platform.inventory;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.IdentityService;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

/** Current-session permission and one-use action proof, committed with control transitions. */
@Service
@InventoryRuntime
class InventoryOperatorAuthorization {
    private final JdbcTemplate jdbc;private final IdentityService identity;private final Clock clock;
    InventoryOperatorAuthorization(JdbcTemplate jdbc,IdentityService identity,Clock clock) {this.jdbc=jdbc;this.identity=identity;this.clock=clock;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void consume(AuthenticatedUser actor,String proof,String action,String reason) {
        if(actor==null || actor.forcePasswordChange()) throw denied();
        if(reason==null || reason.isBlank() || reason.length()>500 || reason.chars().anyMatch(c->c<32))
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_FAILED","Укажите причину операции (до 500 символов).");
        // Match account-administration lock ordering; role/session revocation cannot race this mutation.
        jdbc.execute("SELECT pg_advisory_xact_lock(761330182)");
        jdbc.queryForList("SELECT id FROM app_user WHERE id=? FOR UPDATE",actor.userId());
        jdbc.queryForList("SELECT id FROM application_session WHERE id=? FOR UPDATE",actor.sessionId());
        var current=identity.currentSession(actor.sessionId()).orElseThrow(InventoryOperatorAuthorization::denied);
        if(!current.userId().equals(actor.userId()) || current.forcePasswordChange()
                || !current.permissions().contains("integrations.manage")) throw denied();
        if(proof==null || proof.isBlank() || proof.length()>200 || jdbc.update("""
            UPDATE reauthentication_proof SET consumed_at=? WHERE proof_hash=? AND session_id=? AND action=?
                AND consumed_at IS NULL AND expires_at>?
            """,Timestamp.from(clock.instant()),Sha256.hex(proof),actor.sessionId(),action,Timestamp.from(clock.instant()))!=1)
            throw new ApiException(HttpStatus.FORBIDDEN,"REAUTHENTICATION_REQUIRED","Подтвердите пароль для этой операции.");
    }
    @Transactional(propagation=Propagation.REQUIRES_NEW)
    public void consumeRefresh(AuthenticatedUser actor,String proof,String reason) { consume(actor,proof,"inventory.refresh",reason); }
    private static ApiException denied() {return new ApiException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Недостаточно прав для управления интеграцией.");}
}
