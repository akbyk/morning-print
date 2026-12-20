package io.github.akbyk.morningprint.game.engine;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** The game's data: plain mutable objects, loaded and saved by the persistence layer. */
public final class Model {

    private Model() {}

    public enum Status { ALIVE, DEAD, ASHES, LOST }

    public enum Mode { HARDCORE, SOFTCORE }

    public enum MonsterType { EXAM, INTERVIEW, DEADLINE, GATHERING, WANDERING }

    public enum Size { OGRE, DRAGON, WERDNA }

    /**
     * PENDING: known from the calendar but its spawn window hasn't opened (the player never saw it).
     * UNSEEN/ACTIVE: alive, before/after identification. SLAIN, STRUCK (arrived alive), FLED: ended.
     * GONE: the event disappeared before the monster ever spawned.
     */
    public enum MonsterStatus { PENDING, UNSEEN, ACTIVE, SLAIN, STRUCK, FLED, GONE }

    public enum Rarity { COMMON, UNCOMMON, RARE, LEGENDARY }

    /** CURSED: identified and found cursed (no reward). USED: redeemed with /use. SOLD: sold sight unseen. */
    public enum ItemState { UNIDENTIFIED, IDENTIFIED, CURSED, USED, SOLD }

    public enum Alignment { GOOD, NEUTRAL, EVIL }

    /** A loot drop: a real reward from the wishlist, hidden until identified. */
    public static final class Item {
        public long id;
        public Rarity rarity;
        /** What's shown before identification: ?POTION, ?SCROLL, ?RING, ?STAFF. */
        public String classLabel;
        public Long wishlistItemId;
        /** The wishlist item's name at drop time (so renaming the wishlist doesn't change loot). */
        public String name;
        public boolean cursed;
        public ItemState state = ItemState.UNIDENTIFIED;
        public Instant foundAt;
        /** Where it came from, e.g. "Lich of Embedded Final" or "a quest". */
        public String source;

        public boolean held() {
            return state == ItemState.UNIDENTIFIED || state == ItemState.IDENTIFIED;
        }

        public String shownName() {
            return state == ItemState.UNIDENTIFIED ? classLabel : state == ItemState.CURSED ? "Cursed " + name : name;
        }
    }

    /** One wishlist entry: a real reward, and how rare it should be. */
    public record WishItem(long id, String name, Rarity rarity) {}

    /** A Todoist task as last seen (active tasks only). Drives overdue damage and alignment. */
    public record TaskSnap(String id, String content, String projectName, LocalDate dueDate, boolean recurring,
                           Priority priority, String parentId, Instant addedAt, Instant lastDueChangeAt) {}

    /**
     * A temporary effect: a spell waiting to fire (HALITO, KATINO, SOPIC, MASOPIC, DILTO, MAMORLIS,
     * MALOR) or a friend's BLESSING. Expires at {@code until}; {@code count} is uses left.
     */
    public static final class Effect {
        public String kind;
        /** A task id (KATINO, SOPIC) or a friend's name (BLESSING). */
        public String target;
        public int count = 1;
        public Instant until;

        public Effect() {}

        public Effect(String kind, String target, int count, Instant until) {
            this.kind = kind;
            this.target = target;
            this.count = count;
            this.until = until;
        }

        public boolean activeAt(Instant t) {
            return count > 0 && (until == null || !t.isAfter(until));
        }
    }

    /** One alignment-changing act, kept for 30 days. */
    public record AlignmentEvent(String taskId, String kind, int points, Instant at) {}

    public static final class Character {
        public long id;
        public String name;
        public Status status = Status.ALIVE;
        public Mode mode = Mode.SOFTCORE;
        public int level = 1;
        public int xp;
        public int hp;
        public int gold;
        public Instant createdAt;
        public Instant diedAt;
        public String causeOfDeath;
        /** When the current status (DEAD, ASHES) began: decay counts from here. */
        public Instant statusSince;
        /** Active curses; each takes 2 LUCK until lifted at the Temple. */
        public int curses;
        /** A Stunner trap drained the spellbook until the next rest (matters once spells exist). */
        public boolean stunned;
        public int templeAttempts;
        /** Highest spell level learned (0-7) and points left per spell level (index 0 = level 1). */
        public int spellsKnown;
        public final int[] spellPoints = new int[7];
        /** LUCK from friends' blessings right now (not saved: recomputed from effects). */
        public int blessingLuck;
        public Instant lastRestAt;
        public final Map<Stat, Integer> stats = new EnumMap<>(Stat.class);
        public final Map<Stat, Integer> statXpSinceRest = new EnumMap<>(Stat.class);
        /** Counters since the last rest, for the weekly sheet and AGILITY. */
        public int killsSinceRest;
        public int goldSinceRest;
        public int xpSinceRest;
        public int questsSinceRest;
        public int datedQuestsSinceRest;
        public int datedQuestsOnTimeSinceRest;
        public int pendingLuck;
        /** Lifetime counters, for the sheet and (later) the tombstone. */
        public int totalKills;
        public int totalCompletions;
        public final List<String> titles = new ArrayList<>();

