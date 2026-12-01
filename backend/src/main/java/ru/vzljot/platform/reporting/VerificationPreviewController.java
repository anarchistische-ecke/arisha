package ru.vzljot.platform.reporting;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import ru.vzljot.platform.identity.AuthenticatedUser;

@RestController
@PreAuthorize("hasAuthority('verification.bulk')")
class VerificationPreviewController {
    private static final int MAX_UPLOAD_BYTES = 1024 * 1024;
    private static final String CSV = "text/csv";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String JOBS = "/api/v1/bulk-verification-jobs";
    private final VerificationPreviewService service;
    private final VerificationPreviewJobs jobs;
    private final VerificationExecutionPlans plans;
    private final VerificationConfirmations confirmations;

    VerificationPreviewController(VerificationPreviewService service, VerificationPreviewJobs jobs,
            VerificationExecutionPlans plans, VerificationConfirmations confirmations) {
        this.service = service;
        this.jobs = jobs;
        this.plans = plans;
        this.confirmations = confirmations;
    }

    @PostMapping(path = "/api/v1/bulk-verification-preview", consumes = {CSV, XLSX})
    public ResponseEntity<VerificationPreviewService.Preview> preview(
            @RequestParam(defaultValue = "false") boolean hasHeader,
            @RequestParam(required = false) String separator, HttpServletRequest request) {
        var upload = parse(request, hasHeader, separator);
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.preview(Sha256.hex(upload.bytes()), upload.format(), hasHeader, upload.separator(), upload.rows()));
        } catch (DataAccessException | TransactionException unavailable) {
            throw unavailable();
        }
    }

    @PostMapping(path = JOBS, consumes = {CSV, XLSX})
    public ResponseEntity<VerificationPreviewJobs.Job> create(
            @AuthenticationPrincipal AuthenticatedUser actor, @RequestHeader("Idempotency-Key") String key,
            @RequestParam(defaultValue = "false") boolean hasHeader,
            @RequestParam(required = false) String separator, HttpServletRequest request) {
        var upload = parse(request, hasHeader, separator);
        try {
            var job = jobs.create(actor, key, upload.bytes(), upload.format(), hasHeader, upload.separator(), upload.rows());
            return ResponseEntity.created(URI.create(JOBS + "/" + job.id())).cacheControl(CacheControl.noStore()).body(job);
        } catch (DataAccessException | TransactionException unavailable) {
            throw unavailable();
        }
    }

    @GetMapping(JOBS)
    public ResponseEntity<List<VerificationPreviewJobs.Job>> recent(@AuthenticationPrincipal AuthenticatedUser actor) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(jobs.recent(actor));
    }

    @GetMapping(JOBS + "/{id}")
    public ResponseEntity<VerificationPreviewJobs.Job> get(
            @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(jobs.get(actor, id));
    }

    @GetMapping(JOBS + "/{id}/rows")
    public ResponseEntity<VerificationPreviewService.Preview> result(
            @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(jobs.result(actor, id));
    }

    @PostMapping(JOBS + "/{id}/execution-plans")
    public ResponseEntity<VerificationExecutionPlans.Plan> preparePlan(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @RequestHeader("Idempotency-Key") String requestKey, @RequestBody PlanRequest input) {
        try {
            var plan = plans.create(actor, id, requestKey, input.previewSha256());
            return ResponseEntity.created(URI.create(JOBS + "/" + id + "/execution-plans/" + plan.id()))
                .cacheControl(CacheControl.noStore()).body(plan);
        } catch (org.springframework.dao.ConcurrencyFailureException busy) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PLAN_CONCURRENT",
                "Не удалось завершить сверку одновременно с обновлением. Повторите запрос.");
        } catch (DataAccessException | TransactionException error) {
            throw unavailable();
        }
    }

    @GetMapping(JOBS + "/{id}/execution-plans/{plan}")
    public ResponseEntity<VerificationExecutionPlans.Plan> getPlan(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @PathVariable UUID plan) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(plans.get(actor, id, plan));
    }

    record PlanRequest(String previewSha256) {}

    @GetMapping(JOBS + "/{id}/execution-plans/{plan}/confirmation-availability")
    public ResponseEntity<VerificationConfirmations.Availability> confirmationAvailability(
            @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id, @PathVariable UUID plan) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(confirmations.availability(actor, id, plan));
    }

    @GetMapping(JOBS + "/{id}/confirmations")
    public ResponseEntity<List<VerificationConfirmations.Receipt>> recentConfirmations(
            @AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        jobs.get(actor, id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(confirmations.recent(actor, id));
    }

    @PostMapping(path = JOBS + "/{id}/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<VerificationConfirmations.Receipt> confirm(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @RequestHeader("Idempotency-Key") String requestKey,
            @RequestBody VerificationConfirmations.Request input) {
        try {
            var receipt = confirmations.confirm(actor, id, requestKey, input);
            return ResponseEntity.created(URI.create(JOBS + "/" + id + "/confirmations/" + receipt.id()))
                .cacheControl(CacheControl.noStore()).body(receipt);
        } catch (org.springframework.dao.ConcurrencyFailureException busy) {
            throw new ApiException(HttpStatus.CONFLICT, "VERIFICATION_PLAN_CONCURRENT",
                "Не удалось завершить сверку одновременно с обновлением. Повторите запрос.");
        } catch (DataAccessException | TransactionException error) {
            throw unavailable();
        }
    }

    @GetMapping(JOBS + "/{id}/confirmations/{receipt}")
    public ResponseEntity<VerificationConfirmations.Receipt> confirmation(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @PathVariable UUID receipt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(confirmations.get(actor, id, receipt));
    }

    @GetMapping(JOBS + "/{id}/confirmations/{receipt}/commands")
    public ResponseEntity<List<VerificationCommands.Status>> verificationCommands(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable UUID id, @PathVariable UUID receipt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(confirmations.listCommands(actor, id, receipt));
    }

    @GetMapping(JOBS + "/{id}/source")
    public ResponseEntity<byte[]> source(@AuthenticationPrincipal AuthenticatedUser actor, @PathVariable UUID id) {
        var uploaded = jobs.source(actor, id);
        var job = uploaded.job();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType(job.format().equals("CSV") ? CSV : XLSX))
            .contentLength(uploaded.bytes().length)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                .filename("verification-" + id + "." + job.format().toLowerCase(Locale.ROOT)).build().toString())
            .header("X-Artifact-SHA256", job.sourceSha256()).body(uploaded.bytes());
    }

    private static Upload parse(HttpServletRequest request, boolean hasHeader, String separator) {
        boolean csv = MediaType.parseMediaType(request.getContentType()).getSubtype().equalsIgnoreCase("csv");
        String delimiter = separator == null ? (csv ? "comma" : "") : separator;
        if (csv && !("comma".equals(delimiter) || "semicolon".equals(delimiter)) || !csv && !delimiter.isEmpty()) {
            throw invalid();
        }
        try {
            byte[] bytes = request.getInputStream().readNBytes(MAX_UPLOAD_BYTES + 1);
            if (bytes.length > MAX_UPLOAD_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "VERIFICATION_UPLOAD_TOO_LARGE",
                    "Файл должен быть не больше 1 МБ.");
            }
            var rows = csv ? VerificationUpload.csv(bytes, delimiter.equals("comma") ? ',' : ';', hasHeader)
                : VerificationUpload.xlsx(bytes, hasHeader);
            if (rows.isEmpty()) throw invalid();
            return new Upload(bytes, csv ? "CSV" : "XLSX", delimiter, rows);
        } catch (IOException | IllegalArgumentException | OpenXML4JRuntimeException | POIXMLException badFile) {
            throw invalid();
        }
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_INVENTORY_UNAVAILABLE",
            "Реестр приборов временно недоступен.");
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_UPLOAD_INVALID",
            "Проверьте формат файла, столбцы и параметры предварительной проверки.");
    }

    private record Upload(byte[] bytes, String format, String separator, List<VerificationUpload.InputRow> rows) {}
}
