package io.github.akbyk.morningprint.game.source;

import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import io.github.akbyk.morningprint.game.engine.Priority;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Raw API JSON → game inputs. Pure functions, so they're tested without any network. */
public final class Mappers {

    private Mappers() {}

    // ------------------------------------------------------------------ Todoist

    /**
     * Completions from Todoist's activity log ("item completed" events). The log has every
     * occurrence of recurring tasks, which /tasks/completed doesn't. Task details missing from
     * the log (labels, subtasks) come from the active and completed task lists.
     *
     * @param events     results of GET /api/v1/activities?object_type=item&event_type=completed
     * @param tasks      active tasks and recently completed tasks (GET /tasks, /tasks/completed/...)
     * @param projects   project id -> name
     * @param userId     only this user's completions count (null: everyone's)
     */
    public static List<Completion> completions(List<Json.Node> events, List<Json.Node> tasks,
                                               Map<String, String> projects, String userId, ZoneId zone) {
        Map<String, Json.Node> byId = new HashMap<>();
        Set<String> parents = new HashSet<>();
        for (Json.Node t : tasks) {
            String id = t.get("id").text();
            if (id != null) byId.putIfAbsent(id, t);
            String parent = t.any("parent_id", "parentId").text();
            if (parent != null) parents.add(parent);
        }

        List<Completion> out = new ArrayList<>();
        for (Json.Node e : events) {
            if (!"completed".equals(e.any("event_type", "eventType").text())) continue;
            String type = e.any("object_type", "objectType").text();
            if (type != null && !type.equals("item") && !type.equals("task")) continue;
            String initiator = e.any("initiator_id", "initiatorId").text();
            if (userId != null && initiator != null && !userId.equals(initiator)) continue;

            String taskId = e.any("object_id", "objectId").text();
            Instant at = instant(e.any("event_date", "eventDate").text());
            if (taskId == null || at == null) continue;
            Json.Node x = e.any("extra_data", "extraData");
            Json.Node task = byId.getOrDefault(taskId, new Json.Node(null));

            String content = x.get("content").text(task.get("content").text("(untitled task)"));
            boolean recurring = x.any("is_recurring", "isRecurring").isNull()
                    ? task.get("due").get("is_recurring").bool()
                    : x.any("is_recurring", "isRecurring").bool();

            // The occurrence: the due date this completion was for. With the task id, the dedup key.
            String occurrence = "";
            LocalDate due = null;
            String local = x.any("completed_due_date_local", "completedDueDateLocal").text();
            String utc = x.any("completed_due_date", "completedDueDate", "due_date", "dueDate").text();
            if (local != null && local.length() >= 10) {
                occurrence = local;
                due = LocalDate.parse(local.substring(0, 10));
            } else if (utc != null) {
                LocalDateTime ldt = localDateTime(utc, zone);
                if (ldt != null) {
                    occurrence = ldt.toString();
                    due = ldt.toLocalDate();
                }
            } else if (!task.get("due").isNull() && !recurring) {
                String d = task.get("due").any("datetime", "date").text();
                LocalDateTime ldt = d == null ? null : localDateTime(d, zone);
                if (ldt != null) {
                    occurrence = ldt.toString();
                    due = ldt.toLocalDate();
                }
            }

            Priority priority = priority(x.get("priority"), task.get("priority"));
            List<String> labels = new ArrayList<>();
            for (Json.Node l : task.get("labels").list()) if (l.text() != null) labels.add(l.text());
            String projectId = e.any("parent_project_id", "parentProjectId").text(task.any("project_id", "projectId").text());
            String project = projectId == null ? null : projects.get(projectId);
            boolean chainParent = !recurring && parents.contains(taskId);

            out.add(new Completion(taskId, occurrence, at, content, project, labels, priority, recurring, due, chainParent));
        }
        return out;
    }

