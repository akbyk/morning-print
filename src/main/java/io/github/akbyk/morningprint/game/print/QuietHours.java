package io.github.akbyk.morningprint.game.print;

import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Nothing prints between start and end (e.g. 23:00-08:00); jobs made then wait for the morning. */
public record QuietHours(LocalTime start, LocalTime end, ZoneId zone) {

    public boolean isQuiet(Instant t) {
        LocalTime local = t.atZone(zone).toLocalTime();
        if (start.equals(end)) return false;
        if (start.isBefore(end)) return !local.isBefore(start) && local.isBefore(end);
        return !local.isBefore(start) || local.isBefore(end); // crosses midnight
    }

    /** The earliest moment a job created at {@code created} may print. */
    public Instant releaseAfter(Instant created) {
        if (!isQuiet(created)) return created;
        ZonedDateTime z = created.atZone(zone);
        ZonedDateTime release = z.with(end).withSecond(0).withNano(0);
        if (!release.isAfter(z)) release = release.plusDays(1);
        return release.toInstant();
    }
}
