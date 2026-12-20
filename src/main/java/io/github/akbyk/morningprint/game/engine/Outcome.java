package io.github.akbyk.morningprint.game.engine;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a catch-up produced: digest lines for Telegram, slips to print, rows to store. */
public final class Outcome {

    /** A slip to print. type is e.g. "trophy"; data is a snapshot of everything the slip shows. */
    public record Print(String type, Map<String, Object> data, Instant at) {}

    /** One line of the append-only game_event log. */
    public record Event(String type, Map<String, Object> data, Instant at) {}

    /** A digest line, plus the completion key it belongs to (so a reply can move its stat). */
    public record Line(String text, String completionKey) {}

    /** A credited completion, as stored in the completion table. stat is null without a character. */
    public record Credit(String taskId, String occurrenceKey, Instant completedAt, String content, String kind,
                         Stat stat, int xp, int gold, int damage, Long targetMonsterId) {
        public String key() {
            return taskId + "|" + occurrenceKey;
        }
    }

    /** One day judged by the daily tick, for murphy_log. */
    public record MurphyDay(LocalDate date, int completions, boolean slain) {}

    public final List<Line> digest = new ArrayList<>();
    public final List<Print> prints = new ArrayList<>();
    public final List<Event> events = new ArrayList<>();
    public final List<Credit> credits = new ArrayList<>();
    public final List<MurphyDay> murphyDays = new ArrayList<>();
    public final List<Model.AlignmentEvent> alignment = new ArrayList<>();
    /** Epitaphs of heroes who were LOST, for the Hall of the Fallen. */
    public final List<Map<String, Object>> fallen = new ArrayList<>();

    void line(String text) {
        digest.add(new Line(text, null));
    }

    void line(String text, String completionKey) {
        digest.add(new Line(text, completionKey));
    }

    void print(String type, Instant at, Map<String, Object> data) {
        prints.add(new Print(type, data, at));
    }

    void event(String type, Instant at, Object... kv) {
        events.add(new Event(type, map(kv), at));
    }

    public boolean changedAnything() {
        return !digest.isEmpty() || !prints.isEmpty() || !events.isEmpty() || !credits.isEmpty();
    }

    static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }
}
