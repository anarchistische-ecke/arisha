package ru.vzljot.platform.reporting;

import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import org.apache.poi.ooxml.POIXMLException;
import org.apache.poi.openxml4j.exceptions.OpenXML4JRuntimeException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;

@RestController
@PreAuthorize("hasAuthority('verification.bulk')")
class VerificationPreviewController {
    private static final int MAX_UPLOAD_BYTES = 1024 * 1024;
    private static final String CSV = "text/csv";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final VerificationPreviewService service;

    VerificationPreviewController(VerificationPreviewService service) {
        this.service = service;
    }

    @PostMapping(path = "/api/v1/bulk-verification-preview", consumes = {CSV, XLSX})
    public ResponseEntity<VerificationPreviewService.Preview> preview(
            @RequestParam(defaultValue = "false") boolean hasHeader,
            @RequestParam(required = false) String separator, HttpServletRequest request) {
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
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(service.preview(Sha256.hex(bytes), csv ? "CSV" : "XLSX", hasHeader, delimiter, rows));
        } catch (IOException | IllegalArgumentException | OpenXML4JRuntimeException | POIXMLException badFile) {
            throw invalid();
        } catch (DataAccessException | TransactionException unavailable) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "VERIFICATION_INVENTORY_UNAVAILABLE",
                "Реестр приборов временно недоступен.");
        }
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "VERIFICATION_UPLOAD_INVALID",
            "Проверьте формат файла, столбцы и параметры предварительной проверки.");
    }
}
