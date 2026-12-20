package io.github.akbyk.morningprint.game.store;

import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.engine.Model.Character;
import io.github.akbyk.morningprint.game.engine.Model.Item;
import io.github.akbyk.morningprint.game.engine.Model.ItemState;
import io.github.akbyk.morningprint.game.engine.Model.Rarity;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import io.github.akbyk.morningprint.game.engine.Model.WishItem;
import io.github.akbyk.morningprint.game.engine.Priority;
import io.github.akbyk.morningprint.game.engine.Model.Mode;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.MonsterStatus;
import io.github.akbyk.morningprint.game.engine.Model.MonsterType;
import io.github.akbyk.morningprint.game.engine.Model.Size;
import io.github.akbyk.morningprint.game.engine.Model.State;
import io.github.akbyk.morningprint.game.engine.Model.Status;
import io.github.akbyk.morningprint.game.engine.Outcome;
import io.github.akbyk.morningprint.game.engine.Stat;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Loads the whole game state, and saves it back with everything a catch-up produced. Always used
 * inside one transaction (see GameService), so a crash halfway leaves nothing half-saved.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameStore {

    /** Any fixed number: the advisory lock that keeps two catch-ups from running at once. */
    private static final long LOCK_KEY = 0x50524F56L; // "PROV"

    private final JdbcClient db;

    public GameStore(JdbcClient gameJdbc) {
        this.db = gameJdbc;
    }

    // ------------------------------------------------------------------ locking

    /** Waits for the lock; released automatically when the transaction ends. */
    public void lock() {
        db.sql("select 1 from (select pg_advisory_xact_lock(:k)) l").param("k", LOCK_KEY).query(Integer.class).single();
    }

    /** Takes the lock if it's free; false means another catch-up is running right now. */
    public boolean tryLock() {
        return Boolean.TRUE.equals(db.sql("select pg_try_advisory_xact_lock(:k)").param("k", LOCK_KEY)
                .query(Boolean.class).single());
    }

    // ------------------------------------------------------------------ loading

    public State load(Instant now, ZoneId zone, Map<String, Stat> labelRules, Map<String, Stat> projectRules) {
        State s = new State();
        s.labelRules.putAll(labelRules);
        s.projectRules.putAll(projectRules);

        s.character = db.sql("select * from hero where status <> 'LOST' order by id desc limit 1")
                .query(this::hero).optional().orElse(null);
        if (s.character != null) {
            Character ch = s.character;
            db.sql("select stat, value, stat_xp_since_rest from hero_stat where hero_id = :id")
                    .param("id", ch.id)
                    .query((rs, n) -> {
                        Stat st = Stat.valueOf(rs.getString("stat"));
                        ch.stats.put(st, rs.getInt("value"));
                        int xp = rs.getInt("stat_xp_since_rest");
                        if (xp != 0) ch.statXpSinceRest.put(st, xp);
                        return st;
                    }).list();
        }

        for (Monster m : db.sql("select * from monster order by id").query(this::monster).list()) {
            s.monsters.put(m.eventId, m);
        }

        db.sql("select task_id, occurrence_key from completion")
                .query((rs, n) -> s.creditedKeys.add(rs.getString(1) + "|" + rs.getString(2))).list();

        OffsetDateTime since = odt(now.minusSeconds(14L * 86400));
        db.sql("select task_id, occurrence_key, completed_at, stat, xp from completion where completed_at > :since")
                .param("since", since)
                .query((rs, n) -> {
                    String key = rs.getString("task_id") + "|" + rs.getString("occurrence_key");
                    Instant at = instant(rs, "completed_at");
                    LocalDate day = at.atZone(zone).toLocalDate();
                    if (!day.isBefore(now.atZone(zone).toLocalDate().minusDays(9))) {
                        s.completionsPerDay.merge(day, 1, Integer::sum);
                    }
                    String stat = rs.getString("stat");
                    if (stat != null) {
                        s.completionStats.put(key, Stat.valueOf(stat));
                        s.completionXp.put(key, rs.getInt("xp"));
                        s.completionTimes.put(key, at);
                    }
                    return key;
                }).list();

        db.sql("select day from murphy_log where slain and day > :from")
                .param("from", now.atZone(zone).toLocalDate().minusDays(9))
                .query((rs, n) -> s.murphyKills.add(rs.getObject("day", LocalDate.class))).list();

        db.sql("select word, stat from keyword_rule order by taught desc, id")
                .query((rs, n) -> s.keywordRules.put(rs.getString("word"), Stat.valueOf(rs.getString("stat")))).list();

        db.sql("select task_id, max(completed_at) as last from completion where completed_at > :since group by task_id")
                .param("since", since)
                .query((rs, n) -> s.lastCompletion.put(rs.getString("task_id"), instant(rs, "last"))).list();

        s.wishlist.addAll(wishlist());
        if (s.character != null) {
            long heroId = s.character.id;
            s.alignmentScore = db.sql("select coalesce(sum(points), 0) from alignment_event where hero_id = :id and at > :since")
                    .param("id", heroId).param("since", odt(now.minusSeconds(30L * 86400)))
                    .query(Integer.class).single();
            s.inventory.addAll(db.sql("select * from item where hero_id = :id and state in ('UNIDENTIFIED', 'IDENTIFIED') order by id")
                    .param("id", heroId).query(this::item).list());
        }

        Map<String, String> cp = checkpoints();
        s.murphyKillCount = intOr(cp.get("murphy_kill_count"), 0);
        s.murphyStreak = intOr(cp.get("murphy_streak"), 0);
        s.nextMonsterId = Math.max(intOr(cp.get("next_monster_id"), 1),
                db.sql("select coalesce(max(id), 0) + 1 from monster").query(Long.class).single().intValue());
        s.dailyGoal = intOr(cp.get("daily_goal"), 5);
        s.roomCap = cp.get("room_cap");
        if (cp.get("last_tick_date") != null) s.lastTickDate = LocalDate.parse(cp.get("last_tick_date"));
        s.nextItemId = Math.max(intOr(cp.get("next_item_id"), 1),
                db.sql("select coalesce(max(id), 0) + 1 from item").query(Long.class).single().intValue());
        s.inheritedXp = intOr(cp.get("inherited_xp"), 0);
        s.effects.addAll(readEffects(cp.get("effects")));
        if (cp.get("zombies") != null) for (Json.Node z : Json.parse(cp.get("zombies")).list()) s.zombies.add(z.text());
        if (cp.get("zilwan_at") != null) s.zilwanAt = Instant.parse(cp.get("zilwan_at"));
        if (cp.get("camp_since") != null) s.campSince = Instant.parse(cp.get("camp_since"));
        if (cp.get("camp_days") != null) {
            Json.parse(cp.get("camp_days")).map().forEach((k, v) -> s.campDays.put(k, ((Number) v).intValue()));
        }
        if (cp.get("snapshot_at") != null) {
            s.snapshotAt = Instant.parse(cp.get("snapshot_at"));
            for (TaskSnap t : readSnapshot(cp.get("task_snapshot"))) s.tasks.put(t.id(), t);
        }
        return s;
    }

    private Character hero(ResultSet rs, int n) throws SQLException {
        Character ch = new Character();
        ch.id = rs.getLong("id");
        ch.name = rs.getString("name");
        ch.status = Status.valueOf(rs.getString("status"));
        ch.mode = Mode.valueOf(rs.getString("mode"));
        ch.level = rs.getInt("level");
        ch.xp = rs.getInt("xp");
        ch.hp = rs.getInt("hp");
        ch.gold = rs.getInt("gold");
        ch.createdAt = instant(rs, "created_at");
        ch.diedAt = instant(rs, "died_at");
        ch.causeOfDeath = rs.getString("cause_of_death");
        ch.lastRestAt = instant(rs, "last_rest_at");
        ch.killsSinceRest = rs.getInt("kills_since_rest");
        ch.goldSinceRest = rs.getInt("gold_since_rest");
        ch.xpSinceRest = rs.getInt("xp_since_rest");
        ch.questsSinceRest = rs.getInt("quests_since_rest");
        ch.datedQuestsSinceRest = rs.getInt("dated_quests_since_rest");
        ch.datedQuestsOnTimeSinceRest = rs.getInt("dated_on_time_since_rest");
        ch.pendingLuck = rs.getInt("pending_luck");
        ch.totalKills = rs.getInt("total_kills");
        ch.totalCompletions = rs.getInt("total_completions");
        ch.statusSince = instant(rs, "status_since");
        ch.curses = rs.getInt("curses");
        ch.stunned = rs.getBoolean("stunned");
        ch.templeAttempts = rs.getInt("temple_attempts");
        ch.spellsKnown = rs.getInt("spells_known");
        String[] points = rs.getString("spell_points").split(",");
        for (int i = 0; i < Math.min(7, points.length); i++) ch.spellPoints[i] = intOr(points[i].strip(), 0);
        String titles = rs.getString("titles");
        if (titles != null && !titles.isBlank()) ch.titles.addAll(Arrays.asList(titles.split("\\|")));
        return ch;
    }

    private Item item(ResultSet rs, int n) throws SQLException {
        Item it = new Item();
        it.id = rs.getLong("id");
        it.rarity = Rarity.valueOf(rs.getString("rarity"));
        it.classLabel = rs.getString("class_label");
        long wish = rs.getLong("wishlist_item_id");
        it.wishlistItemId = rs.wasNull() ? null : wish;
        it.name = rs.getString("name");
        it.cursed = rs.getBoolean("cursed");
        it.state = ItemState.valueOf(rs.getString("state"));
        it.foundAt = instant(rs, "found_at");
        it.source = rs.getString("source");
        return it;
    }

    private Monster monster(ResultSet rs, int n) throws SQLException {
        Monster m = new Monster();
        m.id = rs.getLong("id");
        m.eventId = rs.getString("event_id");
        m.eventTitle = rs.getString("title");
        m.type = MonsterType.valueOf(rs.getString("type"));
        m.size = Size.valueOf(rs.getString("size"));
        m.maxHp = rs.getInt("max_hp");
        m.hp = rs.getInt("hp");
        m.spawnAt = instant(rs, "spawn_at");
        m.arriveAt = instant(rs, "arrive_at");
        m.identifiedAt = instant(rs, "identified_at");
        m.status = MonsterStatus.valueOf(rs.getString("status"));
        m.moveCount = rs.getInt("move_count");
        m.pinned = rs.getBoolean("pinned");
        m.endedAt = instant(rs, "ended_at");
        m.slainBy = rs.getString("slain_by");
        m.waiting = rs.getBoolean("waiting");
        m.morlis = rs.getBoolean("morlis");
        return m;
    }

    // ------------------------------------------------------------------ saving

    public void save(State s, Outcome out) {
        if (s.character != null) saveHero(s.character);
        for (Monster m : s.monsters.values()) saveMonster(m);
        Long heroId = s.character == null ? null : s.character.id;
        for (Outcome.Credit c : out.credits) {
            db.sql("""
                    insert into completion (task_id, occurrence_key, completed_at, content, kind, stat, xp, gold,
                                            damage, target_monster_id, hero_id)
                    values (:task, :occ, :at, :content, :kind, :stat, :xp, :gold, :damage, :target, :hero)
                    on conflict (task_id, occurrence_key) do nothing""")
                    .param("task", c.taskId()).param("occ", c.occurrenceKey()).param("at", odt(c.completedAt()))
                    .param("content", c.content()).param("kind", c.kind())
                    .param("stat", c.stat() == null ? null : c.stat().name())
                    .param("xp", c.xp()).param("gold", c.gold()).param("damage", c.damage())
                    .param("target", c.targetMonsterId()).param("hero", c.stat() == null ? null : heroId)
                    .update();
        }
        for (Outcome.MurphyDay d : out.murphyDays) {
            db.sql("""
                    insert into murphy_log (day, completions, slain) values (:day, :n, :slain)
                    on conflict (day) do update set completions = excluded.completions, slain = excluded.slain""")
                    .param("day", d.date()).param("n", d.completions()).param("slain", d.slain()).update();
        }
        for (Outcome.Event e : out.events) {
            db.sql("insert into game_event (type, payload, at) values (:type, cast(:payload as jsonb), :at)")
                    .param("type", e.type()).param("payload", Json.write(e.data())).param("at", odt(e.at())).update();
        }
        if (s.character != null) {
            for (Item it : s.inventory) saveItem(s.character.id, it);
            for (var a : out.alignment) {
                db.sql("insert into alignment_event (hero_id, task_id, kind, points, at) values (:hero, :task, :kind, :points, :at)")
                        .param("hero", s.character.id).param("task", a.taskId()).param("kind", a.kind())
                        .param("points", a.points()).param("at", odt(a.at())).update();
            }
            for (Map<String, Object> epitaph : out.fallen) {
                db.sql("""
                        insert into hall_of_fallen (hero_id, epitaph, fallen_at) values (:hero, cast(:epitaph as jsonb), :at)
                        on conflict (hero_id) do nothing""")
                        .param("hero", s.character.id).param("epitaph", Json.write(epitaph))
                        .param("at", odt(s.character.statusSince == null ? Instant.now() : s.character.statusSince)).update();
            }
        }
        setCheckpoint("next_item_id", String.valueOf(s.nextItemId));
        setCheckpoint("effects", writeEffects(s.effects));
        setCheckpoint("zombies", Json.write(new java.util.ArrayList<>(s.zombies)));
        setCheckpoint("zilwan_at", s.zilwanAt == null ? null : s.zilwanAt.toString());
        setCheckpoint("camp_since", s.campSince == null ? null : s.campSince.toString());
        setCheckpoint("camp_days", Json.write(s.campDays));
        setCheckpoint("inherited_xp", String.valueOf(s.inheritedXp));
        if (s.snapshotAt != null) {
            setCheckpoint("snapshot_at", s.snapshotAt.toString());
            setCheckpoint("task_snapshot", writeSnapshot(s.tasks.values()));
        }
        setCheckpoint("murphy_kill_count", String.valueOf(s.murphyKillCount));
        setCheckpoint("murphy_streak", String.valueOf(s.murphyStreak));
        setCheckpoint("next_monster_id", String.valueOf(s.nextMonsterId));
        setCheckpoint("daily_goal", String.valueOf(s.dailyGoal));
        setCheckpoint("room_cap", s.roomCap);
        if (s.lastTickDate != null) setCheckpoint("last_tick_date", s.lastTickDate.toString());
    }

    private void saveHero(Character ch) {
        db.sql("""
                insert into hero (id, name, status, mode, level, xp, hp, gold, created_at, died_at, cause_of_death,
                                  last_rest_at, kills_since_rest, gold_since_rest, xp_since_rest, quests_since_rest,
                                  dated_quests_since_rest, dated_on_time_since_rest, pending_luck, total_kills,
                                  total_completions, titles, status_since, curses, stunned, temple_attempts,
                                  spells_known, spell_points)
                values (:id, :name, :status, :mode, :level, :xp, :hp, :gold, :created, :died, :cause,
                        :rest, :kills, :goldw, :xpw, :quests, :dated, :ontime, :luck, :tkills, :tdone, :titles,
                        :since, :curses, :stunned, :temple, :spells, :points)
                on conflict (id) do update set
                    name = excluded.name, status = excluded.status, mode = excluded.mode, level = excluded.level,
                    xp = excluded.xp, hp = excluded.hp, gold = excluded.gold, died_at = excluded.died_at,
                    cause_of_death = excluded.cause_of_death, last_rest_at = excluded.last_rest_at,
                    kills_since_rest = excluded.kills_since_rest, gold_since_rest = excluded.gold_since_rest,
                    xp_since_rest = excluded.xp_since_rest, quests_since_rest = excluded.quests_since_rest,
                    dated_quests_since_rest = excluded.dated_quests_since_rest,
                    dated_on_time_since_rest = excluded.dated_on_time_since_rest,
                    pending_luck = excluded.pending_luck, total_kills = excluded.total_kills,
                    total_completions = excluded.total_completions, titles = excluded.titles,
                    status_since = excluded.status_since, curses = excluded.curses, stunned = excluded.stunned,
                    temple_attempts = excluded.temple_attempts, spells_known = excluded.spells_known,
                    spell_points = excluded.spell_points""")
                .param("id", ch.id).param("name", ch.name).param("status", ch.status.name())
                .param("mode", ch.mode.name()).param("level", ch.level).param("xp", ch.xp).param("hp", ch.hp)
                .param("gold", ch.gold).param("created", odt(ch.createdAt)).param("died", odt(ch.diedAt))
                .param("cause", ch.causeOfDeath).param("rest", odt(ch.lastRestAt))
                .param("kills", ch.killsSinceRest).param("goldw", ch.goldSinceRest).param("xpw", ch.xpSinceRest)
                .param("quests", ch.questsSinceRest).param("dated", ch.datedQuestsSinceRest)
                .param("ontime", ch.datedQuestsOnTimeSinceRest).param("luck", ch.pendingLuck)
                .param("tkills", ch.totalKills).param("tdone", ch.totalCompletions)
                .param("titles", String.join("|", ch.titles))
                .param("since", odt(ch.statusSince)).param("curses", ch.curses).param("stunned", ch.stunned)
                .param("temple", ch.templeAttempts).param("spells", ch.spellsKnown)
                .param("points", java.util.Arrays.stream(ch.spellPoints).mapToObj(String::valueOf)
                        .collect(java.util.stream.Collectors.joining(",")))
                .update();
        for (Stat st : Stat.values()) {
            db.sql("""
                    insert into hero_stat (hero_id, stat, value, stat_xp_since_rest) values (:id, :stat, :value, :xp)
                    on conflict (hero_id, stat) do update set value = excluded.value,
                        stat_xp_since_rest = excluded.stat_xp_since_rest""")
                    .param("id", ch.id).param("stat", st.name()).param("value", ch.stat(st))
                    .param("xp", ch.statXpSinceRest.getOrDefault(st, 0)).update();
        }
    }

    private void saveMonster(Monster m) {
        db.sql("""
                insert into monster (id, event_id, title, type, size, max_hp, hp, spawn_at, arrive_at, identified_at,
                                     status, move_count, pinned, ended_at, slain_by, waiting, morlis)
                values (:id, :event, :title, :type, :size, :max, :hp, :spawn, :arrive, :identified,
                        :status, :moves, :pinned, :ended, :slainBy, :waiting, :morlis)
                on conflict (id) do update set
                    title = excluded.title, type = excluded.type, size = excluded.size, max_hp = excluded.max_hp,
                    hp = excluded.hp, spawn_at = excluded.spawn_at, arrive_at = excluded.arrive_at,
                    identified_at = excluded.identified_at, status = excluded.status,
                    move_count = excluded.move_count, pinned = excluded.pinned, ended_at = excluded.ended_at,
                    slain_by = excluded.slain_by, waiting = excluded.waiting, morlis = excluded.morlis""")
                .param("id", m.id).param("event", m.eventId).param("title", m.eventTitle == null ? "" : m.eventTitle)
                .param("type", m.type.name()).param("size", m.size.name()).param("max", m.maxHp).param("hp", m.hp)
                .param("spawn", odt(m.spawnAt)).param("arrive", odt(m.arriveAt)).param("identified", odt(m.identifiedAt))
                .param("status", m.status.name()).param("moves", m.moveCount).param("pinned", m.pinned)
                .param("ended", odt(m.endedAt)).param("slainBy", m.slainBy)
                .param("waiting", m.waiting).param("morlis", m.morlis)
                .update();
    }

    private void saveItem(long heroId, Item it) {
        db.sql("""
                insert into item (id, hero_id, rarity, class_label, wishlist_item_id, name, cursed, state, found_at, source)
                values (:id, :hero, :rarity, :class, :wish, :name, :cursed, :state, :found, :source)
                on conflict (id) do update set state = excluded.state""")
                .param("id", it.id).param("hero", heroId).param("rarity", it.rarity.name()).param("class", it.classLabel)
                .param("wish", it.wishlistItemId).param("name", it.name).param("cursed", it.cursed)
                .param("state", it.state.name()).param("found", odt(it.foundAt)).param("source", it.source)
                .update();
    }

    // ------------------------------------------------------------------ wishlist and the Hall

    public List<WishItem> wishlist() {
        return db.sql("select id, name, rarity from wishlist_item where active order by id")
                .query((rs, n) -> new WishItem(rs.getLong("id"), rs.getString("name"), Rarity.valueOf(rs.getString("rarity"))))
                .list();
    }

    public long addWish(String name, Rarity rarity) {
        return db.sql("insert into wishlist_item (name, rarity) values (:name, :rarity) returning id")
                .param("name", name).param("rarity", rarity.name()).query(Long.class).single();
    }

    public boolean removeWish(long id) {
        return db.sql("update wishlist_item set active = false where id = :id and active").param("id", id).update() == 1;
    }

    /** Epitaphs of the fallen, newest first. */
    public List<Json.Node> hall() {
        return db.sql("select epitaph::text from hall_of_fallen order by fallen_at desc")
                .query((rs, n) -> Json.parse(rs.getString(1))).list();
    }

    // ------------------------------------------------------------------ the task snapshot (one JSON value)

    public static String writeSnapshot(java.util.Collection<TaskSnap> tasks) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (TaskSnap t : tasks) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("id", t.id());
            m.put("content", t.content());
            m.put("project", t.projectName());
            m.put("due", t.dueDate() == null ? null : t.dueDate().toString());
            m.put("recurring", t.recurring());
            m.put("priority", t.priority().name());
            m.put("parent", t.parentId());
            m.put("added", t.addedAt() == null ? null : t.addedAt().toString());
            m.put("changed", t.lastDueChangeAt() == null ? null : t.lastDueChangeAt().toString());
            rows.add(m);
        }
        return Json.write(rows);
    }

    public static List<TaskSnap> readSnapshot(String json) {
        List<TaskSnap> out = new java.util.ArrayList<>();
        if (json == null || json.isBlank()) return out;
        for (Json.Node n : Json.parse(json).list()) {
            String due = n.get("due").text();
            String added = n.get("added").text();
            String changed = n.get("changed").text();
            out.add(new TaskSnap(n.get("id").text(), n.get("content").text(""), n.get("project").text(),
                    due == null ? null : LocalDate.parse(due), n.get("recurring").bool(),
                    Priority.valueOf(n.get("priority").text("P4")), n.get("parent").text(),
                    added == null ? null : Instant.parse(added), changed == null ? null : Instant.parse(changed)));
        }
        return out;
    }

    public static String writeEffects(List<io.github.akbyk.morningprint.game.engine.Model.Effect> effects) {
        List<Map<String, Object>> rows = new java.util.ArrayList<>();
        for (var e : effects) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("kind", e.kind);
            m.put("target", e.target);
            m.put("count", e.count);
            m.put("until", e.until == null ? null : e.until.toString());
            rows.add(m);
        }
        return Json.write(rows);
    }

    public static List<io.github.akbyk.morningprint.game.engine.Model.Effect> readEffects(String json) {
        List<io.github.akbyk.morningprint.game.engine.Model.Effect> out = new java.util.ArrayList<>();
        if (json == null || json.isBlank()) return out;
        for (Json.Node n : Json.parse(json).list()) {
            String until = n.get("until").text();
            Long count = n.get("count").asLong();
            out.add(new io.github.akbyk.morningprint.game.engine.Model.Effect(n.get("kind").text(), n.get("target").text(),
                    count == null ? 1 : count.intValue(), until == null ? null : Instant.parse(until)));
        }
        return out;
    }

    // ------------------------------------------------------------------ friends

    public record Friend(long chatId, String name, boolean banned, Instant lastBlessedAt) {}

    private static Friend friendRow(ResultSet rs, int n) throws SQLException {
        return new Friend(rs.getLong("chat_id"), rs.getString("name"), rs.getBoolean("banned"), instant(rs, "last_blessed_at"));
    }

    public Optional<Friend> friend(long chatId) {
        return db.sql("select * from friend where chat_id = :id").param("id", chatId).query(GameStore::friendRow).optional();
    }

    public void addFriend(long chatId, String name) {
        db.sql("insert into friend (chat_id, name) values (:id, :name) on conflict (chat_id) do update set name = excluded.name")
                .param("id", chatId).param("name", name).update();
    }

    public List<Friend> friends() {
        return db.sql("select * from friend order by joined_at").query(GameStore::friendRow).list();
    }

    /** Bans (or unbans) by name, case-insensitive. Returns how many matched. */
    public int setBanned(String name, boolean banned) {
        return db.sql("update friend set banned = :b where lower(name) = lower(:name)")
                .param("b", banned).param("name", name.strip()).update();
    }

    public void markBlessed(long chatId, Instant at) {
        db.sql("update friend set last_blessed_at = :at where chat_id = :id").param("at", odt(at)).param("id", chatId).update();
    }

    public long nextHeroId() {
        return db.sql("select nextval('hero_id_seq')").query(Long.class).single();
    }

    public void updateCompletionStat(String completionKey, Stat stat) {
        int bar = completionKey.indexOf('|');
        db.sql("update completion set stat = :stat where task_id = :task and occurrence_key = :occ")
                .param("stat", stat.name()).param("task", completionKey.substring(0, bar))
                .param("occ", completionKey.substring(bar + 1)).update();
    }

    public void teach(String word, Stat stat) {
        db.sql("""
                insert into keyword_rule (word, stat, taught) values (:word, :stat, true)
                on conflict (word) do update set stat = excluded.stat, taught = true""")
                .param("word", word).param("stat", stat.name()).update();
    }

    // ------------------------------------------------------------------ checkpoints

    public Map<String, String> checkpoints() {
        Map<String, String> out = new java.util.HashMap<>();
        db.sql("select name, value from checkpoint").query((rs, n) -> out.put(rs.getString(1), rs.getString(2))).list();
        return out;
    }

    public Optional<String> checkpoint(String name) {
        return db.sql("select value from checkpoint where name = :name").param("name", name)
                .query(String.class).optional();
    }

    public void setCheckpoint(String name, String value) {
        if (value == null) {
            db.sql("delete from checkpoint where name = :name").param("name", name).update();
            return;
        }
        db.sql("insert into checkpoint (name, value) values (:name, :value) "
                        + "on conflict (name) do update set value = excluded.value")
                .param("name", name).param("value", value).update();
    }

    // ------------------------------------------------------------------ print outbox

    public record PrintJob(long id, String type, byte[] image) {}

    public void enqueuePrint(String type, Map<String, Object> payload, byte[] png, Instant created, Instant releaseAfter) {
        db.sql("""
                insert into print_job (type, payload, image, created_at, release_after)
                values (:type, cast(:payload as jsonb), :image, :created, :release)""")
                .param("type", type).param("payload", Json.write(payload)).param("image", png)
                .param("created", odt(created)).param("release", odt(releaseAfter)).update();
    }

    /** Jobs whose quiet hours are over, oldest first, locked so two wakes can't both send them. */
    public List<PrintJob> releasablePrints(Instant now) {
        return db.sql("""
                select id, type, image from print_job
                where published_at is null and release_after <= :now
                order by id limit 20 for update skip locked""")
                .param("now", odt(now))
                .query((rs, n) -> new PrintJob(rs.getLong("id"), rs.getString("type"), rs.getBytes("image")))
                .list();
    }

    public void markPublished(List<Long> ids, Instant at) {
        for (Long id : ids) {
            db.sql("update print_job set published_at = :at where id = :id").param("at", odt(at)).param("id", id).update();
        }
    }

    public int heldPrints() {
        return db.sql("select count(*) from print_job where published_at is null").query(Integer.class).single();
    }

    // ------------------------------------------------------------------ Telegram bookkeeping

    /** True the first time an update id is seen; Telegram may deliver the same update again. */
    public boolean firstTimeSeen(long updateId) {
        return db.sql("insert into telegram_update (update_id) values (:id) on conflict do nothing")
                .param("id", updateId).update() == 1;
    }

    public void rememberDigestLine(long messageId, int lineNo, String completionKey) {
        db.sql("insert into digest_line (message_id, line_no, completion_key) values (:m, :n, :k) on conflict do nothing")
                .param("m", messageId).param("n", lineNo).param("k", completionKey).update();
    }

    /** line number -> completion key, for one digest message. */
    public Map<Integer, String> digestLines(long messageId) {
        Map<Integer, String> out = new java.util.TreeMap<>();
        db.sql("select line_no, completion_key from digest_line where message_id = :m").param("m", messageId)
                .query((rs, n) -> out.put(rs.getInt(1), rs.getString(2))).list();
        return out;
    }

    /** Old bookkeeping that nothing needs anymore. */
    public void prune(Instant now) {
        OffsetDateTime old = odt(now.minusSeconds(30L * 86400));
        db.sql("delete from telegram_update where received_at < :old").param("old", old).update();
        db.sql("delete from print_job where published_at < :old").param("old", old).update();
    }

    // ------------------------------------------------------------------ helpers

    static OffsetDateTime odt(Instant i) {
        return i == null ? null : i.atOffset(ZoneOffset.UTC);
    }

    static Instant instant(ResultSet rs, String col) throws SQLException {
        OffsetDateTime t = rs.getObject(col, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static int intOr(String s, int fallback) {
        try {
            return s == null ? fallback : Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
