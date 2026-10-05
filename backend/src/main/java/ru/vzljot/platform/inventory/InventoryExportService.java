package ru.vzljot.platform.inventory;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.reporting.ArtifactStorage;
import ru.vzljot.platform.reporting.ExportModels.Artifact;
import ru.vzljot.platform.reporting.ExportProperties;
import tools.jackson.databind.ObjectMapper;
import static ru.vzljot.platform.inventory.InventoryExportModels.*;

@Service
@PreAuthorize("hasAuthority('inventory.read')")
class InventoryExportService {
    final InventoryExportRepository jobs;final InventoryExportCapture capture;final ArtifactStorage storage;
    final ObjectMapper json;final Clock clock;final ExportProperties properties;final org.springframework.transaction.support.TransactionTemplate transactions;
    InventoryExportService(InventoryExportRepository jobs,InventoryExportCapture capture,ArtifactStorage storage,
                           ObjectMapper json,Clock clock,ExportProperties properties,org.springframework.transaction.support.TransactionTemplate transactions){
        this.jobs=jobs;this.capture=capture;this.storage=storage;this.json=json;this.clock=clock;this.properties=properties;this.transactions=transactions;
    }
    public Job create(Request request,String key,AuthenticatedUser actor){
        if(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive())
            throw error(HttpStatus.CONFLICT,"EXPORT_TRANSACTION_ACTIVE","Создание экспорта требует отдельной транзакции.");
        guard(actor,false);key(key);var canonical=canonical(request);
        String hash=Sha256.hex("CREATE|"+json.writeValueAsString(canonical));
        var previous=jobs.replay(actor.userId(),key);
        if(previous.isPresent())return replay(previous.get(),hash);
        var snapshot=capture.capture(canonical);
        if(json.writeValueAsBytes(snapshot).length>15*1024*1024)throw error(HttpStatus.UNPROCESSABLE_ENTITY,"DEVICE_EXPORT_TOO_LARGE","Снимок слишком велик; уточните фильтры.");
        if(json.writeValueAsBytes(new Metadata(snapshot.capturedAt(),snapshot.sources())).length>900*1024)throw error(HttpStatus.UNPROCESSABLE_ENTITY,"DEVICE_EXPORT_TOO_LARGE","Слишком много источников в снимке; уточните выбор.");
        String snapshotHash=Sha256.hex(json.writeValueAsString(snapshot));
        return transactions.execute(status->{
            guard(actor,true);jobs.lockRequest(actor.userId(),key);
            var current=jobs.replay(actor.userId(),key);if(current.isPresent())return replay(current.get(),hash);
            jobs.capacity(actor.userId());var now=clock.instant();
            var id=jobs.insert(actor.userId(),key,hash,canonical,snapshot,snapshotHash,now,now.plus(Duration.ofDays(properties.retentionDays())));
            return stored(id).job();
        });
    }

