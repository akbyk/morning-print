package io.github.akbyk.morningprint.game;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.engine.Bestiary;
import io.github.akbyk.morningprint.game.engine.Cards;
import io.github.akbyk.morningprint.game.engine.GameEngine;
import io.github.akbyk.morningprint.game.engine.Model.Character;
import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.State;
import io.github.akbyk.morningprint.game.engine.Outcome;
import io.github.akbyk.morningprint.game.engine.Stat;
import io.github.akbyk.morningprint.game.engine.Model;
import io.github.akbyk.morningprint.game.print.PrintOutbox;
import io.github.akbyk.morningprint.game.source.DungeonCalendar;
import io.github.akbyk.morningprint.game.source.GameTodoist;
import io.github.akbyk.morningprint.game.source.Mappers;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import io.github.akbyk.morningprint.game.store.GameStore;
import io.github.akbyk.morningprint.game.telegram.TelegramApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Runs the game: one catch-up per wake (cron, Telegram, startup), always inside a single
 * transaction holding the advisory lock, so a crash replays cleanly and two runs never overlap.
 */
@Service
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameService {

    private static final Logger log = LoggerFactory.getLogger(GameService.class);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH);
    /** How far back completions are re-read on each wake; dedup makes the overlap harmless. */
    private static final Duration OVERLAP = Duration.ofDays(1);
    /** The free plan keeps a week of activity history. */
    private static final Duration MAX_LOOKBACK = Duration.ofDays(7);

    private final GameStore store;
    private final GameEngine engine;
    private final GameTodoist todoist;
    private final DungeonCalendar calendar;
    private final PrintOutbox outbox;
    private final TelegramApi telegram;
    private final TransactionTemplate tx;
    private final GameProperties props;
    private final GameSchema schema;
    private final ZoneId zone;
    private final Map<String, Stat> labelRules = new HashMap<>();
    private final Map<String, Stat> projectRules = new HashMap<>();

    public GameService(GameStore store, GameEngine engine, GameTodoist todoist, DungeonCalendar calendar,
                       PrintOutbox outbox, TelegramApi telegram, TransactionTemplate gameTx, GameProperties props,
                       BriefProperties brief, GameSchema schema) {
        this.schema = schema;
        this.store = store;
        this.engine = engine;
        this.todoist = todoist;
        this.calendar = calendar;
        this.outbox = outbox;
        this.telegram = telegram;
        this.tx = gameTx;
        this.props = props;
        this.zone = brief.zone();
        rules(props.labels(), labelRules);
        rules(props.projects(), projectRules);
    }

    private static void rules(Map<String, String> from, Map<String, Stat> into) {
        if (from == null) return;
        from.forEach((k, v) -> into.put(k.toLowerCase(Locale.forLanguageTag("tr")).strip(), Stat.parse(v)));
    }

    public ZoneId zone() {
        return zone;
    }

    public GameEngine engine() {
        return engine;
    }

    // ------------------------------------------------------------------ the wake

    public record WakeResult(boolean ran, int completions, int digestLines, int prints, int published, String error) {
        public String summary() {
            if (error != null) return "catch-up failed: " + error;
            if (!ran) return "another catch-up is running";
            return "caught up: " + completions + " completion(s), " + prints + " slip(s) queued, " + published + " printed";
        }
    }

    /** A full catch-up. Skips if another one is running right now (that one covers this wake). */
    public WakeResult wake(String reason) {
        return catchUp(reason, false);
    }

    /** Catch up unless one ran in the last minute: commands use this so they stay snappy. */
    public void freshen() {
        String last = store.checkpoint("last_catch_up").orElse(null);
        if (last != null && Instant.parse(last).isAfter(Instant.now().minusSeconds(60))) return;
        catchUp("command", true);
    }

    private WakeResult catchUp(String reason, boolean wait) {
        Instant now = Instant.now();
        List<byte[]> photos = new ArrayList<>();
        Outcome[] done = new Outcome[1];
        WakeResult result;
        try {
            schema.ensure();
            result = tx.execute(status -> {
                if (wait) store.lock();
                else if (!store.tryLock()) return new WakeResult(false, 0, 0, 0, 0, null);
                Outcome out = runLocked(now, photos);
                done[0] = out;
                int published = outbox.publishDue(now);
                store.setCheckpoint("last_catch_up", now.toString());
                store.prune(now);
                return new WakeResult(true, out.credits.size(), out.digest.size(), out.prints.size(), published, null);
            });
        } catch (Exception e) {
            log.warn("Catch-up ({}) failed: {}", reason, e.toString());
            return new WakeResult(false, 0, 0, 0, 0, e.getMessage());
        }
        if (done[0] != null) afterCommit(done[0], photos);
        log.info("Wake ({}): {}", reason, result.summary());
        return result;
    }

    private Outcome runLocked(Instant now, List<byte[]> photos) {
        State s = store.load(now, zone, labelRules, projectRules);

        List<Completion> completions = List.of();
        List<TaskSnap> tasksNow = null;
        if (todoist.isConfigured()) {
            GameTodoist.User user = todoist.user();
            s.dailyGoal = user.dailyGoal();
            Map<String, String> projects = todoist.projects();
            List<Json.Node> active = todoist.activeTasks();
            tasksNow = Mappers.snapshots(active, projects, zone);
            Instant from = store.checkpoint("completions_until").map(Instant::parse).orElse(now.minus(OVERLAP)).minus(OVERLAP);
            if (from.isBefore(now.minus(MAX_LOOKBACK))) from = now.minus(MAX_LOOKBACK);
            completions = todoist.completions(from, now, user.id(), active, projects);
        }
        List<DungeonEvent> events = calendar.isConfigured() ? calendar.events(now) : null;

        Outcome out = engine.catchUp(s, completions, events, tasksNow, now);
        queuePrints(out, now, photos);
        store.save(s, out);
        store.setCheckpoint("completions_until", now.toString());
        return out;
    }

    private void queuePrints(Outcome out, Instant now, List<byte[]> photos) {
        for (Outcome.Print p : out.prints) {
            byte[] png = outbox.enqueue(p, now);
            photos.add(png);
        }
    }

    /** Telegram messages go out only after the transaction committed. */
    private void afterCommit(Outcome out, List<byte[]> photos) {
        Long owner = ownerChatId();
        if (owner == null || !telegram.isConfigured()) return;
        if (!out.digest.isEmpty()) sendDigest(owner, out);
        if (props.print() != null && props.print().photosToTelegram()) {
            for (byte[] png : photos) telegram.sendPhoto(owner, png, null);
        }
    }

    // ------------------------------------------------------------------ the digest

    private void sendDigest(long chat, Outcome out) {
        StringBuilder sb = new StringBuilder("⚔ PROVING GROUNDS · ").append(WHEN.format(Instant.now().atZone(zone))).append("\n\n");
        Map<Integer, String> numbered = new HashMap<>();
        int n = 0, shown = 0;
        for (Outcome.Line l : out.digest) {
            String text = l.text();
            if (l.completionKey() != null) {
                n++;
                numbered.put(n, l.completionKey());
                text = n + ". " + text;
            }
            if (sb.length() + text.length() > 3500) continue; // Telegram's limit is 4096
            sb.append(text).append('\n');
            shown++;
        }
        if (shown < out.digest.size()) sb.append("…and ").append(out.digest.size() - shown).append(" more.\n");
        String status = statusLine();
        if (status != null) sb.append('\n').append(status);
        if (!numbered.isEmpty()) sb.append("\n\nWrong stat? Reply to this message with a number and a stat, e.g. \"2 cha\".");
        Long id = telegram.send(chat, sb.toString());
        if (id != null && !numbered.isEmpty()) {
            tx.executeWithoutResult(st -> numbered.forEach((line, key) -> store.rememberDigestLine(id, line, key)));
        }
    }

    private String statusLine() {
        return tx.execute(st -> {
            State s = store.load(Instant.now(), zone, labelRules, projectRules);
            Character ch = s.character;
            if (ch == null) return "No hero yet. Send /roll <name> to create one.";
            return "❤ " + Math.max(0, ch.hp) + "/" + ch.maxHp(engine.config()) + " · Lv " + ch.level
                    + " · XP " + ch.xp + "/" + engine.config().totalXpFor(ch.level + 1) + " · " + ch.gold + "g";
        });
    }

    // ------------------------------------------------------------------ commands

    /**
     * Runs a change against the current state under the lock and saves it, queueing any prints.
     * The function gets the state and an Outcome to add prints/events to, and returns a reply.
     */
    public String change(BiFunction<State, Outcome, String> f) {
        Instant now = Instant.now();
        List<byte[]> photos = new ArrayList<>();
        Outcome[] out = new Outcome[1];
        schema.ensure();
        String reply = tx.execute(st -> {
            store.lock();
            State s = store.load(now, zone, labelRules, projectRules);
            engine.refreshEffects(s, now);
            Outcome o = new Outcome();
            String r = f.apply(s, o);
            queuePrints(o, now, photos);
            store.save(s, o);
            outbox.publishDue(now);
            out[0] = o;
            return r;
        });
        Long owner = ownerChatId();
        if (owner != null && out[0] != null) {
            for (byte[] png : photos) telegram.sendPhoto(owner, png, null);
        }
        return reply;
    }

    /** Reads the state without changing anything. */
    public <T> T read(java.util.function.Function<State, T> f) {
        schema.ensure();
        return tx.execute(st -> {
            State s = store.load(Instant.now(), zone, labelRules, projectRules);
            engine.refreshEffects(s, Instant.now());
            return f.apply(s);
        });
    }

    /** What /sheet did. */
    public enum SheetPrint { NO_HERO, PRINTING, QUEUED }

    /**
     * Prints the character sheet right away, even during quiet hours: you asked for it.
     * Falls back to the queue if the broker can't be reached.
     */
    public SheetPrint printSheet() {
        SheetPrint[] result = {SheetPrint.NO_HERO};
        change((s, o) -> {
            if (s.character == null) return null;
            Instant now = Instant.now();
            Outcome.Print p = new Outcome.Print("sheet", Cards.sheet(s, engine.config(), now), now);
            result[0] = outbox.printNow(p, now) ? SheetPrint.PRINTING : SheetPrint.QUEUED;
            return null;
        });
        return result[0];
    }

    /** Prints the Hall of the Fallen. */
    public void printHall(List<Json.Node> fallen) {
        change((s, o) -> {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (Json.Node e : fallen) rows.add(e.map());
            Map<String, Object> data = new HashMap<>();
            data.put("fallen", rows);
            outbox.enqueue(new Outcome.Print("hall", data, Instant.now()), Instant.now());
            return null;
        });
    }

    /** Prints the bestiary and returns it as text. */
    public String bestiary() {
        return change((s, o) -> {
            Map<String, Object> b = engine.bestiary(s);
            o.prints.add(new Outcome.Print("bestiary", b, Instant.now()));
            StringBuilder sb = new StringBuilder("📕 BESTIARY\n");
            for (String k : List.of("slain", "fled", "struck")) {
                List<?> rows = (List<?>) b.get(k);
                sb.append('\n').append(switch (k) {
                    case "slain" -> "Slain";
                    case "fled" -> "Escaped";
                    default -> "Struck you";
                }).append(" (").append(rows.size()).append(")\n");
                for (Object r : rows) {
                    Map<?, ?> m = (Map<?, ?>) r;
                    sb.append(" · ").append(m.get("name")).append(" — ").append(m.get("date"));
                    if (m.get("early") != null) sb.append(", ").append(m.get("early")).append("d early");
                    sb.append('\n');
                }
            }
            return sb.append("\nThe bestiary is printing.").toString();
        });
    }

    public byte[] previewSheet() {
        return read(s -> s.character == null ? null
                : outbox.preview(new Outcome.Print("sheet", Cards.sheet(s, engine.config(), Instant.now()), Instant.now())));
    }

    public String status() {
        return read(s -> {
            Character ch = s.character;
            Instant now = Instant.now();
            StringBuilder sb = new StringBuilder();
            if (ch == null) {
                sb.append("No hero yet. Send /roll <name> to create one.\n");
            } else {
                sb.append("🧙 ").append(ch.name).append(" · Mage Lv ").append(ch.level).append(" · ")
                        .append(ch.mode == io.github.akbyk.morningprint.game.engine.Model.Mode.HARDCORE ? "Hardcore" : "Softcore")
                        .append(ch.alive() ? "" : " · " + ch.status).append('\n');
                sb.append("❤ HP ").append(Math.max(0, ch.hp)).append('/').append(ch.maxHp(engine.config()))
                        .append(" · XP ").append(ch.xp).append('/').append(engine.config().totalXpFor(ch.level + 1))
                        .append(" · ").append(ch.gold).append("g\n");
                Model.Alignment al = engine.config().alignmentOf(s.alignmentScore);
                sb.append("⚖ ").append(al.name().charAt(0)).append(al.name().substring(1).toLowerCase(Locale.ROOT))
                        .append(" (").append(s.alignmentScore > 0 ? "+" : "").append(s.alignmentScore).append(" over 30 days)");
                if (ch.curses > 0) sb.append(" · 💀 cursed (LUCK −").append(engine.config().curseLuckPenalty * ch.curses).append(")");
                long held = s.inventory.stream().filter(Model.Item::held).count();
                if (held > 0) sb.append(" · 🎒 ").append(held).append(held == 1 ? " item" : " items");
                sb.append('\n');
                if (ch.status == Model.Status.DEAD || ch.status == Model.Status.ASHES) {
                    boolean dead = ch.status == Model.Status.DEAD;
                    int tithe = (dead ? engine.config().titheDead : engine.config().titheAshes) * ch.level;
                    Instant since = ch.statusSince != null ? ch.statusSince : ch.diedAt;
                    long left = engine.config().decayDays - (since == null ? 0 : Duration.between(since, now).toDays());
                    sb.append(dead ? "💀 DEAD. " : "⚱ ASHES. ").append("/temple costs ").append(tithe).append(" gold (")
                            .append(Math.round(engine.resurrectChance(s) * 100)).append("% chance). ")
                            .append(dead ? "Turns to ashes" : "Lost forever").append(" in ").append(Math.max(0, left)).append(" day(s).\n");
                }
                int today = s.completionsPerDay.getOrDefault(now.atZone(zone).toLocalDate(), 0);
                sb.append("👻 Murphy's Ghost: ").append(s.murphyKillCount).append(" kills");
                if (s.murphyStreak > 1) sb.append(", ").append(s.murphyStreak).append("-day streak");
                sb.append(" · today ").append(today).append('/').append(s.dailyGoal).append('\n');
                if (s.campSince != null) sb.append("⛺ Camping since ").append(WHEN.format(s.campSince.atZone(zone))).append(". /leave to go on.\n");
                if (!s.zombies.isEmpty()) sb.append("🧟 ").append(s.zombies.size()).append(s.zombies.size() == 1 ? " zombie" : " zombies")
                        .append(" in your backlog (finish or delete them).\n");
                if (ch.spellsKnown > 0) {
                    sb.append("📖 Spell points:");
                    for (int n = 1; n <= ch.spellsKnown; n++) sb.append(" L").append(n).append(' ').append(ch.spellPoints[n - 1]);
                    if (ch.blessingLuck > 0) sb.append(" · 🙏 blessed (+").append(ch.blessingLuck).append(" LUCK)");
                    sb.append('\n');
                }
                sb.append(ch.lastRestAt == null ? "🛏 No rest yet: complete \"Rest at the Inn\" to heal and level up.\n"
                        : "🛏 Last rest " + Duration.between(ch.lastRestAt, now).toDays() + " day(s) ago.\n");
            }
            List<Monster> living = s.monsters.values().stream().filter(Monster::alive)
                    .sorted(Comparator.comparing((Monster m) -> m.arriveAt)).toList();
            if (living.isEmpty()) {
                sb.append("\nThe dungeon is quiet. No monsters.");
            } else {
                sb.append("\nMonsters:\n");
                for (Monster m : living) {
                    sb.append(' ').append(m.id).append(". ").append(Bestiary.shownName(m)).append(" — ")
                            .append(WHEN.format(m.arriveAt.atZone(zone))).append(" (").append(until(now, m.arriveAt)).append(") — HP ")
                            .append(m.identified() ? m.hp + "/" + m.maxHp : "???").append(m.pinned ? " «target»" : "").append('\n');
                }
            }
            return sb.toString().strip();
        });
    }

    public static String until(Instant now, Instant then) {
        Duration d = Duration.between(now, then);
        if (d.isNegative()) return "now";
        if (d.toDays() >= 1) return "in " + d.toDays() + "d";
        if (d.toHours() >= 1) return "in " + d.toHours() + "h";
        return "in " + Math.max(1, d.toMinutes()) + "m";
    }

    public Long ownerChatId() {
        return props.telegram() == null ? null : props.telegram().ownerChatId();
    }

    public GameSchema schema() {
        return schema;
    }

    public GameStore store() {
        return store;
    }

    /** For the bot's small direct queries: the schema first, then a transaction. */
    public TransactionTemplate tx() {
        schema.ensure();
        return tx;
    }
}
