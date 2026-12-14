package com.openframe.client.service.rmm.osupdate;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

// Counts the failures of a device inside a window [from, to), and how much of a window its log covers.
@Component
public class OsStabilityFailureWindowCounter {

    private static final Duration DAY = Duration.ofDays(1);
    private static final double SECONDS_PER_DAY = DAY.toSeconds();

    // failures null = the log could not be read: the count is unknown, not 0.
    public Integer count(List<Instant> failures, Instant from, Instant to) {
        if (failures == null) {
            return null;
        }
        long inWindow = failures.stream()
                .filter(failure -> isInWindow(failure, from, to))
                .count();
        return Math.toIntExact(inWindow);
    }

    public boolean isInWindow(Instant moment, Instant from, Instant to) {
        return !moment.isBefore(from) && moment.isBefore(to);
    }

    // The failures within a day of `from`.
    public Integer countFirstDay(List<Instant> failures, Instant from, Instant to) {
        Instant firstDayEnd = min(from.plus(DAY), to);
        return count(failures, from, firstDayEnd);
    }

    // The days of [from, to) from `since` on, the moment the log is whole from. since null = the log could not be read.
    public double coveredDays(Instant since, Instant from, Instant to) {
        if (since == null) {
            return 0;
        }
        Instant coveredFrom = max(since, from);
        return days(coveredFrom, to);
    }

    public double days(Instant from, Instant to) {
        if (!from.isBefore(to)) {
            return 0;
        }
        return Duration.between(from, to).toSeconds() / SECONDS_PER_DAY;
    }

    // Null = the count is unknown or the window has no day.
    public Double perDay(Integer count, double days) {
        if (count == null || days <= 0) {
            return null;
        }
        return count / days;
    }

    private static Instant min(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }

    private static Instant max(Instant first, Instant second) {
        return first.isAfter(second) ? first : second;
    }
}
