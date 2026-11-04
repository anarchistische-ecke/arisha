package ru.vzljot.platform.identity;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonAlias;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.history.HistoryWriter;
import tools.jackson.databind.ObjectMapper;

@Service
@PreAuthorize("hasAuthority('users.manage')")
public class UserAdministrationService {
    private final JdbcTemplate jdbc;
    private final IdentityRepository identity;
    private final PasswordEncoder encoder;
    private final HistoryWriter history;
    private final Clock clock;
    private final ObjectMapper json;
    private final PasswordPolicy passwordPolicy;
    private static final String SELECT = """
        SELECT u.id,u.username,u.display_name,u.enabled,u.force_password_change,u.version,u.locked_until,u.created_at,u.updated_at,
          coalesce((SELECT array_agg(r.role_code ORDER BY r.role_code) FROM user_role r WHERE r.user_id=u.id),'{}'::varchar[]) roles,
          (SELECT count(*) FROM application_session s WHERE s.user_id=u.id AND s.revoked_at IS NULL
             AND s.idle_expires_at>? AND s.absolute_expires_at>?) active_sessions
        FROM app_user u
        """;
    UserAdministrationService(JdbcTemplate jdbc, IdentityRepository identity, PasswordEncoder encoder,
                              HistoryWriter history, Clock clock, ObjectMapper json, PasswordPolicy passwordPolicy) {
        this.jdbc=jdbc;this.identity=identity;this.encoder=encoder;this.history=history;this.clock=clock;this.json=json;
        this.passwordPolicy=passwordPolicy;
    }
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Account(UUID id,String username,String displayName,boolean enabled,boolean forcePasswordChange,
                          Set<RoleCode> roles,int version,Instant lockedUntil,@JsonAlias("activeSessions") int activeSessionCount,Instant createdAt,Instant updatedAt) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Page(List<Account> items,String nextCursor) {}
    public record Create(String username,String displayName,String temporaryPassword,Set<RoleCode> roles,String reason,String reauthenticationProof) {
        @Override public String toString() { return "Create[credentials redacted]"; }
    }
    public record Update(Integer expectedVersion,String displayName,Boolean enabled,Set<RoleCode> roles,String reason,String reauthenticationProof) {
        @Override public String toString() { return "Update[proof redacted]"; }
    }
    public record Reset(Integer expectedVersion,String temporaryPassword,String reason,String reauthenticationProof) {
        @Override public String toString() { return "Reset[credentials redacted]"; }
    }
    public record Revoke(Integer expectedVersion,String reason,String reauthenticationProof) {
        @Override public String toString() { return "Revoke[proof redacted]"; }
    }
    public record Audit(UUID id,String eventType,Instant occurredAt,String actorName,String reason,Account beforeValues,Account afterValues) {}
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AuditPage(List<Audit> items,String nextCursor) {}

    @Transactional(readOnly=true)
    public Page list(AuthenticatedUser actor,String query,String cursor,int limit) {
        requireAdmin(actor);bound(limit);var q=query==null?"":query.strip().toLowerCase(Locale.ROOT);text(q,120,true);
        var args=new ArrayList<Object>(List.of(ts(clock.instant()),ts(clock.instant())));
        var sql=SELECT+" WHERE (lower(u.username) LIKE ? ESCAPE '!' OR lower(u.display_name) LIKE ? ESCAPE '!')";
        var pattern="%"+q.replace("!","!!").replace("%","!%").replace("_","!_")+"%";args.add(pattern);args.add(pattern);
        if(cursor!=null && !cursor.isBlank()) {
            var fields=decode(cursor,3);if(!fields[0].equals(Sha256.hex(q)))throw invalidCursor();
            UUID id;try{id=UUID.fromString(fields[2]);}catch(IllegalArgumentException ex){throw invalidCursor();}
            sql+=" AND (lower(u.username),u.id)>(?,?)";args.add(fields[1]);args.add(id);
        }
        args.add(limit+1);var items=jdbc.query(sql+" ORDER BY lower(u.username),u.id LIMIT ?",this::account,args.toArray());
        var shown=List.copyOf(items.subList(0,Math.min(limit,items.size())));var last=shown.isEmpty()?null:shown.getLast();
        return new Page(shown,items.size()>limit?encode(Sha256.hex(q),last.username().toLowerCase(Locale.ROOT),last.id().toString()):null);
    }
    @Transactional(readOnly=true)
    public Account get(AuthenticatedUser actor,UUID id) { requireAdmin(actor);return load(id); }

