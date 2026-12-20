package io.github.akbyk.morningprint.game.source;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.engine.Model.Completion;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What the game needs from Todoist (API v1, free plan): completions from the activity log
 * (which, unlike /tasks/completed, includes every occurrence of recurring tasks), task details,
 * project names and the daily goal. Uses the same token as the newspaper.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameTodoist {

    private static final String BASE = "https://api.todoist.com/api/v1";
    private static final int MAX_PAGES = 20;

    private final BriefProperties props;
    private final RestClient http = RestClient.builder().baseUrl(BASE).build();

    public GameTodoist(BriefProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.todoist() != null && props.todoist().token() != null && !props.todoist().token().isBlank();
    }

    public record User(String id, int dailyGoal) {}

    public User user() {
        Json.Node n = get("/user", b -> b.build());
        Long goal = n.get("daily_goal").asLong();
        return new User(n.get("id").text(), goal == null || goal <= 0 ? 5 : goal.intValue());
    }

    /** All active tasks (raw JSON), for the snapshot and for task details of completions. */
    public List<Json.Node> activeTasks() {
        return paged("/tasks", "results", (b, cursor) -> {
            b.queryParam("limit", 200);
            if (cursor != null) b.queryParam("cursor", "{cursor}");
            return cursor == null ? b.build() : b.build(cursor);
        });
    }

    /**
     * Completions in [from, to). The free plan keeps a week of activity, so wake at least weekly.
     *
     * @param active the active tasks, already fetched (labels and subtasks come from them)
     */
    public List<Completion> completions(Instant from, Instant to, String userId, List<Json.Node> active,
                                        Map<String, String> projects) {
        Instant since = from.truncatedTo(ChronoUnit.SECONDS);
        Instant until = to.truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);

        List<Json.Node> events = paged("/activities", "results", (b, cursor) -> {
            b.queryParam("object_type", "item").queryParam("event_type", "completed")
                    .queryParam("date_from", "{from}").queryParam("date_to", "{to}").queryParam("limit", 100);
            if (cursor != null) b.queryParam("cursor", "{cursor}");
            return cursor == null ? b.build(since.toString(), until.toString())
                    : b.build(since.toString(), until.toString(), cursor);
        });
        if (events.isEmpty()) return List.of();

        // Labels and subtasks aren't in the log: take them from the task lists.
        List<Json.Node> tasks = new ArrayList<>(active);
        tasks.addAll(paged("/tasks/completed/by_completion_date", "items", (b, cursor) -> {
            b.queryParam("since", "{since}").queryParam("until", "{until}").queryParam("limit", 200);
            if (cursor != null) b.queryParam("cursor", "{cursor}");
            return cursor == null ? b.build(since.toString(), until.toString())
                    : b.build(since.toString(), until.toString(), cursor);
        }));
        return Mappers.completions(events, tasks, projects, userId, props.zone());
    }

    public Map<String, String> projects() {
        Map<String, String> out = new HashMap<>();
        for (Json.Node p : paged("/projects", "results", (b, cursor) -> {
            b.queryParam("limit", 200);
            if (cursor != null) b.queryParam("cursor", "{cursor}");
            return cursor == null ? b.build() : b.build(cursor);
        })) {
            String name = p.get("name").text();
            // The Inbox counts as "Inbox" whatever the app's language calls it.
            if (p.any("inbox_project", "is_inbox_project").bool()) name = "Inbox";
            out.put(p.get("id").text(), name);
        }
        return out;
    }

    private interface Page {
        java.net.URI build(UriBuilder b, String cursor);
    }

    private List<Json.Node> paged(String path, String listKey, Page page) {
        List<Json.Node> out = new ArrayList<>();
        String cursor = null;
        for (int i = 0; i < MAX_PAGES; i++) {
            String c = cursor;
            Json.Node n = get(path, b -> page.build(b, c));
            out.addAll(n.get(listKey).list());
            cursor = n.get("next_cursor").text();
            if (cursor == null || cursor.isBlank()) break;
        }
        return out;
    }

    private Json.Node get(String path, Function<UriBuilder, java.net.URI> uri) {
        String body = http.get()
                .uri(path, uri)
                .header("Authorization", "Bearer " + props.todoist().token())
                .retrieve()
                .body(String.class);
        return Json.parse(body == null ? "{}" : body);
    }
}
