package ru.vzljot.platform.sheetbridge;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.springframework.beans.factory.ObjectProvider;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/administration/sheets/shadow")
@PreAuthorize("hasAuthority('integrations.manage')")
class SheetShadowController {
    private static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    private static final int MAX_RESOLUTION_BYTES = 128 * 1024;
    private final ObjectProvider<SheetShadowIntake> configuredIntake;
    private final ObjectMapper json;

    SheetShadowController(ObjectProvider<SheetShadowIntake> configuredIntake, ObjectMapper json) {
        this.configuredIntake = configuredIntake;
        this.json = json;
    }

    @GetMapping
    public SheetShadowIntake.Checkpoint status() {
        try {
            return intake().status();
        } catch (DataAccessException unavailable) {
            throw unavailable();
        }
    }

    @GetMapping("/conflicts")
    public ResponseEntity<SheetShadowIntake.ConflictPage> conflicts(
            @RequestParam(defaultValue = "1") int afterLogRow, @RequestParam(defaultValue = "10") int limit) {
        try {
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(intake().conflicts(afterLogRow, limit));
        } catch (DataAccessException | TransactionException | JacksonException unavailable) {
            throw unavailable();
        }
    }

    @PostMapping(path = "/projection/compare", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<SheetShadowProjection.Comparison> compareProjection(HttpServletRequest request) {
        var intake = intake();
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "SHEET_SHADOW_BATCH_TOO_LARGE",
                    "Уменьшите размер пакета для сверки Google Таблиц.");
            }
            var observation = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY, DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(body);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(intake.compareProjection(observation));
        } catch (IOException | JacksonException invalid) {
            throw SheetShadowIntake.invalid();
        } catch (DataAccessException | TransactionException unavailable) {
            throw unavailable();
        }
    }

    @PostMapping(path = "/conflicts/{logRow}/resolution", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('integrations.manage') and hasAuthority('sheet_conflicts.resolve')")
    public ResponseEntity<SheetShadowIntake.Resolution> resolve(@AuthenticationPrincipal AuthenticatedUser actor,
            @PathVariable int logRow, HttpServletRequest request) {
        var intake = intake();
        intake.requireResolutionEnabled();
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_RESOLUTION_BYTES + 1);
            if (body.length > MAX_RESOLUTION_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "SHEET_SHADOW_RESOLUTION_TOO_LARGE",
                    "Уменьшите размер предлагаемого значения.");
            }
            var decision = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(body);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(intake.resolve(actor, logRow, decision));
        } catch (IOException | JacksonException invalid) {
            throw SheetShadowIntake.invalid();
        } catch (DataAccessException | TransactionException unavailable) {
            throw unavailable();
        }
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public SheetShadowIntake.IntakeResult ingest(@AuthenticationPrincipal AuthenticatedUser actor,
            @RequestParam int firstLogRow, HttpServletRequest request) {
        var intake = intake();
        try {
            byte[] body = request.getInputStream().readNBytes(MAX_REQUEST_BYTES + 1);
            if (body.length > MAX_REQUEST_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "SHEET_SHADOW_BATCH_TOO_LARGE",
                    "Уменьшите размер пакета событий Google Таблиц.");
            }
            var rows = json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).readTree(body);
            return intake.ingest(actor, firstLogRow, rows);
        } catch (IOException | JacksonException invalid) {
            throw SheetShadowIntake.invalid();
        } catch (DataAccessException | TransactionException unavailable) {
            throw unavailable();
        }
    }

    private SheetShadowIntake intake() {
        var service = configuredIntake.getIfAvailable();
        if (service == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHEET_SHADOW_DISABLED",
                "Стенд Google Таблиц отключён.");
        }
        return service;
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SHEET_SHADOW_UNAVAILABLE",
            "Журнал стенда Google Таблиц временно недоступен.");
    }
}
