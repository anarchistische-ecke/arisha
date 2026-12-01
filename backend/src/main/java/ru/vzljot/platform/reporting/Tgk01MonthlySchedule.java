package ru.vzljot.platform.reporting;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

final class Tgk01MonthlySchedule {

    private Tgk01MonthlySchedule() {
    }

    record Occurrence(Instant runAt, LocalDate periodStart, LocalDate periodEndExclusive) {
    }

    static List<Occurrence> preview(Instant after, int dayOfMonth, LocalTime runTime, ZoneId zone) {
        if (dayOfMonth < 1 || dayOfMonth > 31) {
            throw new IllegalArgumentException("dayOfMonth must be between 1 and 31 inclusive");
        }
        List<Occurrence> result = new ArrayList<>(3);
        YearMonth month = YearMonth.from(after.atZone(zone).toLocalDate());
        while (result.size() < 3) {
            int day = Math.min(dayOfMonth, month.lengthOfMonth());
            ZonedDateTime run = ZonedDateTime.of(month.atDay(day), runTime, zone);
            if (run.toInstant().isAfter(after)) {
                YearMonth previous = month.minusMonths(1);
                result.add(new Occurrence(
                        run.toInstant(),
                        previous.atDay(1),
                        month.atDay(1)));
            }
            month = month.plusMonths(1);
        }
        return List.copyOf(result);
    }
}
