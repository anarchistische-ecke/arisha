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
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;

@RestController
public class SheetProjectionController {
    public static final String MACHINE_PATH = "/api/v1/sheet-reconciliation/compare";
    private static final int MAX_REQUEST_BYTES = 2 * 1024 * 1024;
    private final ObjectProvider<SheetShadowIntake> configuredIntake;
    private final ObjectMapper json;

    SheetProjectionController(ObjectProvider<SheetShadowIntake> configuredIntake, ObjectMapper json) {
        this.configuredIntake = configuredIntake;
        this.json = json;
    }

    @PostMapping(path = "/api/v1/administration/sheets/shadow/projection/compare",
        consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('integrations.manage')")
    public ResponseEntity<SheetShadowProjection.Comparison> compareAsAdministrator(HttpServletRequest request) {
        return compare(request);
    }

    @PostMapping(path = MACHINE_PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAuthority('sheets.reconcile')")
    public ResponseEntity<SheetShadowProjection.Comparison> compareAsRunner(HttpServletRequest request) {
        return compare(request);
    }

    private ResponseEntity<SheetShadowProjection.Comparison> compare(HttpServletRequest request) {
        var intake = configuredIntake.getIfAvailable();
        if (intake == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SHEET_SHADOW_DISABLED", "Стенд Google Таблиц отключён.");
        }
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
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "SHEET_SHADOW_UNAVAILABLE",
                "Журнал стенда Google Таблиц временно недоступен.");
        }
    }
}
