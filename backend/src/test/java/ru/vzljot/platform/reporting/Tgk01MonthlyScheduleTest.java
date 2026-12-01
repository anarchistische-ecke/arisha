package ru.vzljot.platform.reporting;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

class Tgk01MonthlyScheduleTest {
    @Test
    void rollsOverNewYearAndClampsToLeapDayWhileKeepingWholePreviousMonths() {
        var occurrences = Tgk01MonthlySchedule.preview(Instant.parse("2027-12-31T06:00:00Z"), 31,
            LocalTime.of(9, 0), ZoneId.of("Europe/Moscow"));

        assertThat(occurrences).containsExactly(
            run("2028-01-31T06:00:00Z", "2027-12-01", "2028-01-01"),
            run("2028-02-29T06:00:00Z", "2028-01-01", "2028-02-01"),
            run("2028-03-31T06:00:00Z", "2028-02-01", "2028-03-01"));
    }

    @Test
    void shiftsForwardByTheDaylightSavingGap() {
        var occurrences = Tgk01MonthlySchedule.preview(Instant.parse("2026-03-29T00:00:00Z"), 29,
            LocalTime.of(2, 30), ZoneId.of("Europe/Berlin"));

        assertThat(occurrences.getFirst()).isEqualTo(run("2026-03-29T01:30:00Z", "2026-02-01", "2026-03-01"));
    }

    @Test
    void usesOnlyTheEarlierInstantDuringTheDaylightSavingOverlap() {
        var zone = ZoneId.of("Europe/Berlin");
        var time = LocalTime.of(2, 30);
        var first = Tgk01MonthlySchedule.preview(Instant.parse("2026-10-25T00:00:00Z"), 25, time, zone);
        assertThat(first.getFirst()).isEqualTo(run("2026-10-25T00:30:00Z", "2026-09-01", "2026-10-01"));

        var repeated = Tgk01MonthlySchedule.preview(first.getFirst().runAt(), 25, time, zone);
        assertThat(repeated.getFirst()).isEqualTo(run("2026-11-25T01:30:00Z", "2026-10-01", "2026-11-01"));
    }

    @Test
    void rejectsInvalidMonthDays() {
        for (int day : new int[]{0, 32}) {
            assertThatThrownBy(() -> Tgk01MonthlySchedule.preview(Instant.EPOCH, day, LocalTime.NOON, ZoneId.of("UTC")))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static Tgk01MonthlySchedule.Occurrence run(String instant, String start, String end) {
        return new Tgk01MonthlySchedule.Occurrence(Instant.parse(instant), LocalDate.parse(start), LocalDate.parse(end));
    }
}
