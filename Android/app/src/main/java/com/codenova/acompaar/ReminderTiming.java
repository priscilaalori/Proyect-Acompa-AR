package com.codenova.acompaar;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;

final class ReminderTiming {
    private ReminderTiming() { }

    static long scheduledMillis(String date, String time, ZoneId zone) {
        try {
            return LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time))
                .atZone(zone).toInstant().toEpochMilli();
        } catch (java.time.DateTimeException | NullPointerException e) { return -1; }
    }

    static boolean dueToday(String date, String time, long now, ZoneId zone) {
        long scheduled = scheduledMillis(date, time, zone);
        return scheduled >= 0 && scheduled <= now
            && CareVisibility.isToday(date, Instant.ofEpochMilli(now).atZone(zone).toLocalDate());
    }

    static long appointmentAlertMillis(long appointment, boolean previousDay, ZoneId zone) {
        if (appointment < 0) return -1;
        LocalDate date = Instant.ofEpochMilli(appointment).atZone(zone).toLocalDate();
        if (previousDay) {
            return date.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli();
        }
        long morning = date.atTime(7, 0).atZone(zone).toInstant().toEpochMilli();
        if (appointment <= morning) return -1;
        return Math.max(morning, appointment - 3 * 60 * 60 * 1000L);
    }

    static long nextDayStart(long now, ZoneId zone) {
        return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
            .atStartOfDay(zone).toInstant().toEpochMilli();
    }
}
