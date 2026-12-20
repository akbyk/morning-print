package io.github.akbyk.morningprint.model;

import java.time.LocalDateTime;

/**
 * One calendar event (or one occurrence of a recurring event), in the app's time zone.
 */
public record CalendarEvent(
        String title,
        LocalDateTime start,
        LocalDateTime end,
        boolean allDay,
        String location,
        String calendarName
) {}
