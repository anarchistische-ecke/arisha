package ru.vzljot.platform.reporting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.common.ApiException;

@RestController
class ReportSchedulePreviewController {
    private static final Set<String> ZONES = ZoneId.getAvailableZoneIds();
    private final Clock clock;

    ReportSchedulePreviewController(Clock clock) {
        this.clock = clock;
    }

    @PostMapping("/api/v1/report-schedules/preview-periods")
    @PreAuthorize("hasAuthority('reports.schedule')")
    public ResponseEntity<Preview> preview(@Valid @RequestBody Input input) {
        Rule rule = validate(input);
        var occurrences = Tgk01MonthlySchedule.preview(clock.instant(), rule.day(), rule.time(), rule.zone()).stream()
            .map(run -> new Occurrence(DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(run.runAt().atZone(rule.zone())),
                run.periodStart(), run.periodEndExclusive())).toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Preview(rule.zone().getId(), occurrences));
    }

    static Rule validate(Input input) {
        if (!ZONES.contains(input.timeZone())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_REPORT_SCHEDULE_TIME_ZONE",
                "Укажите часовой пояс из базы IANA, например Europe/Moscow.");
        }
        if (input.dayOfMonth().stripTrailingZeros().scale() > 0) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_REPORT_SCHEDULE_DAY",
                "День месяца должен быть целым числом от 1 до 31.");
        }
        return new Rule(input.dayOfMonth().intValueExact(), LocalTime.parse(input.runTime()), ZoneId.of(input.timeZone()));
    }

    record Rule(int day, LocalTime time, ZoneId zone) {
        Tgk01MonthlySchedule.Occurrence next(java.time.Instant after) {
            return Tgk01MonthlySchedule.preview(after, day, time, zone).getFirst();
        }
    }

    record Input(@NotNull @Min(1) @Max(31) BigDecimal dayOfMonth,
                 @NotBlank @Pattern(regexp = "(?:[01][0-9]|2[0-3]):[0-5][0-9]") String runTime,
                 @NotBlank @Size(max = 100) String timeZone) {}

    record Preview(String timeZone, List<Occurrence> occurrences) {}
    record Occurrence(String runAt, LocalDate periodStart, LocalDate periodEndExclusive) {}
}
