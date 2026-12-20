package io.github.akbyk.morningprint.model;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

/**
 * Everything that goes on one printout.
 *
 * @param weather may be null if the weather source failed
 * @param errors  short messages per section ("weather", "calendar", "tasks") when a source failed,
 *                so the printout can say so instead of silently leaving a section empty
 */
public record DailyBrief(
        LocalDate date,
        ZonedDateTime generatedAt,
        WeatherReport weather,
        List<CalendarEvent> events,
        List<TodoTask> tasks,
        Map<String, String> errors
) {}
