package ru.vzljot.platform.operations;

import static ru.vzljot.platform.operations.OperationalProfileModels.*;
import java.sql.Timestamp;
import java.text.Normalizer;
import java.time.Clock;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.history.HistoryWriter;
import ru.vzljot.platform.identity.AuthenticatedUser;

@Service
@PreAuthorize("hasAuthority('inventory.read')")
public class OperationalDictionaryService {
    static final Set<String> DICTIONARIES=java.util.stream.Stream.concat(OperationalProfileFields.DICTIONARIES.stream(),
        java.util.stream.Stream.of("issueCategory","issueProcurement")).collect(java.util.stream.Collectors.toUnmodifiableSet());
    private final JdbcTemplate jdbc;
    private final OperationalActorGuard actors;
    private final HistoryWriter history;
    private final Clock clock;
    OperationalDictionaryService(JdbcTemplate jdbc,OperationalActorGuard actors,HistoryWriter history,Clock clock) {
        this.jdbc=jdbc;this.actors=actors;this.history=history;this.clock=clock;
    }
    public Dictionaries list() {
        return new Dictionaries(jdbc.query("SELECT * FROM operational_dictionary ORDER BY dictionary_key,entry_code",(rs,n)->
            new DictionaryEntry(rs.getString("dictionary_key"),rs.getString("entry_code"),rs.getString("label"),rs.getBoolean("active"),rs.getInt("version"),rs.getTimestamp("updated_at").toInstant())));
    }
    @Transactional
    @PreAuthorize("hasAuthority('dictionaries.manage')")
    public DictionaryEntry save(AuthenticatedUser actor,String dictionary,String code,DictionaryEdit request) {
        actors.lock(actor,"dictionaries.manage");
        if(!DICTIONARIES.contains(dictionary) || code==null || !code.matches("[A-Z][A-Z0-9_]{0,63}") || request==null
            || request.label()==null || request.label().isBlank() || request.label().length()>300 || request.label().indexOf('\0')>=0
            || request.active()==null || request.reason()==null || request.reason().isBlank() || request.reason().length()>2000 || request.reason().indexOf('\0')>=0
            || request.expectedVersion()!=null && request.expectedVersion()<0)throw invalid();
        if(dictionary.equals("portalLoaded") && !Set.of("YES","NO","UNKNOWN").contains(code))throw invalid();
        var before=find(dictionary,code);
        if(before==null && request.expectedVersion()!=null || before!=null && !Objects.equals(request.expectedVersion(),before.version()))
            throw ApiException.conflict("DICTIONARY_VERSION_CONFLICT","Справочник изменён. Сравните актуальное значение с вашим.",before);
        var label=request.label().strip();var normalized=normalize(label);
        if(Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operational_dictionary WHERE dictionary_key=? AND normalized_label=? AND entry_code<>?)",Boolean.class,dictionary,normalized,code)))
            throw new ApiException(HttpStatus.CONFLICT,"DICTIONARY_LABEL_EXISTS","Такое название уже есть в справочнике.");
        if(before!=null && before.label().equals(label) && before.active()==request.active())return before;
        var now=Timestamp.from(clock.instant());
        jdbc.update("""
            INSERT INTO operational_dictionary(dictionary_key,entry_code,label,normalized_label,active,updated_by,created_at,updated_at)
            VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(dictionary_key,entry_code) DO UPDATE SET
              label=excluded.label,normalized_label=excluded.normalized_label,active=excluded.active,
              updated_by=excluded.updated_by,updated_at=excluded.updated_at,version=operational_dictionary.version+1
            """,dictionary,code,label,normalized,request.active(),actor.userId(),now,now);
        var after=find(dictionary,code);var instant=clock.instant();
        var id=UUID.nameUUIDFromBytes(("operational-dictionary/"+dictionary+"/"+code).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        history.record(new HistoryWriter.Change("OPERATIONAL_DICTIONARY",id,"OPERATIONAL_DICTIONARY_CHANGED","APPLICATION",actor.userId(),instant,"EXACT",null,instant,
            before,after,Map.of("reason",request.reason().strip()),Map.of()));
        return after;
    }
    public DictionaryEntry find(String dictionary,String code) {
        return jdbc.query("SELECT * FROM operational_dictionary WHERE dictionary_key=? AND entry_code=?",(rs,n)->
            new DictionaryEntry(dictionary,code,rs.getString("label"),rs.getBoolean("active"),rs.getInt("version"),rs.getTimestamp("updated_at").toInstant()),dictionary,code).stream().findFirst().orElse(null);
    }
    public boolean active(String dictionary,String code) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operational_dictionary WHERE dictionary_key=? AND entry_code=? AND active)",Boolean.class,dictionary,code));
    }
    static String normalize(String label) {return Normalizer.normalize(label,Normalizer.Form.NFKC).strip().replaceAll("(?U)\\s+"," ").toLowerCase(Locale.ROOT);}
    private ApiException invalid() {return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,"DICTIONARY_INVALID","Проверьте справочник, код, название, версию и причину изменения.");}
}