    /** Active tasks (GET /api/v1/tasks) → the snapshot the backlog and alignment are judged by. */
    public static List<TaskSnap> snapshots(List<Json.Node> tasks, Map<String, String> projects, ZoneId zone) {
        List<TaskSnap> out = new ArrayList<>();
        for (Json.Node t : tasks) {
            String id = t.get("id").text();
            if (id == null || t.get("checked").bool() || t.get("is_deleted").bool()) continue;
            Json.Node due = t.get("due");
            LocalDate date = null;
            if (!due.isNull()) {
                String raw = due.any("datetime", "date").text();
                LocalDateTime ldt = raw == null ? null : localDateTime(raw, zone);
                if (ldt != null) date = ldt.toLocalDate();
            }
            Long p = t.get("priority").asLong();
            out.add(new TaskSnap(id, t.get("content").text(""), projects.get(t.any("project_id", "projectId").text()),
                    date, due.get("is_recurring").bool(), Priority.fromApi(p == null ? 1 : p.intValue()),
                    t.any("parent_id", "parentId").text(), instant(t.any("added_at", "addedAt").text()), null));
        }
        return out;
    }

    /** The activity log says "p1".."p4" (or a number in API order); the task says 1..4 (API order). */
    static Priority priority(Json.Node fromLog, Json.Node fromTask) {
        String t = fromLog.text();
        if (t != null && t.matches("(?i)p[1-4]")) return Priority.valueOf(t.toUpperCase());
        Long n = fromLog.asLong();
        if (n == null) n = fromTask.asLong();
        return Priority.fromApi(n == null ? 1 : n.intValue());
    }

    static Instant instant(String s) {
        if (s == null) return null;
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (Exception e) {
            try {
                return Instant.parse(s);
            } catch (Exception e2) {
                return null;
            }
        }
    }

    /** "2026-12-20", "2026-12-20T22:15:00" (floating) or an instant with Z/offset → local time. */
    static LocalDateTime localDateTime(String s, ZoneId zone) {
        try {
            if (s.length() == 10) return LocalDate.parse(s).atTime(23, 59, 59);
            if (s.endsWith("Z") || s.matches(".*[+-]\\d\\d:?\\d\\d$")) {
                return LocalDateTime.ofInstant(instant(s), zone);
            }
            return LocalDateTime.parse(s);
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ Google Calendar

    /** label id -> label name, from the Dungeon calendar's labelProperties. */
    public static Map<String, String> labels(Json.Node calendar) {
        Map<String, String> out = new HashMap<>();
        for (Json.Node l : calendar.get("labelProperties").get("eventLabels").list()) {
            String id = l.get("id").text();
            if (id != null) out.put(id, l.get("name").text(""));
        }
        return out;
    }

    /** Events (showDeleted=true, singleEvents=true) → Dungeon events. */
    public static List<DungeonEvent> events(List<Json.Node> items, Map<String, String> labels) {
        List<DungeonEvent> out = new ArrayList<>();
        for (Json.Node e : items) {
            String id = e.get("id").text();
            if (id == null) continue;
            boolean cancelled = "cancelled".equals(e.get("status").text());
            Json.Node start = e.get("start");
            String dateTime = start.get("dateTime").text();
            String date = start.get("date").text();
            Instant created = instant(e.get("created").text());
            Instant updated = instant(e.get("updated").text());
            String labelId = e.get("eventLabelId").text();
            String labelName = labelId == null ? null : labels.getOrDefault(labelId, "");
            String title = e.get("summary").text("");
            if (dateTime != null) {
                out.add(new DungeonEvent(id, title, labelName, instant(dateTime), false, null, created, updated, cancelled));
            } else if (date != null) {
                out.add(new DungeonEvent(id, title, labelName, null, true, LocalDate.parse(date), created, updated, cancelled));
            } else if (cancelled) {
                // Deleted instances come back with little more than an id: enough to know it's gone.
                out.add(new DungeonEvent(id, title, labelName, null, false, null, created, updated, true));
            }
        }
        return out;
    }
}
