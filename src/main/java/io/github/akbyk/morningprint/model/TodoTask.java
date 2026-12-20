package io.github.akbyk.morningprint.model;

import java.time.LocalDate;
import java.time.LocalTime;

/**
 * A Todoist task.
 *
 * @param priority 1 = most urgent (Todoist's "p1"), 4 = no priority. Note that the Todoist API
 *                 itself uses the reverse (4 = p1); the client converts it.
 */
public record TodoTask(
        String content,
        String project,
        int priority,
        LocalDate dueDate,
        LocalTime dueTime,
        boolean overdue
) {}
