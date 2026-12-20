package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.TodoTask;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tasks from the Todoist API v1 (https://developer.todoist.com/api/v1/), using a filter query
 * such as "today | overdue". Works on the free plan.
 */
@Component
public class TodoistClient {

    private static final String BASE = "https://api.todoist.com/api/v1";

    private final BriefProperties props;
    private final RestClient http = RestClient.builder().baseUrl(BASE).build();

    public TodoistClient(BriefProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.todoist() != null && props.todoist().token() != null && !props.todoist().token().isBlank();
    }

    public List<TodoTask> fetch(LocalDate today) {
        String token = props.todoist().token();
        String filter = props.todoist().filter() == null || props.todoist().filter().isBlank()
                ? "today | overdue" : props.todoist().filter();
        ZoneId zone = props.zone();

        Map<String, String> projectNames = projectNames(token);

        List<TodoTask> tasks = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            String c = cursor;
            Page<TaskJson> page = http.get()
                    .uri("/tasks/filter", (UriBuilder b) -> {
                        b.queryParam("query", "{query}").queryParam("limit", 200);
                        if (c != null) b.queryParam("cursor", "{cursor}");
                        return c == null ? b.build(filter) : b.build(filter, c);
                    })
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Page<TaskJson>>() {});
            if (page == null || page.results() == null) break;
            for (TaskJson t : page.results()) {
                tasks.add(toTask(t, projectNames, today, zone));
            }
            cursor = page.nextCursor();
        } while (cursor != null && ++pages < 10);

        // Overdue first, then by priority, then by time, then by date.
        tasks.sort(Comparator
                .comparing((TodoTask t) -> !t.overdue())
                .thenComparingInt(TodoTask::priority)
                .thenComparing(t -> t.dueTime() == null ? LocalTime.MAX : t.dueTime())
                .thenComparing(t -> t.dueDate() == null ? LocalDate.MAX : t.dueDate()));
        return tasks;
    }

    private Map<String, String> projectNames(String token) {
        Map<String, String> names = new HashMap<>();
        String cursor = null;
        int pages = 0;
        do {
            String c = cursor;
            Page<ProjectJson> page = http.get()
                    .uri("/projects", (UriBuilder b) -> {
                        b.queryParam("limit", 200);
                        if (c != null) b.queryParam("cursor", "{cursor}");
                        return c == null ? b.build() : b.build(c);
                    })
                    .header("Authorization", "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<Page<ProjectJson>>() {});
            if (page == null || page.results() == null) break;
            for (ProjectJson p : page.results()) {
                // Don't print "#Inbox" on every inbox task.
                names.put(p.id(), Boolean.TRUE.equals(p.inboxProject()) ? "" : p.name());
            }
            cursor = page.nextCursor();
        } while (cursor != null && ++pages < 10);
        return names;
    }

    private static TodoTask toTask(TaskJson t, Map<String, String> projects, LocalDate today, ZoneId zone) {
        LocalDate date = null;
        LocalTime time = null;
        if (t.due() != null) {
            String raw = t.due().datetime() != null ? t.due().datetime() : t.due().date();
            if (raw != null) {
                if (raw.length() == 10) {
                    date = LocalDate.parse(raw);
                } else if (raw.endsWith("Z")) {
                    LocalDateTime local = LocalDateTime.ofInstant(Instant.parse(raw), zone);
                    date = local.toLocalDate();
                    time = local.toLocalTime();
                } else {
                    LocalDateTime local = LocalDateTime.parse(raw.length() > 19 ? raw.substring(0, 19) : raw);
                    date = local.toLocalDate();
                    time = local.toLocalTime();
                }
            }
        }
        // Todoist API: 4 = p1 (urgent) ... 1 = p4 (none). Flip it to match what you see in the app.
        int apiPriority = t.priority() == null ? 1 : t.priority();
        int priority = 5 - Math.max(1, Math.min(4, apiPriority));
        boolean overdue = date != null && date.isBefore(today);
        return new TodoTask(t.content(), projects.getOrDefault(t.projectId(), ""), priority, date, time, overdue);
    }

    // ------------------------------------------------------------------ Todoist JSON

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page<T>(List<T> results, @JsonProperty("next_cursor") String nextCursor) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TaskJson(
            String id,
            String content,
            Integer priority,
            @JsonProperty("project_id") String projectId,
            Due due) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Due(String date, String datetime, String timezone) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ProjectJson(
            String id,
            String name,
            @JsonProperty("inbox_project") Boolean inboxProject) {}
}
