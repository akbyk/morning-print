package io.github.akbyk.morningprint.game;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Outcome;
import io.github.akbyk.morningprint.game.print.GameSlips;
import io.github.akbyk.morningprint.game.print.MqttPublisher;
import io.github.akbyk.morningprint.game.print.PrintOutbox;
import io.github.akbyk.morningprint.game.source.DungeonCalendar;
import io.github.akbyk.morningprint.game.source.GameTodoist;
import io.github.akbyk.morningprint.game.telegram.TelegramApi;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Checks every piece of the setup and says, in plain words, what works and what to fix.
 * Reached at GET /game/check (and /check in the game bot).
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class SetupCheck {

    private final JdbcClient db;
    private final GameTodoist todoist;
    private final DungeonCalendar calendar;
    private final TelegramApi telegram;
    private final MqttPublisher mqtt;
    private final GameService game;
    private final GameProperties props;
    private final BriefProperties brief;
    private final GameSlips slips;

    public SetupCheck(JdbcClient gameJdbc, GameTodoist todoist, DungeonCalendar calendar, TelegramApi telegram,
                      MqttPublisher mqtt, GameService game, GameProperties props, BriefProperties brief, GameSlips slips) {
        this.db = gameJdbc;
        this.todoist = todoist;
        this.calendar = calendar;
        this.telegram = telegram;
        this.mqtt = mqtt;
        this.game = game;
        this.props = props;
        this.brief = brief;
        this.slips = slips;
    }

    public String report() {
        List<String> lines = new ArrayList<>();
        int problems = 0;

        try {
            game.schema().ensure();
            String version = db.sql("select max(version) from game_schema_history where success").query(String.class).single();
            lines.add("✅ Database: connected, schema version " + version + ".");
        } catch (Exception e) {
            problems++;
            lines.add("❌ Database: " + reason(e) + " Check GAME_DATABASE_URL (Neon → Connect → the postgresql:// string).");
        }

        if (!todoist.isConfigured()) {
            problems++;
            lines.add("❌ Todoist: no token. Set TODOIST_TOKEN (the newspaper uses the same one).");
        } else {
            try {
                GameTodoist.User u = todoist.user();
                int tasks = todoist.activeTasks().size();
                Map<String, String> projects = todoist.projects();
                lines.add("✅ Todoist: " + tasks + " active tasks, " + projects.size() + " projects, daily goal " + u.dailyGoal() + ".");
                List<String> missing = new ArrayList<>();
                if (props.projects() != null) {
                    for (String p : props.projects().keySet()) {
                        String bare = p.replace("[", "").replace("]", "");
                        if (projects.values().stream().noneMatch(v -> v != null && v.equalsIgnoreCase(bare))) missing.add(bare);
                    }
                }
                if (!missing.isEmpty()) lines.add("   ⚠ Projects in game.projects that Todoist doesn't have: " + String.join(", ", missing)
                        + ". Their tasks fall back to STRENGTH; rename them or edit application.yml.");
            } catch (Exception e) {
                problems++;
                lines.add("❌ Todoist: " + reason(e) + " Is TODOIST_TOKEN right?");
            }
        }

        if (!calendar.isConfigured()) {
            lines.add("⚠ Dungeon calendar: not set (GAME_CALENDAR_ID, GAME_GOOGLE_SERVICE_ACCOUNT). No monsters until it is.");
        } else {
            try {
                List<DungeonEvent> events = calendar.events(Instant.now());
                TreeSet<String> labels = new TreeSet<>();
                for (DungeonEvent e : events) if (e.labelName() != null && !e.labelName().isBlank()) labels.add(e.labelName());
                long upcoming = events.stream().filter(e -> !e.cancelled()).count();
                lines.add("✅ Dungeon calendar: " + upcoming + " event(s) ahead" + (labels.isEmpty() ? ", no labels seen yet." : ", labels: " + labels + "."));
            } catch (Exception e) {
                problems++;
                lines.add("❌ Dungeon calendar: " + reason(e)
                        + " Did you enable the Calendar API, and share the calendar with the service account's email?");
            }
        }

        if (!telegram.isConfigured()) {
            problems++;
            lines.add("❌ Game bot: no token. Set GAME_TELEGRAM_BOT_TOKEN (a second bot from @BotFather).");
        } else {
            Json.Node me = telegram.getMe();
            if (me.isNull()) {
                problems++;
                lines.add("❌ Game bot: Telegram rejected the token.");
            } else {
                lines.add("✅ Game bot: @" + me.get("username").text("?") + ".");
                Json.Node hook = telegram.webhookInfo();
                String url = hook.get("url").text("");
                if (url.isBlank()) {
                    problems++;
                    lines.add("   ❌ No webhook. The app sets it on start from RENDER_EXTERNAL_URL (or GAME_PUBLIC_URL); redeploy, or set GAME_PUBLIC_URL.");
                } else {
                    lines.add("   Webhook: " + url + (hook.get("last_error_message").isNull() ? "" : " (last error: " + hook.get("last_error_message").text() + ")"));
                }
                if (game.ownerChatId() == null) {
                    problems++;
                    lines.add("   ❌ GAME_OWNER_CHAT_ID isn't set. Message the bot once: it replies with your chat id.");
                }
            }
        }

        if (!mqtt.isConfigured()) {
            problems++;
            lines.add("❌ Printer path: GAME_MQTT_URL isn't set (EMQX Cloud: ssl://<deployment address>:8883). Slips wait in the database until it is.");
        } else {
            try {
                mqtt.testConnection();
                lines.add("✅ Printer path: the MQTT broker accepts the app's login. Try GET /game/test-print to print a test slip.");
            } catch (Exception e) {
                problems++;
                lines.add("❌ Printer path: " + reason(e) + " Check GAME_MQTT_URL (ssl://...:8883), username and password.");
            }
        }

        try {
            lines.add("🧙 " + game.status().lines().findFirst().orElse(""));
        } catch (Exception e) {
            lines.add("🧙 Hero: " + reason(e));
        }

        String head = problems == 0 ? "⚔ PROVING GROUNDS: all set. Have fun, and good luck." :
                "⚔ PROVING GROUNDS: " + problems + (problems == 1 ? " thing" : " things") + " to fix.";
        return head + "\n\n" + String.join("\n", lines);
    }

    /** Prints a test slip right away (quiet hours ignored), straight through the broker to the ESP32. */
    public String testPrint() {
        if (!mqtt.isConfigured()) return "GAME_MQTT_URL isn't set.";
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("story", "If you can read this, the app, the broker and the ESP32 are talking. The dungeon is open.");
        Instant now = Instant.now();
        var image = slips.compose(new Outcome.Print("test", data, now)).render();
        int feed = brief.printer() == null ? 0 : brief.printer().feedLines();
        try {
            mqtt.publish("test-" + now.getEpochSecond(), EscPosEncoder.encode(image, feed, true));
            return "Sent a test slip. It should print within seconds if the ESP32 is online; if not, check its Serial Monitor for \"Game:\" lines.";
        } catch (Exception e) {
            return "Couldn't publish: " + reason(e);
        }
    }

    private static String reason(Exception e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) t = t.getCause();
        String m = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        if (m.length() > 160) m = m.substring(0, 160) + "…";
        return m.endsWith(".") ? m : m + ".";
    }
}
