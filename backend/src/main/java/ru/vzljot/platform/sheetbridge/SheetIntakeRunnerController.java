package ru.vzljot.platform.sheetbridge;

import java.io.IOException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping(SheetIntakeRunnerController.PATH)
@PreAuthorize("hasAuthority('sheets.intake')")
public class SheetIntakeRunnerController {
    public static final String PATH = "/api/v1/sheet-intake";
    private final ObjectProvider<SheetShadowIntake> configuredIntake;
    private final ObjectMapper json;

    SheetIntakeRunnerController(ObjectProvider<SheetShadowIntake> configuredIntake, ObjectMapper json) {
        this.configuredIntake = configuredIntake;
        this.json = json;
    }

    @GetMapping
    public ResponseEntity<SheetShadowIntake.RunnerCheckpoint> checkpoint(
            @RequestParam String workbookId, @RequestParam int eventTabId) {
        try {
            var intake = SheetShadowController.requireIntake(configuredIntake);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(intake.runnerStatus(workbookId, eventTabId));
        } catch (DataAccessException | TransactionException unavailable) {
            throw SheetShadowController.unavailable();
        }
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<SheetShadowIntake.IntakeResult> ingest(
            @RequestParam String workbookId, @RequestParam int eventTabId, @RequestParam int firstLogRow,
            HttpServletRequest request) {
        try {
            var intake = SheetShadowController.requireIntake(configuredIntake);
            var rows = SheetShadowController.readRows(request, json);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(intake.ingestRunner(workbookId, eventTabId, firstLogRow, rows));
        } catch (IOException | JacksonException invalid) {
            throw SheetShadowIntake.invalid();
        } catch (DataAccessException | TransactionException unavailable) {
            throw SheetShadowController.unavailable();
        }
    }
}
