package ru.vzljot.platform.reporting;

import java.time.Clock;
import java.time.Instant;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import ru.vzljot.platform.common.ApiException;
import ru.vzljot.platform.common.Sha256;
import tools.jackson.databind.ObjectMapper;

@Component
class ReportScheduleDispatcher {
    private static final org.slf4j.Logger log = LoggerFactory.getLogger(ReportScheduleDispatcher.class);
    private final ReportScheduleRepository schedules;
    private final ReportRunRepository jobs;
    private final ReportRunInputs inputs;
    private final TransactionTemplate tx;
    private final ObjectMapper json;
    private final Clock clock;
    private final boolean enabled;

    ReportScheduleDispatcher(ReportScheduleRepository schedules, ReportRunRepository jobs, ReportRunInputs inputs,
            TransactionTemplate tx, ObjectMapper json, Clock clock,
            @Value("${app.tgk01.comparison-enabled:false}") boolean enabled) {
        this.schedules = schedules;
        this.jobs = jobs;
        this.inputs = inputs;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.enabled = enabled;
    }

    @Scheduled(scheduler = "tgk01Scheduler", fixedDelayString = "${app.tgk01.dispatch-delay-ms:60000}",
        initialDelayString = "${app.tgk01.dispatch-delay-ms:60000}")
    void dispatch() {
        if (!enabled) return;
        for (var schedule : schedules.due(clock.instant())) {
            process(schedule);
        }
    }

    private void process(ReportScheduleRepository.Schedule schedule) {
        Instant now = clock.instant();
        try {
            if (!Boolean.TRUE.equals(tx.execute(status -> canQueue(schedule, now)))) return;
            var config = schedule.config();
            var occurrence = schedule.next();
            var request = new ReportRunService.Request(config.profileId(), occurrence.periodStart(),
                occurrence.periodEndExclusive().minusDays(1), config.deviceIds(), config.settings());
            var prepared = inputs.prepare(request);
            String requestHash = Sha256.hex(json.writeValueAsString(request));
            var next = config.rule().next(occurrence.runAt());

            tx.executeWithoutResult(status -> {
                if (!canQueue(schedule, now) || !schedules.advance(schedule, next, now)) return;
                jobs.createScheduled(schedule.owner(), config.profileId(), schedule.id(), occurrence.runAt(), requestHash, prepared);
            });
        } catch (ApiException failure) {
            if (failure.status().is4xxClientError()) schedules.stop(schedule, failure.code());
            else schedules.retry(schedule, failure.code(), clock.instant().plusSeconds(60), now);
        } catch (RuntimeException failure) {
            log.warn("TGK01 schedule dispatch failed scheduleId={} category={}", schedule.id(), failure.getClass().getSimpleName());
            schedules.retry(schedule, "REPORT_SCHEDULE_DISPATCH_FAILED", clock.instant().plusSeconds(60), now);
        }
    }

    private boolean canQueue(ReportScheduleRepository.Schedule schedule, Instant now) {
        jobs.lockOwner(schedule.owner());
        if (!jobs.hasPermissions(schedule.owner(), "reports.schedule", "reports.run")) {
            schedules.stop(schedule, "REPORT_PERMISSION_REVOKED");
            return false;
        }
        if (jobs.activeCount(schedule.owner()) >= 5) {
            schedules.retry(schedule, "REPORT_QUEUE_LIMIT", clock.instant().plusSeconds(60), now);
            return false;
        }
        return true;
    }
}