    @Transactional
    public Job retry(UUID id,String key,AuthenticatedUser actor){
        guard(actor,true);key(key);var original=accessible(id,actor);
        String hash=Sha256.hex("RETRY|"+id+"|"+original.requestHash()+"|"+original.job().snapshotSha256());
        jobs.lockRequest(actor.userId(),key);var previous=jobs.replay(actor.userId(),key);
        if(previous.isPresent())return replay(previous.get(),hash);
        if(!List.of("FAILED","CANCELLED").contains(original.job().state()))throw error(HttpStatus.CONFLICT,"EXPORT_NOT_RETRYABLE","Повторить можно ошибочное или отменённое задание.");
        if(!original.job().inputRetainUntil().isAfter(clock.instant())||original.job().inputsExpired())throw error(HttpStatus.GONE,"EXPORT_INPUTS_EXPIRED","Срок хранения снимка истёк. Создайте новый экспорт по текущим данным.");
        var snapshot=jobs.snapshot(id,true);
        if(!Sha256.hex(json.writeValueAsString(snapshot)).equals(original.job().snapshotSha256()))throw error(HttpStatus.CONFLICT,"EXPORT_SNAPSHOT_CHANGED","Снимок не прошёл проверку целостности.");
        jobs.capacity(actor.userId());
        var copy=jobs.insert(actor.userId(),key,hash,original.request(),snapshot,original.job().snapshotSha256(),clock.instant(),original.job().inputRetainUntil());
        return stored(copy).job();
    }
    @Transactional(readOnly=true)
    public Job get(UUID id,AuthenticatedUser actor){guard(actor,false);return accessible(id,actor).job();}
    @Transactional
    public Job cancel(UUID id,AuthenticatedUser actor){
        guard(actor,true);var stored=accessible(id,actor);
        if(stored.job().state().equals("CANCELLED"))return stored.job();
        if(!List.of("QUEUED","RUNNING").contains(stored.job().state()))throw error(HttpStatus.CONFLICT,"EXPORT_NOT_CANCELLABLE","Можно отменить задание в очереди или формирующееся задание.");
        return jobs.cancel(stored,actor.userId());
    }
    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Page list(AuthenticatedUser actor,String scope,String state,String cursor,int limit){
        guard(actor,false);
        if(scope==null||!List.of("mine","all").contains(scope)||limit<1||limit>100||(state!=null&&!List.of("ACTIVE","QUEUED","RUNNING","SUCCEEDED","FAILED","CANCELLED").contains(state)))throw error(HttpStatus.UNPROCESSABLE_ENTITY,"VALIDATION_FAILED","Проверьте фильтры и размер страницы заданий (1–100).");
        boolean all="all".equals(scope);if(all&&!jobs.administrator(actor.userId()))throw denied();
        String prefix="v1."+Sha256.hex(actor.userId()+"|inventory|"+scope+"|"+state)+".";
        Instant before=null;UUID beforeId=null;
        if(cursor!=null)try{
            if(cursor.length()>512||!cursor.startsWith(prefix))throw new IllegalArgumentException();
            var parts=new String(Base64.getUrlDecoder().decode(cursor.substring(prefix.length())),StandardCharsets.UTF_8).split("\\|",-1);
            if(parts.length!=2)throw new IllegalArgumentException();before=Instant.parse(parts[0]);beforeId=UUID.fromString(parts[1]);
        }catch(RuntimeException invalid){throw error(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_CURSOR","Курсор заданий недействителен. Начните с первой страницы.");}
        return jobs.list(actor.userId(),all,state,before,beforeId,limit,job->prefix+Base64.getUrlEncoder().withoutPadding().encodeToString((job.queuedAt()+"|"+job.id()).getBytes(StandardCharsets.UTF_8)));
    }
    @PreAuthorize("hasAuthority('inventory.read') and hasAuthority('reports.download')")
    public Download download(UUID id,AuthenticatedUser actor){
        guard(actor,false);
        var artifact=jobs.artifact(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND","Файл не найден."));
        accessible(artifact.jobId(),actor);var input=storage.verifiedStream(artifact);
        try{jobs.audit(artifact.jobId(),actor.userId(),"INVENTORY_EXPORT_DOWNLOAD_REQUESTED",Map.of("artifactId",id));return new Download(artifact,input);}
        catch(RuntimeException failure){try{input.close();}catch(java.io.IOException ignored){}throw failure;}
    }
    record Download(Artifact artifact,InputStream input){}
    private void guard(AuthenticatedUser actor,boolean lock){
        if(actor==null||actor.forcePasswordChange())throw denied();
        if(lock)jobs.lockActor(actor.userId());if(!jobs.permitted(actor.userId()))throw denied();
    }
    private Stored accessible(UUID id,AuthenticatedUser actor){var stored=stored(id);if(!actor.userId().equals(stored.job().requestedBy())&&!jobs.administrator(actor.userId()))throw denied();return stored;}
    private Stored stored(UUID id){return jobs.find(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"RESOURCE_NOT_FOUND","Задание не найдено."));}
    private Job replay(Stored stored,String hash){if(!stored.requestHash().equals(hash))throw error(HttpStatus.CONFLICT,"IDEMPOTENCY_KEY_REUSED","Этот ключ уже использован для другого экспорта.");return stored.job();}
    private static void key(String key){if(key==null||!key.matches("[A-Za-z0-9._:-]{1,120}"))throw error(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_IDEMPOTENCY_KEY","Укажите корректный ключ повторного запроса.");}
    private static String trim(String value){return value==null||value.isBlank()?null:value.strip();}
    private static Request canonical(Request request){
        if(request==null||request.mode()==null||!List.of("SELECTED","FILTERED").contains(request.mode()))throw invalid();
        String q=trim(request.q()),type=trim(request.type()),attachment=trim(request.attachmentState()),sort=trim(request.sort()),direction=trim(request.direction());
        if((q!=null&&q.length()>255)||(type!=null&&type.length()>150)||(sort!=null&&!sort.equals("name"))||(direction!=null&&!List.of("asc","desc").contains(direction)))throw invalid();
        if("SELECTED".equals(request.mode())){
            var ids=request.deviceIds();
            if(ids==null||ids.isEmpty()||ids.size()>500||ids.stream().anyMatch(Objects::isNull)||new HashSet<>(ids).size()!=ids.size())throw error(HttpStatus.UNPROCESSABLE_ENTITY,"INVALID_DEVICE_SELECTION","Выберите от 1 до 500 разных приборов.");
            if(q!=null||type!=null||request.attached()!=null||attachment!=null||sort!=null||direction!=null||trim(request.verificationFrom())!=null||trim(request.verificationTo())!=null||trim(request.verificationState())!=null)throw invalid();
            return new Request("SELECTED",ids.stream().sorted().toList(),null,null,null,null,null,null,null,null,null);
        }
        if(request.deviceIds()!=null&&!request.deviceIds().isEmpty())throw invalid();
        var parsed=AttachmentState.parse(attachment,request.attached());
        var verification=VerificationFilter.parse(request.verificationFrom(),request.verificationTo(),request.verificationState());
        return new Request("FILTERED",List.of(),q,type,request.attached(),parsed==null?null:parsed.name(),"name",direction==null?"asc":direction,
            verification.from()==null?null:verification.from().toString(),verification.to()==null?null:verification.to().toString(),verification.state());
    }
    static ApiException error(HttpStatus status,String code,String detail){return new ApiException(status,code,detail);}
    private static ApiException invalid(){return error(HttpStatus.UNPROCESSABLE_ENTITY,"INVENTORY_EXPORT_REQUEST_INVALID","Проверьте выбор и фильтры экспорта.");}
    private static ApiException denied(){return error(HttpStatus.FORBIDDEN,"ACCESS_DENIED","Недостаточно прав для этого задания.");}
}