    @Transactional
    public Account create(AuthenticatedUser actor,Create input) {
        lock(actor);var username=input.username()==null?"":input.username().strip().toLowerCase(Locale.ROOT);
        if(!username.matches("[\\p{L}\\p{N}._@-]{1,120}"))throw invalid("Логин: от 1 до 120 букв, цифр или . _ @ -.");
        text(input.displayName(),200,false);roles(input.roles());text(input.reason(),500,false);password(input.temporaryPassword());
        if(identity.findUser(username).isPresent())throw conflict("USERNAME_EXISTS","Такой логин уже существует.");
        consume(actor,input.reauthenticationProof());var id=UUID.randomUUID();var now=ts(clock.instant());
        jdbc.update("""
            INSERT INTO app_user(id,username,display_name,password_hash,enabled,force_password_change,password_changed_at,created_at,updated_at)
            VALUES (?,?,?,?,true,true,?,?,?)
            """,id,username,input.displayName().strip(),encoder.encode(input.temporaryPassword()),now,now,now);
        grant(id,input.roles(),actor);var after=load(id);record(actor,id,"USER_CREATED",input.reason(),null,after);return after;
    }
    @Transactional
    public Account update(AuthenticatedUser actor,UUID id,Update input) {
        lock(actor);var before=target(id,input.expectedVersion());text(input.displayName(),200,false);roles(input.roles());text(input.reason(),500,false);
        if(input.enabled()==null)throw invalid("Укажите состояние учётной записи.");
        var rolesChanged=!input.roles().equals(before.roles());
        if(id.equals(actor.userId()) && (!input.enabled() || rolesChanged))throw conflict("SELF_ACCOUNT_PROTECTED","Нельзя отключить себя или изменить собственные роли.");
        if(before.enabled() && before.roles().contains(RoleCode.ADMINISTRATOR) && (!input.enabled() || !input.roles().contains(RoleCode.ADMINISTRATOR))
            && jdbc.queryForObject("SELECT count(*) FROM app_user u JOIN user_role r ON r.user_id=u.id WHERE u.enabled AND r.role_code='ADMINISTRATOR'",Integer.class)<=1)
            throw conflict("LAST_ADMINISTRATOR_REQUIRED","Нужен хотя бы один включённый администратор.");
        consume(actor,input.reauthenticationProof());
        jdbc.update("UPDATE app_user SET display_name=?,enabled=?,updated_at=?,version=version+1 WHERE id=?",input.displayName().strip(),input.enabled(),ts(clock.instant()),id);
        if(rolesChanged){jdbc.update("DELETE FROM user_role WHERE user_id=?",id);grant(id,input.roles(),actor);}
        if(rolesChanged || input.enabled()!=before.enabled())identity.revokeUserSessions(id,"ADMIN_ACCOUNT_CHANGED");
        var after=load(id);record(actor,id,"USER_UPDATED",input.reason(),before,after);return after;
    }
    @Transactional
    public Account reset(AuthenticatedUser actor,UUID id,Reset input) {
        lock(actor);var before=target(id,input.expectedVersion());text(input.reason(),500,false);password(input.temporaryPassword());
        if(id.equals(actor.userId()))throw conflict("SELF_ACCOUNT_PROTECTED","Для собственного пароля используйте смену пароля.");
        var current=identity.findUser(id).orElseThrow();
        if(encoder.matches(input.temporaryPassword(),current.passwordHash()))throw invalid("Временный пароль должен отличаться от текущего.");
        consume(actor,input.reauthenticationProof());
        jdbc.update("""
            UPDATE app_user SET password_hash=?,force_password_change=true,failed_login_count=0,locked_until=NULL,
                password_changed_at=?,updated_at=?,version=version+1 WHERE id=?
            """,encoder.encode(input.temporaryPassword()),ts(clock.instant()),ts(clock.instant()),id);
        identity.revokeUserSessions(id,"ADMIN_PASSWORD_RESET");var after=load(id);record(actor,id,"USER_PASSWORD_RESET",input.reason(),before,after);return after;
    }
    @Transactional
    public Account revoke(AuthenticatedUser actor,UUID id,Revoke input) {
        lock(actor);var before=target(id,input.expectedVersion());text(input.reason(),500,false);consume(actor,input.reauthenticationProof());
        identity.revokeUserSessions(id,"ADMIN_SESSIONS_REVOKED");
        jdbc.update("UPDATE app_user SET updated_at=?,version=version+1 WHERE id=?",ts(clock.instant()),id);
        var after=load(id);record(actor,id,"USER_SESSIONS_REVOKED",input.reason(),before,after);return after;
    }
    @Transactional(readOnly=true)
    public AuditPage audit(AuthenticatedUser actor,UUID id,String cursor,int limit) {
        requireAdmin(actor);bound(limit);load(id);
        var args=new ArrayList<Object>();args.add(id);
        var where=" WHERE e.entity_type='USER' AND e.entity_id=? AND e.source='APPLICATION' AND e.event_type IN ('USER_CREATED','USER_UPDATED','USER_PASSWORD_RESET','USER_SESSIONS_REVOKED')";
        if(cursor!=null && !cursor.isBlank()) {
            var f=decode(cursor,3);if(!f[0].equals(id.toString()))throw invalidCursor();
            try{args.add(ts(Instant.parse(f[1])));args.add(UUID.fromString(f[2]));}catch(IllegalArgumentException ex){throw invalidCursor();}
            where+=" AND (e.occurred_at,e.id)<(?,?)";
        }
        args.add(limit+1);
        var items=jdbc.query("SELECT e.id,e.event_type,e.occurred_at,u.display_name actor_name,e.metadata->>'reason' reason,e.before_values::text,e.after_values::text FROM change_event e LEFT JOIN app_user u ON u.id=e.actor_user_id"+where+" ORDER BY e.occurred_at DESC,e.id DESC LIMIT ?",
            (rs,n)->new Audit(rs.getObject("id",UUID.class),rs.getString("event_type"),rs.getTimestamp("occurred_at").toInstant(),rs.getString("actor_name"),rs.getString("reason"),readAccount(rs.getString("before_values")),readAccount(rs.getString("after_values"))),args.toArray());
        var shown=List.copyOf(items.subList(0,Math.min(limit,items.size())));var last=shown.isEmpty()?null:shown.getLast();
        return new AuditPage(shown,items.size()>limit?encode(id.toString(),last.occurredAt().toString(),last.id().toString()):null);
    }
    private void requireAdmin(AuthenticatedUser actor) {
        var session=actor==null?Optional.<IdentityRepository.SessionRow>empty():identity.findActiveSession(actor.sessionId(),clock.instant());
        if(session.isEmpty())throw new ApiException(HttpStatus.UNAUTHORIZED,"AUTHENTICATION_REQUIRED","Требуется вход в систему.");
        if(session.get().forcePasswordChange())throw new ApiException(HttpStatus.FORBIDDEN,"PASSWORD_CHANGE_REQUIRED","Смените временный пароль.");
        if(!session.get().userId().equals(actor.userId()) || !identity.roles(actor.userId()).contains(RoleCode.ADMINISTRATOR))
            throw new ApiException(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Недостаточно прав.");
    }
    private void lock(AuthenticatedUser actor) {
        // Serialize account administration before taking user rows: prevents mutual demotion/disable races.
        if(actor==null)requireAdmin(null);
        jdbc.execute("SELECT pg_advisory_xact_lock(761330182)");
        identity.findUserForUpdate(actor.userId());
        jdbc.queryForList("SELECT id FROM application_session WHERE id=? FOR UPDATE",UUID.class,actor.sessionId());
        requireAdmin(actor);
    }
    private Account target(UUID id,Integer version) {
        if(version==null || version<0)throw invalid("Укажите текущую версию учётной записи.");
        identity.findUserForUpdate(id).orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"USER_NOT_FOUND","Учётная запись не найдена."));
        var current=load(id);if(current.version()!=version)throw conflict("VERSION_CONFLICT","Учётная запись изменилась. Обновите сведения.");return current;
    }
    private void consume(AuthenticatedUser actor,String proof) {
        if(proof==null || proof.length()>200 || jdbc.update("UPDATE reauthentication_proof SET consumed_at=? WHERE proof_hash=? AND session_id=? AND action='users.manage' AND consumed_at IS NULL AND expires_at>?",
            ts(clock.instant()),Sha256.hex(proof),actor.sessionId(),ts(clock.instant()))!=1)
            throw new ApiException(HttpStatus.FORBIDDEN,"REAUTHENTICATION_REQUIRED","Повторно подтвердите пароль администратора.");
    }
    private void grant(UUID id,Set<RoleCode> roles,AuthenticatedUser actor) {
        for(var role:roles)jdbc.update("INSERT INTO user_role(user_id,role_code,granted_at,granted_by) VALUES (?,?,?,?)",id,role.name(),ts(clock.instant()),actor.userId());
    }
    private Account load(UUID id) {
        return jdbc.query(SELECT+" WHERE u.id=?",this::account,ts(clock.instant()),ts(clock.instant()),id).stream().findFirst()
            .orElseThrow(()->new ApiException(HttpStatus.NOT_FOUND,"USER_NOT_FOUND","Учётная запись не найдена."));
    }
    private Account account(ResultSet rs,int row)throws SQLException {
        var roles=EnumSet.noneOf(RoleCode.class);var array=rs.getArray("roles");
        try{for(var value:(String[])array.getArray())roles.add(RoleCode.valueOf(value));}finally{array.free();}
        var locked=rs.getTimestamp("locked_until");
        return new Account(rs.getObject("id",UUID.class),rs.getString("username"),rs.getString("display_name"),rs.getBoolean("enabled"),rs.getBoolean("force_password_change"),Set.copyOf(roles),rs.getInt("version"),locked==null?null:locked.toInstant(),rs.getInt("active_sessions"),rs.getTimestamp("created_at").toInstant(),rs.getTimestamp("updated_at").toInstant());
    }
    private void record(AuthenticatedUser actor,UUID id,String type,String reason,Account before,Account after) {
        var now=clock.instant();history.record(new HistoryWriter.Change("USER",id,type,"APPLICATION",actor.userId(),now,"EXACT",null,now,before,after,Map.of("reason",reason.strip()),Map.of()));
    }
    private Account readAccount(String value) { return value==null?null:json.readValue(value,Account.class); }
    private void bound(int limit){if(limit<1||limit>100)throw invalid("Размер страницы от 1 до 100.");}
    private void roles(Set<RoleCode> roles){if(roles==null||roles.isEmpty()||roles.stream().anyMatch(Objects::isNull))throw invalid("Выберите хотя бы одну допустимую роль.");}
    private void text(String value,int max,boolean blank){if(value==null||(!blank&&value.isBlank())||value.length()>max||value.codePoints().anyMatch(Character::isISOControl))throw invalid("Проверьте длину и формат текстовых полей.");}
    private void password(String value){passwordPolicy.validate(value);}
    private Timestamp ts(Instant value){return Timestamp.from(value);}
    private String encode(String...values){return Base64.getUrlEncoder().withoutPadding().encodeToString(String.join("\n",values).getBytes(StandardCharsets.UTF_8));}
    private String[] decode(String cursor,int count){try{if(cursor.length()>1500)throw invalidCursor();var f=new String(Base64.getUrlDecoder().decode(cursor),StandardCharsets.UTF_8).split("\n",-1);if(f.length!=count)throw invalidCursor();return f;}catch(IllegalArgumentException ex){throw invalidCursor();}}
    private ApiException invalidCursor(){return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_CURSOR","Некорректный курсор.");}
    private ApiException invalid(String message){return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_FAILED",message);}
    private ApiException conflict(String code,String message){return new ApiException(HttpStatus.CONFLICT,code,message);}
}
