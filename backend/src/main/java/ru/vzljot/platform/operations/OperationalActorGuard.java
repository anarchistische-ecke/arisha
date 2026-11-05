package ru.vzljot.platform.operations;

import java.sql.Timestamp;
import java.time.Clock;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.identity.RoleCode;

/** Share the account administration fence; retain exclusive account/session row locks. */
@Component
public class OperationalActorGuard {
    private final JdbcTemplate jdbc;
    private final Clock clock;
    OperationalActorGuard(JdbcTemplate jdbc,Clock clock) {this.jdbc=jdbc;this.clock=clock;}
    @Transactional(propagation=Propagation.MANDATORY)
    public void lock(AuthenticatedUser actor,String permission) {
        if(actor==null)throw new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Требуется вход в систему.");
        // Different operators may edit concurrently. Account administration takes
        // this same fence exclusively, so demotion/revocation still serializes
        // before permission validation and no newly revoked edit can commit.
        jdbc.queryForObject("SELECT pg_advisory_xact_lock_shared(761330182)",Object.class);
        var now=Timestamp.from(clock.instant());
        var users=jdbc.queryForList("""
            SELECT u.id FROM app_user u JOIN application_session s ON s.user_id=u.id
            WHERE u.id=? AND s.id=? AND u.enabled AND NOT u.force_password_change
              AND s.revoked_at IS NULL AND s.idle_expires_at>? AND s.absolute_expires_at>?
            FOR UPDATE OF u,s
            """,actor.userId(),actor.sessionId(),now,now);
        if(users.size()!=1)throw denied();
        var roles=jdbc.queryForList("SELECT role_code FROM user_role WHERE user_id=?",String.class,actor.userId());
        if(roles.stream().map(RoleCode::valueOf).noneMatch(role->role.permissions().contains(permission)))throw denied();
    }
    private ApiException denied() {return new ApiException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Недостаточно прав для изменения данных.");}
}
