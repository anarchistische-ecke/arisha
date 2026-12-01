package ru.vzljot.platform.reporting;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.identity.AuthenticatedUser;
import ru.vzljot.platform.operations.OperationalActorGuard;

@Service
@PreAuthorize("hasAuthority('reports.schedule')")
class ReportScheduleService {
    private final ReportScheduleRepository schedules;
    private final ReportRunRepository jobs;
    private final ReportRunInputs inputs;
    private final OperationalActorGuard actors;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean enabled;

    ReportScheduleService(ReportScheduleRepository schedules, ReportRunRepository jobs, ReportRunInputs inputs,
            OperationalActorGuard actors, TransactionTemplate tx, Clock clock,
            @Value("${app.tgk01.comparison-enabled:false}") boolean enabled) {
        this.schedules = schedules;
        this.jobs = jobs;
        this.inputs = inputs;
        this.actors = actors;
        this.tx = tx;
        this.clock = clock;
        this.enabled = enabled;
    }

    public Catalog list(AuthenticatedUser actor) {
        return new Catalog(enabled, schedules.recent(actor.userId()).stream().map(ReportScheduleService::view).toList());
    }

    public View get(AuthenticatedUser actor, UUID id) {
        return view(schedules.find(actor.userId(), id, false).orElseThrow(ReportScheduleService::notFound));
    }

    public View create(AuthenticatedUser actor, Input input) {
        var config = validate(input);
        return tx.execute(status -> {
            actors.lock(actor, "reports.schedule");
            if (schedules.recent(actor.userId()).size() >= 100) {
                throw new ApiException(HttpStatus.CONFLICT, "REPORT_SCHEDULE_LIMIT", "Достигнут предел в 100 расписаний.");
            }
            return view(schedules.insert(actor.userId(), config));
        });
    }

    public View update(AuthenticatedUser actor, UUID id, int version, Input input) {
        var config = validate(input);
        return tx.execute(status -> {
            var current = lock(actor, id, version);
            var next = current.next() == null || current.config().rule().equals(config.rule()) ? current.next()
                : config.rule().next(clock.instant());
            schedules.update(current, config, next);
            return view(schedules.find(actor.userId(), id, false).orElseThrow());
        });
    }

    public View toggle(AuthenticatedUser actor, UUID id, int version, boolean start) {
        return tx.execute(status -> {
            var current = lock(actor, id, version);
            if (start == (current.next() != null)) return view(current);
            if (start && !enabled) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "REPORT_COMPARISON_DISABLED",
                    "Сравнительные запуски TGK01 отключены.");
            }
            if (start && !jobs.requesterCanRun(actor.userId())) {
                throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Для запуска требуется разрешение на создание отчётов.");
            }
            var next = start ? current.config().rule().next(clock.instant()) : null;
            schedules.update(current, current.config(), next);
            return view(schedules.find(actor.userId(), id, false).orElseThrow());
        });
    }

    private ReportScheduleRepository.Configuration validate(Input input) {
        var rule = ReportSchedulePreviewController.validate(input.rule());
        var names = input.name().strip();
        if (names.isEmpty() || names.codePoints().anyMatch(Character::isISOControl)) {
            throw ReportRunService.invalid("Укажите название расписания без управляющих символов.");
        }
        var sample = rule.next(clock.instant());
        var request = ReportRunService.canonical(new ReportRunService.Request(input.profileId(),
            sample.periodStart(), sample.periodEndExclusive().minusDays(1), input.deviceIds(), input.settings()));
        inputs.reference(request.profileId(), request.settings());
        return new ReportScheduleRepository.Configuration(request.profileId(), names, rule, request.deviceIds(), request.settings());
    }

    private ReportScheduleRepository.Schedule lock(AuthenticatedUser actor, UUID id, int version) {
        actors.lock(actor, "reports.schedule");
        var current = schedules.find(actor.userId(), id, true).orElseThrow(ReportScheduleService::notFound);
        if (current.version() != version) {
            throw new ApiException(HttpStatus.CONFLICT, "REPORT_SCHEDULE_CHANGED", "Расписание изменилось. Обновите список.");
        }
        return current;
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "REPORT_SCHEDULE_NOT_FOUND", "Расписание не найдено.");
    }

    private static View view(ReportScheduleRepository.Schedule schedule) {
        var config = schedule.config();
        return new View(schedule.id(), config.profileId(), config.name(), config.rule().day(), config.rule().time().toString(),
            config.rule().zone().getId(), config.deviceIds(), config.settings(), schedule.next() != null, schedule.version(),
            schedule.next(), schedule.retryAt(), schedule.lastRunAt(), schedule.errorCode());
    }

    record Input(@jakarta.validation.constraints.NotNull UUID profileId,
        @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 120) String name,
        @jakarta.validation.Valid @jakarta.validation.constraints.NotNull ReportSchedulePreviewController.Input rule,
        List<Integer> deviceIds, Map<String, String> settings) {}
    record Catalog(boolean comparisonEnabled, List<View> schedules) {}
    record View(UUID id, UUID profileId, String name, int dayOfMonth, String runTime, String timeZone,
        List<Integer> deviceIds, Map<String, String> settings, boolean enabled, int version,
        Tgk01MonthlySchedule.Occurrence next, Instant retryAt, Instant lastRunAt, String errorCode) {}
}