        public int stat(Stat s) {
            return stats.getOrDefault(s, 8);
        }

        public int maxHp(GameConfig c) {
            return c.maxHp(level, stat(Stat.VITALITY));
        }

        public boolean alive() {
            return status == Status.ALIVE;
        }

        /** LUCK as it counts in every roll: curses take theirs. */
        public int luck(GameConfig c) {
            return Math.max(3, stat(Stat.LUCK) - c.curseLuckPenalty * curses + blessingLuck);
        }
    }

    public static final class Monster {
        public long id;
        public String eventId;
        public String eventTitle;
        public MonsterType type;
        public Size size;
        public int maxHp;
        public int hp;
        public Instant spawnAt;
        public Instant arriveAt;
        public Instant identifiedAt;
        public MonsterStatus status = MonsterStatus.PENDING;
        public int moveCount;
        public boolean pinned;
        /** When it was slain, struck, fled or vanished. */
        public Instant endedAt;
        /** The task that killed it, for the bestiary and the trophy. */
        public String slainBy;
        /** Arrived while you camped: it waits at the camp's edge and strikes when the camp ends. */
        public boolean waiting;
        /** MORLIS: its arrival damage is halved. */
        public boolean morlis;

        public boolean alive() {
            return status == MonsterStatus.UNSEEN || status == MonsterStatus.ACTIVE;
        }

        /** Can still be hit at time t: alive and not yet arrived, or waiting at the camp's edge. */
        public boolean hittableAt(Instant t) {
            return alive() && (waiting || !arriveAt.isBefore(t));
        }

        public boolean ended() {
            return !alive() && status != MonsterStatus.PENDING;
        }

        public boolean identified() {
            return identifiedAt != null;
        }
    }

    /** One Todoist completion, from the activity log. */
    public record Completion(
            String taskId,
            /** The completed occurrence (due date for dated tasks, "" for undated): with taskId, the dedup key. */
            String occurrenceKey,
            Instant completedAt,
            String content,
            String projectName,
            List<String> labels,
            Priority priority,
            boolean recurring,
            /** The due date of the completed occurrence, or null. */
            LocalDate dueDate,
            /** True if the task has subtasks (a quest chain parent). */
            boolean chainParent) {

        public String key() {
            return taskId + "|" + occurrenceKey;
        }
    }

    /**
     * One event of the Dungeon calendar as last seen.
     *
     * @param allDayDate the date of an all-day event (null for timed events)
     * @param updated    when the event was last changed; a deletion counts from this moment
     */
    public record DungeonEvent(String eventId, String title, String labelName, Instant start, boolean allDay,
                               LocalDate allDayDate, Instant createdAt, Instant updated, boolean cancelled) {}

    /** Everything the game remembers between wakes. */
    public static final class State {
        public Character character;
        public final Map<String, Monster> monsters = new LinkedHashMap<>();
        public final Set<String> creditedKeys = new TreeSet<>();
        /** Completions per local day (for Murphy's Ghost and the farming cap). */
        public final Map<LocalDate, Integer> completionsPerDay = new TreeMap<>();
        /** Days Murphy's Ghost was slain (the last 8 days are enough). */
        public final Set<LocalDate> murphyKills = new TreeSet<>();
        public int murphyKillCount;
        public int murphyStreak;
        public LocalDate lastTickDate;
        public long nextMonsterId = 1;
        public int dailyGoal = 5;
        /** /room: the most the Inn may charge (a room name), or null for no cap. */
        public String roomCap;
        public final Map<String, Stat> keywordRules = new LinkedHashMap<>();
        public final Map<String, Stat> labelRules = new HashMap<>();
        public final Map<String, Stat> projectRules = new HashMap<>();
        /** Completion key -> the stat it trained and its XP, so a reply can move it. */
        public final Map<String, Stat> completionStats = new HashMap<>();
        public final Map<String, Integer> completionXp = new HashMap<>();
        public final Map<String, Instant> completionTimes = new HashMap<>();

        /** Todoist tasks as of the last wake, and when that was. */
        public final Map<String, TaskSnap> tasks = new LinkedHashMap<>();
        public Instant snapshotAt;
        /** Task id -> its most recent completion (last two weeks). */
        public final Map<String, Instant> lastCompletion = new HashMap<>();
        /** Sum of alignment points over the last 30 days. */
        public int alignmentScore;
        public final List<WishItem> wishlist = new ArrayList<>();
        /** The hero's items, held or not (changed ones are saved back). */
        public final List<Item> inventory = new ArrayList<>();
        public long nextItemId = 1;
        /** Softcore: XP the next hero inherits from a lost one. */
        public int inheritedXp;

        public final List<Effect> effects = new ArrayList<>();
        /** Task ids that are zombies right now (so each rises only once in the digest). */
        public final Set<String> zombies = new TreeSet<>();
        /** ZILWAN: zombie clocks count from no earlier than this. */
        public Instant zilwanAt;
        /** CAMP: when it began (null when not camping), and camp days used per month ("2026-12"). */
        public Instant campSince;
        public final Map<String, Integer> campDays = new TreeMap<>();
    }
}
