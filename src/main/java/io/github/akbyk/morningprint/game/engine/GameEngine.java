package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.Character;
import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.MonsterStatus;
import io.github.akbyk.morningprint.game.engine.Model.Size;
import io.github.akbyk.morningprint.game.engine.Model.State;
import io.github.akbyk.morningprint.game.engine.Model.Status;
import io.github.akbyk.morningprint.game.engine.Model.Item;
import io.github.akbyk.morningprint.game.engine.Model.ItemState;
import io.github.akbyk.morningprint.game.engine.Model.Rarity;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import io.github.akbyk.morningprint.game.engine.Model.WishItem;
import io.github.akbyk.morningprint.game.engine.Model.AlignmentEvent;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The rules. Pure Java: no database, no network, no clock (time is always passed in), and
 * randomness comes from {@link #rng}, seeded by what happened rather than by when the app woke
 * up. That's what makes one catch-up over three days equal three daily catch-ups.
 */
public class GameEngine {

    private static final Set<String> STOP_WORDS = Set.of(
            "with", "from", "that", "this", "into", "about", "your", "them", "then", "have", "will",
            "için", "gibi", "olan", "veya", "daha", "kadar", "sonra", "önce");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH);

    /** Event-id prefix of monsters woken by an Alarm trap (they have no calendar event). */
    static final String ALARM = "alarm:";
    private static final List<String> TRAPS = List.of("POISON_NEEDLE", "GAS_BOMB", "ALARM", "TELEPORTER", "STUNNER");

    private final GameConfig c;
    private final ZoneId zone;

    public GameEngine(GameConfig config) {
        this.c = config;
        this.zone = config.zoneId();
    }

    // =================================================================== catch-up

    /**
     * Replays everything since the last catch-up, in time order.
     *
     * @param completions completions from the activity log (already-credited ones are skipped)
     * @param calendar    the Dungeon calendar as it is now, deleted and cancelled events included;
     *                    null when there is no calendar (existing monsters still spawn and arrive)
     * @param now         the current time; nothing after it is processed
     */
    public Outcome catchUp(State s, List<Completion> completions, List<DungeonEvent> calendar, Instant now) {
        return catchUp(s, completions, calendar, null, now);
    }

    /**
     * @param tasksNow the active Todoist tasks right now, or null if unknown. Daily ticks judge the
     *                 backlog from the previous snapshot; this one is compared against it at the end
     *                 (reschedules, removed dates, deletions) and becomes the next snapshot.
     */
    public Outcome catchUp(State s, List<Completion> completions, List<DungeonEvent> calendar,
                           List<TaskSnap> tasksNow, Instant now) {
        Outcome out = new Outcome();
        refreshEffects(s, now);
        List<Step> steps = new ArrayList<>();
        if (calendar != null) syncMonsters(s, calendar, now, out, steps);

        for (Monster m : s.monsters.values()) {
            if (m.status == MonsterStatus.PENDING && !m.spawnAt.isAfter(now)) {
                steps.add(new Step(m.spawnAt, 0, () -> spawn(s, m, out)));
            }
            if ((m.alive() || m.status == MonsterStatus.PENDING) && !m.waiting && !m.arriveAt.isAfter(now)) {
                steps.add(new Step(m.arriveAt, 2, () -> arrive(s, m, out)));
            }
        }
        Set<String> seen = new HashSet<>();
        for (Completion cp : completions) {
            if (cp.completedAt().isAfter(now) || s.creditedKeys.contains(cp.key()) || !seen.add(cp.key())) continue;
            steps.add(new Step(cp.completedAt(), 1, () -> complete(s, cp, out)));
        }
        LocalDate today = now.atZone(zone).toLocalDate();
        if (s.lastTickDate == null) s.lastTickDate = today.minusDays(1);
        for (LocalDate d = s.lastTickDate.plusDays(1); d.isBefore(today); d = d.plusDays(1)) {
            LocalDate day = d;
            steps.add(new Step(day.plusDays(1).atStartOfDay(zone).toInstant(), 4, () -> dailyTick(s, day, out)));
        }

        // Ties: spawns, then completions, then arrivals, then flee rolls, then midnights.
        steps.sort(Comparator.comparing(Step::at).thenComparingInt(Step::order));
        for (Step step : steps) step.action().run();
        if (tasksNow != null) syncTasks(s, tasksNow, now, out);
        return out;
    }

    private record Step(Instant at, int order, Runnable action) {}

    // =================================================================== monsters from the calendar

    void syncMonsters(State s, List<DungeonEvent> calendar, Instant now, Outcome out, List<Step> steps) {
        Set<String> present = new HashSet<>();
        for (DungeonEvent e : calendar) {
            present.add(e.eventId());
            Monster m = s.monsters.get(e.eventId());
            Instant seenAt = e.updated() == null || e.updated().isAfter(now) ? now : e.updated();
            if (e.cancelled()) {
                if (m != null && (m.alive() || m.status == MonsterStatus.PENDING)) {
                    Monster gone = m;
                    steps.add(new Step(seenAt, 3, () -> flee(s, gone, seenAt, "deleted", out)));
                }
                continue;
            }
            Instant arrive = arrival(e);
            if (m == null) {
                if (arrive.isBefore(now.minus(Duration.ofDays(2)))) continue; // long past, never seen
                if (e.createdAt() != null && !e.createdAt().isBefore(arrive)) continue; // logged after the fact
                m = new Monster();
                m.id = s.nextMonsterId++;
                m.eventId = e.eventId();
                s.monsters.put(e.eventId(), m);
                applyShape(s, m, e);
                m.arriveAt = arrive;
                m.spawnAt = spawnTime(m, e, now);
                out.event("monster_seen", now, "monster", m.id, "event", e.eventId(), "title", e.title(),
                        "arrive", arrive.toString(), "spawn", m.spawnAt.toString());
                continue;
            }
            if (m.ended()) continue; // finished monsters keep their story
            if (!m.identified()) applyShape(s, m, e);
            if (!arrive.equals(m.arriveAt)) {
                // Moving an event after its arrival time has passed doesn't undo the arrival.
                boolean arrivalPassed = !m.arriveAt.isAfter(now);
                if (arrivalPassed && !seenAt.isBefore(m.arriveAt)) continue;
                boolean later = arrive.isAfter(m.arriveAt);
                m.arriveAt = arrive;
                if (m.status == MonsterStatus.PENDING) {
                    m.spawnAt = spawnTime(m, e, now);
                } else if (later) {
                    m.moveCount++;
                    if (m.moveCount == c.laterMovesBeforeFlee) {
                        Monster mm = m;
                        steps.add(new Step(seenAt, 3, () -> flee(s, mm, seenAt, "postponed", out)));
                    }
                }
                out.event("monster_moved", seenAt, "monster", m.id, "arrive", arrive.toString(), "moves", m.moveCount);
            }
        }
        // Events that vanished from the feed entirely count as deleted, seen now.
        for (Monster m : s.monsters.values()) {
            if (!present.contains(m.eventId) && !m.eventId.startsWith(ALARM) && (m.alive() || m.status == MonsterStatus.PENDING)
                    && m.arriveAt.isAfter(now)) {
                steps.add(new Step(now, 3, () -> flee(s, m, now, "deleted", out)));
            }
        }
    }

    private void applyShape(State s, Monster m, DungeonEvent e) {
        m.eventTitle = e.title();
        m.type = Bestiary.type(e.labelName(), e.title());
        Size size = Bestiary.sizeFromTitle(e.title());
        // Only one Werdna can live at a time; a second !! event is a Dragon.
        if (size == Size.WERDNA && s.monsters.values().stream()
                .anyMatch(o -> o != m && o.size == Size.WERDNA && !o.ended())) {
            size = Size.DRAGON;
        }
        if (size != m.size) {
            m.size = size;
            m.maxHp = c.bySize(c.sizeHp, size);
            m.hp = m.maxHp;
        }
    }

    private Instant arrival(DungeonEvent e) {
        if (e.allDay()) return e.allDayDate().atTime(23, 59).atZone(zone).toInstant();
        return e.start();
    }

    private Instant spawnTime(Monster m, DungeonEvent e, Instant now) {
        int days = c.bySize(c.sizeSpawnDays, m.size);
        Instant created = e.createdAt() == null || e.createdAt().isAfter(now) ? now : e.createdAt();
        if (days < 0) return created; // Werdna: at once
        Instant window = m.arriveAt.minus(Duration.ofDays(days));
        return window.isAfter(created) ? window : created;
    }

    private void spawn(State s, Monster m, Outcome out) {
        if (m.status != MonsterStatus.PENDING) return;
        m.status = MonsterStatus.UNSEEN;
        out.event("monster_spawned", m.spawnAt, "monster", m.id);
        if (s.character == null || !s.character.alive()) return; // no one to warn: it just lurks
        String when = DAY.format(m.arriveAt.atZone(zone));
        String omen = Lore.pick(Lore.SPAWN, m.eventId, Map.of());
        out.line("👁 " + omen + " AN UNSEEN BEING arrives " + when + ".");
        Map<String, Object> data = Cards.monster(m);
        data.put("story", omen);
        out.print("spawn", m.spawnAt, data);
    }

    /** A deleted or thrice-postponed event: the monster may be shaken off, or it strikes as you run. */
    void flee(State s, Monster m, Instant at, String why, Outcome out) {
        if (m.status == MonsterStatus.PENDING) { // it never showed itself: it simply isn't coming
            m.status = MonsterStatus.GONE;
            m.endedAt = at;
            out.event("monster_gone", at, "monster", m.id, "why", why);
            return;
        }
        if (!m.alive()) return;
        Character ch = s.character;
        if (ch == null || !ch.alive()) {
            m.status = MonsterStatus.FLED;
            m.endedAt = at;
            m.pinned = false;
            out.event("monster_left", at, "monster", m.id, "why", why);
            return;
        }
        double chance = Math.clamp(c.fleeBase + c.fleePerAgility * (ch.stat(Stat.AGILITY) - 10), c.fleeMin, c.fleeMax);
        boolean escaped = rng(ch, "flee|" + m.eventId + "|" + why + "|" + m.moveCount).nextDouble() < chance;
        String name = Bestiary.shownName(m);
        if (escaped) {
            m.status = MonsterStatus.FLED;
            m.endedAt = at;
            m.pinned = false;
            out.line("💨 " + Lore.pick(Lore.FLED, m.eventId, Map.of("name", name)) + " (" + name + " is gone.)");
            out.event("fled", at, "monster", m.id, "why", why, "chance", chance);
        } else {
            out.line("🏃 " + Lore.pick(Lore.FLEE_FAILED, m.eventId, Map.of("name", name)));
            out.event("flee_failed", at, "monster", m.id, "why", why, "chance", chance);
            strike(s, m, at, true, out);
        }
    }

    private void arrive(State s, Monster m, Outcome out) {
        if (m.status == MonsterStatus.PENDING) spawn(s, m, out); // shouldn't happen, but never skip a strike
        if (!m.alive() || m.waiting) return;
        if (s.campSince != null && !s.campSince.isAfter(m.arriveAt) && s.character != null && s.character.alive()) {
            m.waiting = true;
            if (!m.identified()) m.identifiedAt = m.arriveAt;
            out.line("⛺ " + Lore.pick(Lore.CAMP_WAIT, m.eventId, Map.of("name", Bestiary.name(m))) + " (HP " + m.hp + ")");
            out.event("waiting", m.arriveAt, "monster", m.id);
            return;
        }
        strike(s, m, m.arriveAt, false, out);
    }

    /** The monster hits for its remaining HP and leaves. Not capped: this can kill. */
    private void strike(State s, Monster m, Instant at, boolean whileFleeing, Outcome out) {
        Character ch = s.character;
        if (!m.identified()) m.identifiedAt = at; // you see it clearly when it hits you
        m.status = MonsterStatus.STRUCK;
        m.endedAt = at;
        m.pinned = false;
        String name = Bestiary.name(m);
        if (ch == null || !ch.alive()) {
            out.line("🚪 " + Lore.pick(Lore.STRIKE_UNOPPOSED, m.eventId, Map.of("name", name)));
            out.event("arrived_unopposed", at, "monster", m.id);
            return;
        }
        int dmg = m.hp;
        if (m.morlis) dmg = (int) Math.ceil(dmg / 2.0);
        if (effect(s, "MAMORLIS", at) != null) dmg = (int) Math.ceil(dmg * (1 - c.mamorlisReduction));
        ch.hp -= dmg;
        String story = Lore.pick(Lore.STRIKE, m.eventId, Map.of("name", name));
        out.line("⚔ " + name + " strikes! −" + dmg + " HP (" + Math.max(ch.hp, 0) + "/" + ch.maxHp(c) + "). " + story);
        Map<String, Object> data = Cards.merge(Cards.monster(m), Cards.hero(ch, c));
        data.put("damage", dmg);
        data.put("fleeing", whileFleeing);
        data.put("story", story);
        out.print("strike", at, data);
        out.event("struck", at, "monster", m.id, "damage", dmg);
        checkDeath(s, ch, at, "slain by " + name, out);
    }

    // =================================================================== completions

    void complete(State s, Completion cp, Outcome out) {
        s.creditedKeys.add(cp.key());
        s.lastCompletion.merge(cp.taskId(), cp.completedAt(), (a, b) -> a.isAfter(b) ? a : b);
        LocalDate day = cp.completedAt().atZone(zone).toLocalDate();
        int doneToday = s.completionsPerDay.merge(day, 1, Integer::sum);
        String kind = cp.recurring() ? "daily" : cp.chainParent() ? "chain" : "quest";

        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST || (ch.createdAt != null && cp.completedAt().isBefore(ch.createdAt))) {
            out.credits.add(new Outcome.Credit(cp.taskId(), cp.occurrenceKey(), cp.completedAt(), cp.content(),
                    kind, null, 0, 0, 0, null));
            return;
        }

        boolean daily = cp.recurring();
        boolean crit = cp.dueDate() != null && day.isBefore(cp.dueDate());
        int pi = GameConfig.priorityIndex(cp.priority());
        int xp = daily ? c.dailyXp : c.questXp.get(pi);
        int gold = daily ? c.dailyGold : c.questGold.get(pi);
        if (cp.chainParent()) {
            xp += c.chainBonusXp;
            gold += c.chainBonusGold;
        }
        if (crit) xp = (int) Math.round(xp * c.critXpMultiplier);
        gold = (int) Math.round(gold * (1 + c.strengthGoldPerPoint * Math.max(0, ch.stat(Stat.STRENGTH) - 10)));
        boolean capped = doneToday > c.softCapPerDay;
        if (capped) {
            xp = Math.max(1, (int) (xp * c.softCapFactor));
            gold = (int) (gold * c.softCapFactor);
        }
        Stat stat = classify(s, cp);

        // Alignment: finishing dated quests on time is Good; finishing them very late is not.
        if (!daily && cp.dueDate() != null) {
            if (!day.isAfter(cp.dueDate())) align(s, cp.taskId(), "on_time", c.onTimePoints, cp.completedAt(), out);
            else if (day.isAfter(cp.dueDate().plusDays(c.lateAfterDays))) align(s, cp.taskId(), "late", c.latePoints, cp.completedAt(), out);
        }

        if (!ch.alive()) {
            ch.gold += gold; // the spirit labors
            ch.goldSinceRest += gold;
            out.credits.add(new Outcome.Credit(cp.taskId(), cp.occurrenceKey(), cp.completedAt(), cp.content(),
                    kind, stat, 0, gold, 0, null));
            out.line("👻 " + cp.content() + " → +" + gold + "g (your spirit labors on)", cp.key());
            return;
        }

        ch.xp += xp;
        ch.gold += gold;
        ch.xpSinceRest += xp;
        ch.goldSinceRest += gold;
        ch.totalCompletions++;
        ch.statXpSinceRest.merge(stat, xp, Integer::sum);
        s.completionStats.put(cp.key(), stat);
        s.completionXp.put(cp.key(), xp);
        s.completionTimes.put(cp.key(), cp.completedAt());
        if (!daily) {
            ch.questsSinceRest++;
            if (cp.dueDate() != null) {
                ch.datedQuestsSinceRest++;
                if (!day.isAfter(cp.dueDate())) ch.datedQuestsOnTimeSinceRest++;
            }
        }

        StringBuilder line = new StringBuilder("✓ ").append(cp.content()).append(" → +").append(xp).append(" XP ")
                .append(stat.label);
        if (crit) line.append(" (early!)");
        if (capped) line.append(" (tired: half pay)");

        if (!daily && s.zombies.remove(cp.taskId())) {
            ch.xp += c.zombieBonusXp;
            ch.xpSinceRest += c.zombieBonusXp;
            line.append(" +").append(c.zombieBonusXp).append(" XP. ").append(Lore.pick(Lore.ZOMBIE_CRUMBLE, cp.key(), Map.of()));
        }
        int damage = 0;
        Monster target = target(s, cp);
        if (target != null) {
            damage = damage(cp, stat, target, crit);
            Model.Effect halito = effect(s, "HALITO", cp.completedAt());
            if (halito != null) {
                damage *= 2;
                halito.count--;
                line.append(" (HALITO ×2)");
            }
            line.append(", ");
            hit(s, target, damage, cp, line, out);
        }
        out.line(line.toString(), cp.key());
        // Werdna splash: every I.Q. task chips at the graduation defense, whatever else it hits.
        if (stat == Stat.IQ && c.werdnaSplash > 0) {
            for (Monster w : s.monsters.values()) {
                if (w.size == Size.WERDNA && w.alive() && w != target && !w.arriveAt.isBefore(cp.completedAt())) {
                    StringBuilder splash = new StringBuilder("   ↳ splash: ");
                    hit(s, w, c.werdnaSplash, cp, splash, out);
                    out.line(splash.toString());
                }
            }
        }
        out.credits.add(new Outcome.Credit(cp.taskId(), cp.occurrenceKey(), cp.completedAt(), cp.content(), kind,
                stat, xp, gold, damage, target == null ? null : target.id));
        if (!daily && ch.alive()) questDrop(s, cp, out);
        out.event("completion", cp.completedAt(), "key", cp.key(), "xp", xp, "gold", gold, "stat", stat.name(),
                "damage", damage, "target", target == null ? null : target.id);

        if (daily && cp.content().toLowerCase(Locale.ROOT).contains(c.innTaskTitle.toLowerCase(Locale.ROOT))) {
            restAtInn(s, cp.completedAt(), out);
        }
    }

    /** Which stat a task trains: keyword rule, then label rule, then project default, then STRENGTH. */
    public Stat classify(State s, Completion cp) {
        String title = cp.content().toLowerCase(Locale.forLanguageTag("tr"));
        for (Map.Entry<String, Stat> rule : s.keywordRules.entrySet()) {
            if (matchesKeyword(title, rule.getKey().toLowerCase(Locale.forLanguageTag("tr")))) return rule.getValue();
        }
        if (cp.labels() != null) {
            for (String label : cp.labels()) {
                Stat st = s.labelRules.get(label.toLowerCase(Locale.forLanguageTag("tr")));
                if (st != null) return st;
            }
        }
        if (cp.projectName() != null) {
            Stat st = s.projectRules.get(cp.projectName().toLowerCase(Locale.forLanguageTag("tr")));
            if (st != null) return st;
        }
        return Stat.STRENGTH;
    }

    /**
     * Keywords match at the start of a word. Long ones (4+ letters) also match longer words
     * ("study" in "studying", "temizlik" in "temizliği"); short ones must be the whole word, so
     * "ara" (call) doesn't fire on "araştırma" and "run" doesn't fire on "runtime".
     */
    static boolean matchesKeyword(String text, String word) {
        if (word.isBlank()) return false;
        int i = text.indexOf(word);
        while (i >= 0) {
            boolean startOk = i == 0 || !java.lang.Character.isLetterOrDigit(text.charAt(i - 1));
            int end = i + word.length();
            boolean endOk = end >= text.length() || !java.lang.Character.isLetterOrDigit(text.charAt(end));
            if (startOk && (endOk || word.length() >= 4)) return true;
            i = text.indexOf(word, i + 1);
        }
        return false;
    }

    Monster target(State s, Completion cp) {
        Instant t = cp.completedAt();
        List<Monster> living = s.monsters.values().stream()
                .filter(m -> m.hittableAt(t))
                .sorted(Comparator.comparing((Monster m) -> m.arriveAt))
                .toList();
        if (living.isEmpty()) return null;
        for (Monster m : living) if (m.pinned) return m;
        Set<String> words = significantWords(cp.content());
        for (Monster m : living) {
            for (String w : significantWords(Bestiary.cleanTitle(m.eventTitle))) {
                if (words.contains(w)) return m;
            }
        }
        return living.stream().filter(m -> m.size != Size.WERDNA).findFirst().orElse(null);
    }

    static Set<String> significantWords(String text) {
        Set<String> out = new HashSet<>();
        for (String w : text.toLowerCase(Locale.forLanguageTag("tr")).split("[^\\p{L}\\p{N}]+")) {
            if (w.length() >= 4 && !STOP_WORDS.contains(w)) out.add(w);
        }
        return out;
    }

    int damage(Completion cp, Stat stat, Monster m, boolean crit) {
        double d = cp.recurring() ? c.damageBase.get(0) : c.damageBase.get(GameConfig.priorityIndex(cp.priority()) + 1);
        if (cp.chainParent()) d += c.chainBonusDamage;
        if (Bestiary.weaknesses(m.type).contains(stat)) d *= c.weaknessMultiplier;
        else if (Bestiary.resistances(m.type).contains(stat)) d *= c.resistMultiplier;
        if (crit) d *= c.critDamageMultiplier;
        return Math.max(1, (int) Math.ceil(d - 1e-9));
    }

    private void hit(State s, Monster m, int dmg, Completion cp, StringBuilder line, Outcome out) {
        Instant at = cp.completedAt();
        boolean firstHit = !m.identified();
        if (firstHit) {
            m.identifiedAt = at;
            m.status = MonsterStatus.ACTIVE;
        }
        m.hp = Math.max(0, m.hp - dmg);
        String name = Bestiary.name(m);
        line.append(dmg).append(" dmg to ").append(name);
        if (firstHit) line.append(" (revealed!)");
        if (m.hp > 0) {
            line.append(" (").append(m.hp).append("/").append(m.maxHp).append(")");
            if (firstHit) {
                String story = Lore.pick(Lore.IDENTIFY, m.eventId, Map.of("name", name));
                Map<String, Object> data = Cards.monster(m);
                data.put("story", story);
                data.put("blow", cp.content());
                out.print("identified", at, data);
                out.event("identified", at, "monster", m.id);
            }
            return;
        }
        m.status = MonsterStatus.SLAIN;
        m.endedAt = at;
        m.slainBy = cp.content();
        m.pinned = false;
        Character ch = s.character;
        int xp = m.maxHp * c.killXpPerHp;
        int gold = c.bySize(c.sizeGold, m.size);
        if (c.alignmentOf(s.alignmentScore) == Model.Alignment.EVIL) gold = (int) Math.round(gold * (1 + c.evilKillGoldBonus));
        ch.xp += xp;
        ch.gold += gold;
        ch.xpSinceRest += xp;
        ch.goldSinceRest += gold;
        ch.killsSinceRest++;
        ch.totalKills++;
        LocalDate arriveDay = m.arriveAt.atZone(zone).toLocalDate();
        long daysEarly = Math.max(0, arriveDay.toEpochDay() - at.atZone(zone).toLocalDate().toEpochDay());
        String story = daysEarly == 0
                ? Lore.pick(Lore.TROPHY_LAST_DAY, m.eventId, Map.of())
                : Lore.pick(Lore.TROPHY, m.eventId, Map.of("name", name, "days", daysEarly, "task", cp.content()));
        line.append(". ☠ Slain! +").append(xp).append(" XP, +").append(gold).append("g");
        Map<String, Object> data = Cards.merge(Cards.monster(m), Cards.hero(ch, c));
        data.put("name", name); // a one-blow kill skips the identified card, so name it here
        data.put("xpGained", xp);
        data.put("goldGained", gold);
        data.put("daysEarly", daysEarly);
        data.put("blow", cp.content());
        data.put("story", story);
        out.print("trophy", at, data);
        out.event("slain", at, "monster", m.id, "daysEarly", daysEarly, "by", cp.content());
        if (m.size == Size.WERDNA) {
            if (!ch.titles.contains("Werdna-slayer")) ch.titles.add("Werdna-slayer");
            Map<String, Object> amulet = Cards.hero(ch, c);
            amulet.put("story", Lore.pick(Lore.AMULET, m.eventId, Map.of()));
            amulet.put("defense", Bestiary.cleanTitle(m.eventTitle));
            out.print("amulet", at, amulet);
        }
        openChest(s, m, at, out);
    }

    private void checkDeath(State s, Character ch, Instant at, String cause, Outcome out) {
        if (ch.hp > 0 || !ch.alive()) return;
        ch.hp = 0;
        ch.status = Status.DEAD;
        ch.diedAt = at;
        ch.statusSince = at;
        ch.causeOfDeath = cause;
        String story = Lore.pick(Lore.DEATH, ch.name + at, Map.of("hero", ch.name));
        out.line("💀 " + story + " (" + cause + ")");
        Map<String, Object> data = Cards.hero(ch, c);
        data.put("cause", cause);
        data.put("story", story);
        data.put("days", ch.createdAt == null ? 0 : Duration.between(ch.createdAt, at).toDays());
        out.print("death", at, data);
        out.event("death", at, "cause", cause);
        if (s != null && s.campSince != null) endCamp(s, at, "The camp falls silent.", out);
    }

    // =================================================================== the daily tick

    void dailyTick(State s, LocalDate day, Outcome out) {
        s.lastTickDate = day;
        Instant at = day.plusDays(1).atStartOfDay(zone).toInstant();
        backlog(s, day, at, out);
        campNight(s, day, at, out);
        int done = s.completionsPerDay.getOrDefault(day, 0);
        Character ch = s.character;
        boolean playing = ch != null && ch.alive() && (ch.createdAt == null || ch.createdAt.isBefore(at));
        boolean slain = playing && done >= s.dailyGoal;
        out.murphyDays.add(new Outcome.MurphyDay(day, done, slain));
        if (slain) {
            s.murphyKillCount++;
            s.murphyStreak++;
            s.murphyKills.add(day);
            ch.xp += c.murphyXp;
            ch.gold += c.murphyGold;
            ch.xpSinceRest += c.murphyXp;
            ch.goldSinceRest += c.murphyGold;
            out.line("👻 " + Lore.fill(Lore.MURPHY.get(0), Map.of("n", s.murphyKillCount))
                    + " (" + done + "/" + s.dailyGoal + " on " + DAY.format(day) + ")");
            out.event("murphy", at, "day", day.toString(), "kill", s.murphyKillCount, "done", done);
            if (s.murphyKillCount % c.murphyCardEvery == 0) {
                Map<String, Object> data = Cards.hero(ch, c);
                data.put("kills", s.murphyKillCount);
                data.put("story", Lore.pick(Lore.MURPHY_CARD, "m" + s.murphyKillCount, Map.of("n", s.murphyKillCount)));
                out.print("murphy", at, data);
            }
            if (s.murphyStreak % c.luckStreakDays == 0) {
                ch.pendingLuck++;
                out.line("🍀 " + c.luckStreakDays + " days in a row! +1 LUCK at your next rest.");
            }
        } else if (playing) {
            s.murphyStreak = 0;
        }
        s.completionsPerDay.keySet().removeIf(d -> d.isBefore(day.minusDays(8)));
        s.murphyKills.removeIf(d -> d.isBefore(day.minusDays(8)));
        decay(s, at, out);
        s.lastCompletion.values().removeIf(t -> t.isBefore(at.minus(Duration.ofDays(15))));
    }

    // =================================================================== the Inn

    void restAtInn(State s, Instant at, Outcome out) {
        Character ch = s.character;
        if (ch.lastRestAt != null && Duration.between(ch.lastRestAt, at).toDays() < c.innMinDaysBetweenRests) {
            out.line("🛏 The innkeeper shakes his head: you rested less than " + c.innMinDaysBetweenRests + " days ago.");
            return;
        }
        ch.lastRestAt = at;
        int oldLevel = ch.level;
        Map<Stat, Integer> before = new EnumMap<>(Stat.class);
        for (Stat st : Stat.values()) before.put(st, ch.stat(st));

        // Level up first (at most one per rest), so the room heals you toward the new max.
        if (ch.xp >= c.totalXpFor(ch.level + 1)) ch.level++;
        int maxNow = ch.maxHp(c); // a level-up raises the cap, not your current HP

        // Pay and heal: the cheapest room that heals to full, else the best one you can afford.
        int cap = Integer.MAX_VALUE;
        if (s.roomCap != null && c.rooms.containsKey(s.roomCap)) cap = c.rooms.get(s.roomCap).get(0);
        int missing = maxNow - ch.hp;
        String room = "Stables";
        int cost = 0, healPct = 0;
        String fullRoom = null;
        // Cheapest first, whatever order application.yml lists them in.
        List<Map.Entry<String, List<Integer>>> rooms = c.rooms.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, List<Integer>> r) -> r.getValue().get(0))).toList();
        for (Map.Entry<String, List<Integer>> r : rooms) {
            int rc = r.getValue().get(0), rh = r.getValue().get(1);
            if (rc > ch.gold || rc > cap) continue;
            if (fullRoom == null && Math.ceil(maxNow * rh / 100.0) >= missing) {
                fullRoom = r.getKey();
                room = r.getKey();
                cost = rc;
                healPct = rh;
            }
            if (fullRoom == null && rh > healPct) {
                room = r.getKey();
                cost = rc;
                healPct = rh;
            }
        }
        if (missing <= 0) { // already full: the Stables are enough
            room = "Stables";
            cost = 0;
            healPct = 0;
        }
        ch.gold -= cost;
        ch.hp = Math.min(maxNow, ch.hp + (int) Math.ceil(maxNow * healPct / 100.0));

        // Stat growth and decay.
        Random rng = rng(ch, "rest|" + at);
        for (Stat st : Stat.values()) {
            if (!st.trainable()) continue;
            int value = ch.stat(st);
            int earned = ch.statXpSinceRest.getOrDefault(st, 0);
            if (earned >= c.statGrowthFactor * value && value < 18) {
                ch.stats.put(st, value + 1);
            } else if (earned == 0 && value > 3 && rng.nextDouble() < c.neglectDecayChance) {
                ch.stats.put(st, value - 1);
            }
        }
        LocalDate restDay = at.atZone(zone).toLocalDate();
        long murphyWeek = s.murphyKills.stream().filter(d -> d.isAfter(restDay.minusDays(8)) && d.isBefore(restDay)).count();
        if (ch.datedQuestsSinceRest > 0
                && ch.datedQuestsOnTimeSinceRest >= c.agilityOnTimeShare * ch.datedQuestsSinceRest
                && murphyWeek >= c.agilityMurphyDays && ch.stat(Stat.AGILITY) < 18) {
            ch.stats.put(Stat.AGILITY, ch.stat(Stat.AGILITY) + 1);
        }
        if (ch.pendingLuck > 0) {
            ch.stats.put(Stat.LUCK, Math.min(18, ch.stat(Stat.LUCK) + ch.pendingLuck));
            ch.pendingLuck = 0;
        }
        List<String> changes = new ArrayList<>();
        for (Stat st : Stat.values()) {
            int d = ch.stat(st) - before.get(st);
            if (d != 0) {
                boolean neglect = d < 0 && ch.statXpSinceRest.getOrDefault(st, 0) == 0;
                changes.add(st.label + " " + (d > 0 ? "+" : "") + d + (neglect ? " (neglect)" : ""));
            }
        }
        // VITALITY changes move max HP.
        ch.hp = Math.min(ch.hp, ch.maxHp(c));

        String story = missing <= 0
                ? Lore.pick(Lore.REST_FULL, ch.name + at, Map.of())
                : healPct == 0
                ? Lore.pick(Lore.REST_STABLES, ch.name + at, Map.of())
                : Lore.pick(Lore.REST, ch.name + at, Map.of("room", room, "cost", cost));
        if (ch.level > oldLevel) story += " " + Lore.pick(Lore.LEVEL_UP, ch.name + at, Map.of("n", ch.level));

        Model.Alignment align = c.alignmentOf(s.alignmentScore);
        out.line("🛏 " + story + " HP " + ch.hp + "/" + ch.maxHp(c)
                + (changes.isEmpty() ? "" : ". " + String.join(", ", changes))
                + ". Alignment: " + align.name().charAt(0) + align.name().substring(1).toLowerCase(Locale.ROOT)
                + " (" + (s.alignmentScore > 0 ? "+" : "") + s.alignmentScore + ").");
        Map<String, Object> data = Cards.sheet(s, c, at);
        data.put("week", true);
        data.put("room", room);
        data.put("cost", cost);
        data.put("oldLevel", oldLevel);
        data.put("changes", changes);
        data.put("weekKills", ch.killsSinceRest);
        data.put("weekGold", ch.goldSinceRest);
        data.put("weekXp", ch.xpSinceRest);
        data.put("weekQuests", ch.questsSinceRest);
        data.put("weekMurphy", murphyWeek);
        data.put("story", story);
        out.print("rest", at, data);
        out.event("rest", at, "room", room, "cost", cost, "level", ch.level, "changes", changes);

        ch.stunned = false;
        studySpells(s, at, out);
        ch.statXpSinceRest.clear();
        ch.killsSinceRest = 0;
        ch.goldSinceRest = 0;
        ch.xpSinceRest = 0;
        ch.questsSinceRest = 0;
        ch.datedQuestsSinceRest = 0;
        ch.datedQuestsOnTimeSinceRest = 0;
    }

    // =================================================================== character creation

    /** Bonus points for /roll: 5 + 1d5, with a 10% chance of +10 more. */
    public static int rollBonus(Random rng) {
        int bonus = 5 + 1 + rng.nextInt(5);
        if (rng.nextDouble() < 0.10) bonus += 10;
        return bonus;
    }

    /** Checks an allocation; returns null if it's valid, else what's wrong. */
    public String checkAllocation(Map<Stat, Integer> allocation, int bonus) {
        int spent = allocation.values().stream().mapToInt(Integer::intValue).sum();
        if (spent != bonus) return "Spend all " + bonus + " points (" + (bonus - spent) + " left).";
        for (Stat st : Stat.values()) {
            if (c.startStat + allocation.getOrDefault(st, 0) > 18) return st.label + " can't go above 18.";
        }
        if (c.startStat + allocation.getOrDefault(Stat.IQ, 0) < c.mageMinIq) {
            return "A Mage needs I.Q. " + c.mageMinIq + " or more.";
        }
        return null;
    }

    public Character createCharacter(State s, String name, Map<Stat, Integer> allocation, int bonus,
                                     Model.Mode mode, Instant now, long id, Outcome out) {
        String problem = checkAllocation(allocation, bonus);
        if (problem != null) throw new IllegalArgumentException(problem);
        Character ch = new Character();
        ch.id = id;
        ch.name = name;
        ch.mode = mode;
        ch.createdAt = now;
        for (Stat st : Stat.values()) ch.stats.put(st, c.startStat + allocation.getOrDefault(st, 0));
        ch.gold = c.startGold;
        ch.hp = ch.maxHp(c);
        ch.spellsKnown = 1;
        ch.spellPoints[0] = c.spellBasePoints;
        ch.xp = s.inheritedXp; // Softcore: a share of the lost hero's XP
        s.inheritedXp = 0;
        s.character = ch;
        String story = Lore.pick(Lore.NEW_HERO, name + now, Map.of("hero", name, "n", c.startGold));
        Map<String, Object> data = Cards.hero(ch, c);
        data.put("story", story);
        out.print("character", now, data);
        out.line("🧙 " + story + (ch.xp > 0 ? " The fallen hero's memory gives you " + ch.xp + " XP." : ""));
        out.event("character_created", now, "name", name, "mode", mode.name(), "bonus", bonus);
        return ch;
    }

    // =================================================================== effects, zombies, camp

    /** Drops spent or expired effects and recomputes LUCK from blessings. Call before anything else. */
    public void refreshEffects(State s, Instant now) {
        // Keep expired effects a few days: the nightly ticks of a catch-up still look back at them.
        s.effects.removeIf(e -> e.count <= 0 || (e.until != null && e.until.isBefore(now.minus(Duration.ofDays(3)))));
        if (s.character != null) {
            long blessings = s.effects.stream().filter(e -> e.kind.equals("BLESSING") && e.activeAt(now)).count();
            s.character.blessingLuck = (int) Math.min(c.maxBlessings, blessings) * c.blessingLuck;
        }
    }

    private Model.Effect effect(State s, String kind, Instant at) {
        for (Model.Effect e : s.effects) if (e.kind.equals(kind) && e.activeAt(at)) return e;
        return null;
    }

    private boolean ignored(TaskSnap t) {
        if (t.projectName() == null) return false;
        for (String p : c.ignoredProjects) if (p.equalsIgnoreCase(t.projectName().strip())) return true;
        return false;
    }

    /**
     * A zombie: a non-recurring task that is undated or overdue (as of {@code day}) and untouched for
     * zombieDays since the later of its creation, its last due-date change and the last ZILWAN.
     */
    boolean isZombie(State s, TaskSnap t, LocalDate day, Instant at) {
        if (t.recurring() || ignored(t)) return false;
        if (t.dueDate() != null && t.dueDate().isAfter(day)) return false;
        Instant clock = later(later(t.addedAt(), t.lastDueChangeAt()), s.zilwanAt);
        return clock != null && Duration.between(clock, at).toDays() >= c.zombieDays;
    }

    /** /camp: the only pause. Short, and paid nightly. */
    public String camp(State s, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || !ch.alive()) return "The dead can't make camp.";
        if (s.campSince != null) return "You're already camping. /leave to break camp.";
        String month = java.time.YearMonth.from(now.atZone(zone)).toString();
        int used = s.campDays.getOrDefault(month, 0);
        if (used >= c.campMaxDaysPerMonth) {
            return "You've camped " + used + " days this month already; the dungeon won't wait any longer.";
        }
        s.campSince = now;
        String story = Lore.pick(Lore.CAMP, ch.name + now, Map.of());
        out.event("camp", now);
        return "⛺ " + story + " Overdue tasks, missed dailies and zombies can't hurt you here. Monsters that arrive wait at "
                + "the camp's edge. It costs " + c.campCostPerLevel * ch.level + " gold a night ("
                + (c.campMaxDaysPerMonth - used) + " camp days left this month). /leave when you're back.";
    }

    /** /leave */
    public String leave(State s, Instant now, Outcome out) {
        if (s.campSince == null) return "You're not camping.";
        int before = out.digest.size();
        endCamp(s, now, "You break camp and step back into the maze.", out);
        StringBuilder sb = new StringBuilder();
        for (int i = before; i < out.digest.size(); i++) sb.append(out.digest.get(i).text()).append('\n');
        return sb.toString().strip();
    }

    private void endCamp(State s, Instant at, String why, Outcome out) {
        s.campSince = null;
        out.line("⛺ " + why);
        out.event("camp_end", at, "why", why);
        List<Monster> waiting = s.monsters.values().stream().filter(m -> m.waiting && m.alive())
                .sorted(Comparator.comparing((Monster m) -> m.arriveAt)).toList();
        for (Monster m : waiting) {
            m.waiting = false;
            strike(s, m, at, false, out);
        }
    }

    /** Charged each night while camping. */
    private void campNight(State s, LocalDate day, Instant at, Outcome out) {
        Character ch = s.character;
        if (s.campSince == null || !s.campSince.isBefore(at) || ch == null) return;
        int cost = c.campCostPerLevel * ch.level;
        if (ch.gold < cost) {
            endCamp(s, at, "Out of gold: the camp breaks.", out);
            return;
        }
        ch.gold -= cost;
        String month = java.time.YearMonth.from(day).toString();
        int used = s.campDays.merge(month, 1, Integer::sum);
        out.line("⛺ A night in camp: −" + cost + " gold (" + used + "/" + c.campMaxDaysPerMonth + " camp days this month).");
        if (used >= c.campMaxDaysPerMonth) endCamp(s, at, "That was your last camp day this month. The camp breaks.", out);
    }

    // =================================================================== blessings

    /** A friend's /bless. Returns the line for the owner, or why it didn't work (for the friend). */
    public String bless(State s, String from, Instant now, Outcome out) {
        refreshEffects(s, now);
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return null;
        long active = s.effects.stream().filter(e -> e.kind.equals("BLESSING") && e.activeAt(now)).count();
        if (active >= c.maxBlessings) return "";
        s.effects.add(new Model.Effect("BLESSING", from, 1, now.plus(Duration.ofHours(c.blessingHours))));
        refreshEffects(s, now);
        String line = Lore.pick(Lore.BLESSING, from + now, Map.of("from", from, "n", c.blessingLuck));
        out.event("blessing", now, "from", from);
        return "🙏 " + line;
    }

    // =================================================================== spells

    /** A spell: its level and what it does. */
    public record Spell(String name, int level, String what) {}

    public static final List<Spell> SPELLS = List.of(
            new Spell("HALITO", 1, "your next task deals ×2 damage"),
            new Spell("KATINO", 1, "one named overdue task deals no damage tonight"),
            new Spell("DUMAPIC", 1, "prints the dungeon map"),
            new Spell("SOPIC", 2, "one named daily may be skipped today"),
            new Spell("DILTO", 2, "zombies deal no damage for 2 nights"),
            new Spell("MAHALITO", 3, "8 damage to the target"),
            new Spell("MOLITO", 3, "4 damage to every monster (not Werdna)"),
            new Spell("MORLIS", 4, "halves the target's arrival damage"),
            new Spell("LAHALITO", 4, "15 damage to the target"),
            new Spell("MAMORLIS", 5, "monsters arriving in the next 7 days deal 25% less"),
            new Spell("MAKANITO", 5, "kills every monster with 10 HP or less (not Werdna)"),
            new Spell("MADALTO", 5, "25 damage to the target"),
            new Spell("ZILWAN", 6, "resets every zombie's clock"),
            new Spell("MASOPIC", 6, "every daily may be skipped today"),
            new Spell("HAMAN", 6, "lose a level for a random boon"),
            new Spell("MALOR", 7, "your next reschedule within 24h costs no alignment"),
            new Spell("TILTOWAIT", 7, "50 damage to the target"));

    public static Spell spell(String name) {
        for (Spell sp : SPELLS) if (sp.name().equalsIgnoreCase(name.strip())) return sp;
        return null;
    }

    /** Spell level n unlocks at character level 2n − 1 with I.Q. 10 + n. */
    public boolean unlocked(Character ch, int n) {
        return ch.level >= 2 * n - 1 && ch.stat(Stat.IQ) >= 10 + n;
    }

    /** 2 points when learned, +1 for every 2 character levels after, at most 9. */
    public int maxPoints(Character ch, int n) {
        if (n > ch.spellsKnown) return 0;
        return Math.min(c.spellMaxPoints, c.spellBasePoints + Math.max(0, (ch.level - (2 * n - 1)) / 2));
    }

    /** Learns newly unlocked levels (one scroll each) and refills all points. Called at the Inn. */
    private void studySpells(State s, Instant at, Outcome out) {
        Character ch = s.character;
        for (int n = ch.spellsKnown + 1; n <= 7 && unlocked(ch, n); n++) {
            ch.spellsKnown = n;
            int level = n;
            String story = Lore.pick(Lore.SCROLL, ch.name + n, Map.of("n", n));
            List<String> names = SPELLS.stream().filter(sp -> sp.level() == level).map(sp -> sp.name() + ": " + sp.what()).toList();
            Map<String, Object> data = Cards.hero(ch, c);
            data.put("spellLevel", n);
            data.put("spells", names);
            data.put("story", story);
            out.print("scroll", at, data);
            out.line("📜 " + story + " " + String.join("; ", names) + ".");
        }
        for (int n = 1; n <= 7; n++) ch.spellPoints[n - 1] = maxPoints(ch, n);
    }

    /** /spells */
    public String spellbook(State s, Instant now) {
        Character ch = s.character;
        if (ch == null) return "No hero yet.";
        StringBuilder sb = new StringBuilder("📖 SPELLBOOK").append(ch.stunned ? " (stunned: empty until you rest)" : "").append('\n');
        for (int n = 1; n <= 7; n++) {
            int level = n;
            boolean known = n <= ch.spellsKnown;
            sb.append("\nLevel ").append(n).append(known ? " · " + ch.spellPoints[n - 1] + "/" + maxPoints(ch, n) + " points"
                    : " · locked (character level " + (2 * n - 1) + ", I.Q. " + (10 + n) + ")").append('\n');
            if (known) {
                for (Spell sp : SPELLS) if (sp.level() == level) sb.append("  ").append(sp.name()).append(": ").append(sp.what()).append('\n');
            }
        }
        List<String> active = new ArrayList<>();
        for (Model.Effect e : s.effects) {
            if (!e.activeAt(now)) continue;
            active.add(e.kind.equals("BLESSING") ? "blessed by " + e.target : e.kind + (e.count > 1 ? " ×" + e.count : ""));
        }
        if (!active.isEmpty()) sb.append("\nActive: ").append(String.join(", ", active));
        return sb.append("\n\n/cast <SPELL> [target]").toString().strip();
    }

    /** /cast NAME [target]. Returns what happened. */
    public String cast(State s, String name, String arg, Instant now, Outcome out) {
        refreshEffects(s, now);
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        if (!ch.alive()) return "The dead cast no spells.";
        Spell sp = spell(name);
        if (sp == null) return "No such spell. /spells shows yours.";
        int n = sp.level();
        if (n > ch.spellsKnown) return sp.name() + " is level " + n + " magic. You learn it at character level "
                + (2 * n - 1) + " with I.Q. " + (10 + n) + " (at the Inn).";
        if (ch.spellPoints[n - 1] <= 0) {
            return ch.stunned ? "Your spellbook is dark since the Stunner trap. It returns when you rest."
                    : "No level " + n + " points left. They refill at the Inn.";
        }
        String a = arg == null ? "" : arg.strip();
        String result;
        switch (sp.name()) {
            case "HALITO" -> {
                s.effects.add(new Model.Effect("HALITO", null, 1, null));
                result = "🔥 Your hands burn. The next task you finish strikes twice as hard.";
            }
            case "KATINO", "SOPIC" -> {
                boolean daily = sp.name().equals("SOPIC");
                TaskSnap t = findTask(s, a, daily, now);
                if (t == null) return taskHint(s, a, daily, now, sp.name());
                Instant until = daily ? now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
                        : now.plus(Duration.ofDays(2));
                s.effects.add(new Model.Effect(sp.name(), t.id(), 1, until));
                result = daily ? "💤 \"" + t.content() + "\" may rest today. Skipping it costs nothing tonight."
                        : "💤 \"" + t.content() + "\" falls asleep. It won't hurt you tonight.";
            }
            case "MASOPIC" -> {
                s.effects.add(new Model.Effect("MASOPIC", null, 1,
                        now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()));
                result = "💤 A day of rest: no daily can hurt you tonight.";
            }
            case "DILTO" -> {
                s.effects.add(new Model.Effect("DILTO", null, c.diltoTicks, null));
                result = "🌫 Darkness falls on the zombies. They can't find you for " + c.diltoTicks + " nights.";
            }
            case "ZILWAN" -> {
                s.zilwanAt = now;
                s.zombies.clear();
                result = "✨ ZILWAN! Every zombie collapses into the dust it came from. Their clocks start over.";
            }
            case "MAMORLIS" -> {
                s.effects.add(new Model.Effect("MAMORLIS", null, 1, now.plus(Duration.ofDays(c.mamorlisDays))));
                result = "🛡 A ward settles over the maze. Monsters arriving in the next " + c.mamorlisDays + " days hit "
                        + Math.round(c.mamorlisReduction * 100) + "% softer.";
            }
            case "MALOR" -> {
                s.effects.add(new Model.Effect("MALOR", null, 1, now.plus(Duration.ofHours(c.malorHours))));
                result = "🌀 Space folds. Your next reschedule within " + c.malorHours + " hours leaves no stain.";
            }
            case "DUMAPIC" -> {
                out.print("map", now, map(s, now));
                result = "🗺 Your map is printing.\n" + mapText(s, now);
            }
            case "MOLITO" -> {
                List<Monster> all = s.monsters.values().stream().filter(m -> m.hittableAt(now) && m.size != Size.WERDNA).toList();
                if (all.isEmpty()) return "No monsters to hit. Save your points.";
                StringBuilder sb = new StringBuilder("⚡ MOLITO! Lightning everywhere:");
                for (Monster m : all) {
                    StringBuilder l = new StringBuilder("\n  ");
                    hit(s, m, c.molitoDamage, spellBlow(sp, now), l, out);
                    sb.append(l);
                }
                result = sb.toString();
            }
            case "MAKANITO" -> {
                List<Monster> weak = s.monsters.values().stream()
                        .filter(m -> m.hittableAt(now) && m.size != Size.WERDNA && m.hp <= c.makanitoMaxHp).toList();
                if (weak.isEmpty()) return "No monster is weak enough (" + c.makanitoMaxHp + " HP or less). Save your points.";
                StringBuilder sb = new StringBuilder("☠ MAKANITO! A silent word:");
                for (Monster m : weak) {
                    StringBuilder l = new StringBuilder("\n  ");
                    hit(s, m, m.hp, spellBlow(sp, now), l, out);
                    sb.append(l);
                }
                result = sb.toString();
            }
            case "HAMAN" -> {
                if (ch.level < 2) return "HAMAN takes a level, and you have none to give.";
                result = haman(s, now, out);
            }
            default -> { // MAHALITO, LAHALITO, MADALTO, TILTOWAIT, MORLIS: one target
                Monster target = spellTarget(s, a, now);
                if (target == null) return a.isEmpty() ? "No monster to target. /target lists them." : "No living monster #" + a + ".";
                if (sp.name().equals("MORLIS")) {
                    target.morlis = true;
                    result = "🛡 MORLIS: " + Bestiary.shownName(target) + " will hit at half strength when it arrives.";
                } else {
                    int dmg = switch (sp.name()) {
                        case "MAHALITO" -> c.mahalitoDamage;
                        case "LAHALITO" -> c.lahalitoDamage;
                        case "MADALTO" -> c.madaltoDamage;
                        default -> c.tiltowaitDamage;
                    };
                    StringBuilder l = new StringBuilder("🔥 " + sp.name() + "! ");
                    hit(s, target, dmg, spellBlow(sp, now), l, out);
                    result = l.toString();
                }
            }
        }
        ch.spellPoints[n - 1]--;
        out.event("cast", now, "spell", sp.name(), "arg", a);
        return result + " (" + ch.spellPoints[n - 1] + " level " + n + " point" + (ch.spellPoints[n - 1] == 1 ? "" : "s") + " left)";
    }

    private static Completion spellBlow(Spell sp, Instant now) {
        return new Completion("spell:" + sp.name(), now.toString(), now, sp.name(), null, List.of(), Priority.P4, false, null, false);
    }

    private Monster spellTarget(State s, String arg, Instant now) {
        List<Monster> living = s.monsters.values().stream().filter(m -> m.hittableAt(now))
                .sorted(Comparator.comparing((Monster m) -> m.arriveAt)).toList();
        if (!arg.isEmpty()) {
            try {
                long id = Long.parseLong(arg.replace("#", ""));
                return living.stream().filter(m -> m.id == id).findFirst().orElse(null);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        for (Monster m : living) if (m.pinned) return m;
        return living.stream().filter(m -> m.size != Size.WERDNA).findFirst().orElse(null);
    }

    private TaskSnap findTask(State s, String words, boolean daily, Instant now) {
        if (words.isBlank()) return null;
        LocalDate today = now.atZone(zone).toLocalDate();
        String w = words.toLowerCase(Locale.forLanguageTag("tr"));
        return s.tasks.values().stream()
                .filter(t -> t.recurring() == daily && t.dueDate() != null && !t.dueDate().isAfter(today))
                .filter(t -> t.content().toLowerCase(Locale.forLanguageTag("tr")).contains(w))
                .findFirst().orElse(null);
    }

    private String taskHint(State s, String words, boolean daily, Instant now, String spell) {
        LocalDate today = now.atZone(zone).toLocalDate();
        List<String> options = s.tasks.values().stream()
                .filter(t -> t.recurring() == daily && t.dueDate() != null && !t.dueDate().isAfter(today))
                .map(TaskSnap::content).limit(6).toList();
        String what = daily ? "a daily due today" : "an overdue task";
        if (options.isEmpty()) return "There's no " + what + " to cast " + spell + " on.";
        return (words.isBlank() ? "Name " + what + ": " : "No " + what + " matches \"" + words + "\". Try: ")
                + "/cast " + spell + " <words from its title>\n" + String.join("\n", options.stream().map(o -> " · " + o).toList());
    }

    /** HAMAN: one level for a random boon. */
    private String haman(State s, Instant now, Outcome out) {
        Character ch = s.character;
        ch.level--;
        ch.xp = c.totalXpFor(ch.level);
        ch.hp = Math.min(ch.hp, ch.maxHp(c));
        Random r = rng(ch, "haman|" + now);
        int boon = r.nextInt(4);
        Monster target = spellTarget(s, "", now);
        if (boon == 3 && target == null) boon = 0;
        String head = "🌟 HAMAN! You give up a level (now " + ch.level + "). ";
        return head + switch (boon) {
            case 1 -> {
                Object loot = loot(s, Rarity.LEGENDARY, now, "HAMAN", r);
                yield loot instanceof Item it ? "A " + it.classLabel + " appears in your hands (item #" + it.id + ")."
                        : "Gold rains down: +" + loot + " gold.";
            }
            case 2 -> {
                ch.curses = 0;
                ch.stats.put(Stat.LUCK, Math.min(18, ch.stat(Stat.LUCK) + 1));
                yield "Every curse lifts, and fortune smiles: LUCK +1.";
            }
            case 3 -> {
                StringBuilder l = new StringBuilder();
                hit(s, target, target.hp, spellBlow(spell("HAMAN"), now), l, out);
                yield "The gods strike for you: " + l + ".";
            }
            default -> {
                ch.hp = ch.maxHp(c);
                for (int n = 1; n <= 7; n++) ch.spellPoints[n - 1] = maxPoints(ch, n);
                ch.stunned = false;
                yield "Light pours in: full HP and every spell point restored.";
            }
        };
    }

    // =================================================================== the map and the bestiary

    public Map<String, Object> map(State s, Instant now) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("near", Cards.near(s, now, 12));
        LocalDate today = now.atZone(zone).toLocalDate();
        List<Map<String, Object>> zombies = new ArrayList<>();
        for (TaskSnap t : s.tasks.values()) {
            if (!isZombie(s, t, today, now)) continue;
            Map<String, Object> z = new LinkedHashMap<>();
            z.put("task", t.content());
            Instant clock = later(later(t.addedAt(), t.lastDueChangeAt()), s.zilwanAt);
            z.put("days", Duration.between(clock, now).toDays());
            zombies.add(z);
        }
        m.put("zombies", zombies);
        m.put("camping", s.campSince != null);
        return m;
    }

    public String mapText(State s, Instant now) {
        Map<String, Object> m = map(s, now);
        StringBuilder sb = new StringBuilder();
        for (Object o : (List<?>) m.get("near")) {
            Map<?, ?> e = (Map<?, ?>) o;
            sb.append(" ").append(e.get("id")).append(". ").append(e.get("name")).append(" — HP ").append(e.get("hp")).append('\n');
        }
        List<?> z = (List<?>) m.get("zombies");
        if (!z.isEmpty()) sb.append(z.size()).append(z.size() == 1 ? " zombie" : " zombies").append(" shamble in the backlog.");
        return sb.length() == 0 ? "The map is empty. Nothing hunts you." : sb.toString().strip();
    }

    public Map<String, Object> bestiary(State s) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (MonsterStatus st : List.of(MonsterStatus.SLAIN, MonsterStatus.FLED, MonsterStatus.STRUCK)) {
            List<Map<String, Object>> rows = new ArrayList<>();
            s.monsters.values().stream().filter(x -> x.status == st && x.endedAt != null)
                    .sorted(Comparator.comparing((Monster x) -> x.endedAt).reversed()).limit(20)
                    .forEach(x -> {
                        Map<String, Object> r = new LinkedHashMap<>();
                        r.put("name", x.identified() ? Bestiary.name(x) : "an unseen being");
                        r.put("date", x.endedAt.atZone(zone).toLocalDate().toString());
                        long early = x.arriveAt.atZone(zone).toLocalDate().toEpochDay() - x.endedAt.atZone(zone).toLocalDate().toEpochDay();
                        if (st == MonsterStatus.SLAIN) r.put("early", Math.max(0, early));
                        rows.add(r);
                    });
            m.put(st.name().toLowerCase(Locale.ROOT), rows);
        }
        return m;
    }

    // =================================================================== the backlog

    /**
     * Overdue and missed-daily damage for day D, judged from the task snapshot taken at the last
     * wake (normally the evening before) plus completions since then. Capped per tick.
     */
    void backlog(State s, LocalDate day, Instant endOfDay, Outcome out) {
        Character ch = s.character;
        if (ch == null || !ch.alive() || s.snapshotAt == null || s.tasks.isEmpty()) return;
        if (ch.createdAt != null && !ch.createdAt.isBefore(endOfDay)) return;
        if (s.campSince != null && s.campSince.isBefore(endOfDay)) return; // CAMP: the backlog can't reach you
        LocalDate born = ch.createdAt == null ? null : ch.createdAt.atZone(zone).toLocalDate();
        Model.Effect dilto = effect(s, "DILTO", endOfDay);
        boolean masopic = effect(s, "MASOPIC", endOfDay) != null;
        int overdue = 0, missed = 0, zombies = 0, raw = 0;
        for (TaskSnap t : s.tasks.values()) {
            if (ignored(t)) continue;
            Instant done = s.lastCompletion.get(t.id());
            if (done != null && done.isAfter(s.snapshotAt) && !done.isAfter(endOfDay)) continue;
            if (spared(s, "KATINO", t.id(), endOfDay)) continue;
            boolean zombie = isZombie(s, t, day, endOfDay);
            if (!zombie && (t.dueDate() == null || t.dueDate().isAfter(day))) continue;
            // Grace: what was already overdue when the hero was created doesn't hurt for a few days.
            if (born != null && t.dueDate() != null && t.dueDate().isBefore(born) && day.isBefore(born.plusDays(c.graceDays))) continue;
            if (t.recurring()) {
                if (masopic || spared(s, "SOPIC", t.id(), endOfDay)) continue;
                missed++;
                raw += c.missedDailyDamage;
            } else if (zombie) {
                if (dilto != null) continue;
                zombies++;
                raw += c.overdueDamage.get(GameConfig.priorityIndex(t.priority())) + c.zombieExtraDamage;
            } else {
                overdue++;
                raw += c.overdueDamage.get(GameConfig.priorityIndex(t.priority()));
            }
        }
        // One-night spells are spent now, whether or not they mattered.
        for (Model.Effect e : s.effects) {
            if (e.kind.equals("KATINO")) e.count = 0;
            if ((e.kind.equals("SOPIC") || e.kind.equals("MASOPIC")) && e.activeAt(endOfDay)) e.count = 0;
        }
        if (dilto != null) dilto.count--;
        if (raw == 0) return;
        int cap = Math.max(1, (int) Math.floor(ch.maxHp(c) * c.tickCapShare));
        int dmg = Math.min(raw, cap);
        ch.hp -= dmg;
        StringBuilder what = new StringBuilder();
        if (overdue > 0) what.append(overdue).append(overdue == 1 ? " overdue task" : " overdue tasks");
        if (missed > 0) what.append(what.length() > 0 ? ", " : "").append(missed).append(missed == 1 ? " missed daily" : " missed dailies");
        if (zombies > 0) what.append(what.length() > 0 ? ", " : "").append(zombies).append(zombies == 1 ? " zombie" : " zombies");
        out.line("🩸 " + Lore.pick(Lore.BLEED, day.toString(), Map.of()) + " " + what + " on " + DAY.format(day)
                + ": −" + dmg + " HP" + (dmg < raw ? " (capped from " + raw + ")" : "")
                + " (" + Math.max(0, ch.hp) + "/" + ch.maxHp(c) + ").");
        out.event("backlog", endOfDay, "day", day.toString(), "overdue", overdue, "missed", missed, "zombies", zombies,
                "raw", raw, "damage", dmg);
        checkDeath(s, ch, endOfDay, "bled out by the backlog", out);
    }

    private boolean spared(State s, String kind, String taskId, Instant at) {
        for (Model.Effect e : s.effects) {
            if (e.kind.equals(kind) && taskId.equals(e.target) && e.activeAt(at)) return true;
        }
        return false;
    }

    // =================================================================== death, decay, the Temple

    void decay(State s, Instant at, Outcome out) {
        Character ch = s.character;
        if (ch == null || (ch.status != Status.DEAD && ch.status != Status.ASHES)) return;
        Instant since = ch.statusSince != null ? ch.statusSince : ch.diedAt;
        if (since == null || Duration.between(since, at).toDays() < c.decayDays) return;
        if (ch.status == Status.DEAD) {
            ch.status = Status.ASHES;
            ch.statusSince = at;
            String story = Lore.pick(Lore.ASHES, ch.name + at, Map.of("hero", ch.name));
            out.line("⚱ " + story + " The Temple can still try, for " + c.titheAshes * ch.level + " gold.");
            Map<String, Object> data = Cards.hero(ch, c);
            data.put("story", story);
            out.print("ashes", at, data);
            out.event("ashes", at);
        } else {
            lose(s, at, out);
        }
    }

    /** The end: the tombstone prints, the hero joins the Hall of the Fallen. */
    void lose(State s, Instant at, Outcome out) {
        Character ch = s.character;
        ch.status = Status.LOST;
        ch.statusSince = at;
        if (ch.mode == Model.Mode.SOFTCORE) s.inheritedXp = (int) Math.round(ch.xp * c.softcoreInheritShare);
        String story = Lore.pick(Lore.LOST, ch.name + at, Map.of("hero", ch.name));
        long days = ch.createdAt == null ? 0 : Duration.between(ch.createdAt, ch.diedAt == null ? at : ch.diedAt).toDays();
        Map<String, Object> epitaph = Cards.hero(ch, c);
        epitaph.put("cause", ch.causeOfDeath == null ? "lost in the maze" : ch.causeOfDeath);
        epitaph.put("days", days);
        epitaph.put("fallen", at.toString());
        epitaph.put("story", story);
        out.fallen.add(epitaph);
        out.print("tombstone", at, epitaph);
        out.line("🪦 " + story + (s.inheritedXp > 0 ? " Your next hero inherits " + s.inheritedXp + " XP." : "")
                + " Send /roll <name> to begin again.");
        out.event("lost", at, "hero", ch.name, "level", ch.level);
    }

    /** /temple: pay the tithe and pray. Returns what happened. */
    public String temple(State s, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null) return "You have no hero.";
        if (ch.alive()) {
            return ch.curses > 0 ? "You're alive. /temple uncurse lifts your curse for " + c.uncursePrice + " gold."
                    : "You're alive and well. The priests have nothing to do for you.";
        }
        if (ch.status == Status.LOST) return ch.name + " is lost. Not even the Temple can help.";
        boolean dead = ch.status == Status.DEAD;
        int tithe = (dead ? c.titheDead : c.titheAshes) * ch.level;
        if (ch.gold < tithe) {
            return "The priests want " + tithe + " gold for a " + (dead ? "body" : "pile of ashes")
                    + ". You have " + ch.gold + ". Your spirit can earn it: completed tasks still pay gold.";
        }
        ch.gold -= tithe;
        ch.templeAttempts++;
        double chance = resurrectChance(s);
        boolean ok = rng(ch, "temple|" + ch.templeAttempts).nextDouble() < chance;
        String story;
        if (ok) {
            ch.status = Status.ALIVE;
            ch.statusSince = now;
            ch.hp = 1;
            ch.stats.put(Stat.VITALITY, Math.max(3, ch.stat(Stat.VITALITY) - 1));
            story = Lore.pick(Lore.TEMPLE_SUCCESS, ch.name + ch.templeAttempts, Map.of("hero", ch.name));
        } else if (dead) {
            ch.status = Status.ASHES;
            ch.statusSince = now;
            story = Lore.pick(Lore.TEMPLE_FAIL_DEAD, ch.name + ch.templeAttempts, Map.of("hero", ch.name));
        } else {
            story = Lore.pick(Lore.TEMPLE_FAIL_ASHES, ch.name + ch.templeAttempts, Map.of("hero", ch.name));
        }
        Map<String, Object> data = Cards.hero(ch, c);
        data.put("success", ok);
        data.put("tithe", tithe);
        data.put("chance", (int) Math.round(chance * 100));
        data.put("from", dead ? "DEAD" : "ASHES");
        data.put("story", story);
        out.print("temple", now, data);
        out.event("temple", now, "success", ok, "tithe", tithe, "chance", chance);
        if (!ok && !dead) lose(s, now, out);
        String head = "⛪ Tithe paid: " + tithe + " gold (" + Math.round(chance * 100) + "% chance). ";
        if (ok) return head + story + " HP 1/" + ch.maxHp(c) + ", VITALITY −1. Rest at the Inn to heal.";
        return head + story + (dead ? " Ashes can still be raised, for " + c.titheAshes * ch.level + " gold." : "");
    }

    public double resurrectChance(State s) {
        Character ch = s.character;
        double p = c.resurrectBase + c.resurrectPerVitality * (ch.stat(Stat.VITALITY) - 10)
                + c.resurrectPerPiety * (ch.stat(Stat.PIETY) - 10) + c.resurrectPerLuck * (ch.luck(c) - 10);
        Model.Alignment a = c.alignmentOf(s.alignmentScore);
        if (a == Model.Alignment.GOOD) p += c.resurrectGood;
        if (a == Model.Alignment.EVIL) p += c.resurrectEvil;
        return Math.clamp(p, c.resurrectMin, c.resurrectMax);
    }

    /** /temple uncurse */
    public String uncurse(State s, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        if (ch.curses == 0) return "You carry no curse.";
        if (ch.gold < c.uncursePrice) return "Lifting a curse costs " + c.uncursePrice + " gold. You have " + ch.gold + ".";
        ch.gold -= c.uncursePrice;
        int n = ch.curses;
        ch.curses = 0;
        out.event("uncursed", now, "curses", n);
        return "⛪ The priests burn sage and mutter. The curse" + (n > 1 ? "s lift" : " lifts") + ". LUCK is yours again (−"
                + c.uncursePrice + " gold).";
    }

    // =================================================================== loot

    private void openChest(State s, Monster m, Instant at, Outcome out) {
        Character ch = s.character;
        Random r = rng(ch, "chest|" + m.eventId);
        List<Integer> table = m.size == Size.WERDNA ? c.rarityWerdna : m.size == Size.DRAGON ? c.rarityDragon : c.rarityQuestOgre;
        Rarity rarity = rollRarity(r, table);
        String trap = null;
        boolean avoided = false;
        int trapDamage = 0;
        if (r.nextDouble() < c.trapChance) {
            double avoid = Math.clamp(c.trapAvoidPerAgility * (ch.stat(Stat.AGILITY) - 8) + c.trapAvoidPerLuck * (ch.luck(c) - 10), 0, 0.95);
            trap = TRAPS.get(r.nextInt(TRAPS.size()));
            avoided = r.nextDouble() < avoid;
        }
        String name = Bestiary.name(m);
        List<String> story = new ArrayList<>();
        story.add(Lore.pick(Lore.CHEST, m.eventId, Map.of()));
        if (trap != null) story.add(avoided ? Lore.pick(Lore.TRAP_AVOIDED, m.eventId, Map.of()) : Lore.TRAPS.get(trap));
        Object loot = null;
        if (trap != null && !avoided) {
            switch (trap) {
                case "POISON_NEEDLE", "GAS_BOMB" -> {
                    double share = trap.equals("POISON_NEEDLE") ? c.poisonNeedleShare : c.gasBombShare;
                    trapDamage = (int) Math.ceil(ch.maxHp(c) * share);
                    ch.hp -= trapDamage;
                }
                case "ALARM" -> alarm(s, at, out);
                case "STUNNER" -> {
                    ch.stunned = true;
                    java.util.Arrays.fill(ch.spellPoints, 0);
                }
                default -> { }
            }
        }
        if (!"TELEPORTER".equals(trap) || avoided) loot = loot(s, rarity, at, name, r);
        String found = loot instanceof Item it ? it.classLabel : loot instanceof Integer g ? g + " gold" : "nothing";
        if (loot instanceof Item it) story.add(Lore.pick(Lore.FOUND, m.eventId, Map.of("item", it.classLabel)));

        StringBuilder line = new StringBuilder("📦 Chest from ").append(name).append(": ");
        if (trap != null) line.append(avoided ? "trap disarmed, " : prettyTrap(trap) + (trapDamage > 0 ? " (−" + trapDamage + " HP)" : "") + ", ");
        line.append(found).append(loot instanceof Item it ? " (#" + it.id + ")" : "").append('.');
        out.line(line.toString());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("monster", name);
        data.put("trap", trap == null ? null : prettyTrap(trap));
        data.put("avoided", avoided);
        data.put("trapDamage", trapDamage);
        data.put("found", found);
        if (loot instanceof Item it) data.putAll(Cards.item(it));
        data.put("hp", Math.max(0, ch.hp));
        data.put("maxHp", ch.maxHp(c));
        data.put("story", String.join(" ", story));
        out.print("chest", at, data);
        out.event("chest", at, "monster", m.id, "trap", trap, "avoided", avoided, "found", found);
        if (trapDamage > 0) checkDeath(s, ch, at, "killed by a " + prettyTrap(trap).toLowerCase(Locale.ROOT), out);
    }

    private static String prettyTrap(String trap) {
        return switch (trap) {
            case "POISON_NEEDLE" -> "Poison needle";
            case "GAS_BOMB" -> "Gas bomb";
            case "ALARM" -> "Alarm";
            case "TELEPORTER" -> "Teleporter";
            case "STUNNER" -> "Stunner";
            default -> trap;
        };
    }

    /** An Alarm trap wakes a Wandering Ogre that arrives in two days, unseen like any other. */
    private void alarm(State s, Instant at, Outcome out) {
        Monster a = new Monster();
        a.id = s.nextMonsterId++;
        a.eventId = ALARM + a.id;
        a.eventTitle = "the Alarm";
        a.type = Model.MonsterType.WANDERING;
        a.size = Size.OGRE;
        a.maxHp = c.bySize(c.sizeHp, Size.OGRE);
        a.hp = a.maxHp;
        a.spawnAt = at;
        a.arriveAt = at.plus(Duration.ofHours(c.alarmHours));
        s.monsters.put(a.eventId, a);
        spawn(s, a, out);
    }

    /** 3% (+0.5% per LUCK above 10) of finished quests drop something. */
    private void questDrop(State s, Completion cp, Outcome out) {
        Character ch = s.character;
        Random r = rng(ch, "drop|" + cp.key());
        double chance = c.questDropChance + c.questDropPerLuck * Math.max(0, ch.luck(c) - 10);
        if (r.nextDouble() >= chance) return;
        Object loot = loot(s, rollRarity(r, c.rarityQuestOgre), cp.completedAt(), "a finished quest", r);
        if (loot instanceof Item it) {
            String story = Lore.pick(Lore.QUEST_DROP, cp.key(), Map.of("item", it.classLabel));
            out.line("🎁 " + story + " (#" + it.id + ", from \"" + cp.content() + "\")");
            Map<String, Object> data = Cards.item(it);
            data.put("found", it.classLabel);
            data.put("quest", cp.content());
            data.put("story", story);
            out.print("chest", cp.completedAt(), data);
        } else if (loot instanceof Integer g) {
            out.line("🎁 Finishing \"" + cp.content() + "\" turned up " + g + " gold.");
        }
    }

    private static Rarity rollRarity(Random r, List<Integer> weights) {
        int total = weights.stream().mapToInt(Integer::intValue).sum();
        int roll = r.nextInt(Math.max(1, total));
        for (int i = 0; i < weights.size(); i++) {
            roll -= weights.get(i);
            if (roll < 0) return Rarity.values()[i];
        }
        return Rarity.LEGENDARY;
    }

    /** A wishlist item of that rarity (maybe cursed), or gold when the wishlist has none. */
    private Object loot(State s, Rarity rarity, Instant at, String source, Random r) {
        Character ch = s.character;
        List<WishItem> pool = s.wishlist.stream().filter(w -> w.rarity() == rarity).toList();
        int idx = rarity.ordinal();
        if (pool.isEmpty()) {
            int gold = c.goldInstead.get(idx);
            ch.gold += gold;
            ch.goldSinceRest += gold;
            return gold;
        }
        WishItem w = pool.get(r.nextInt(pool.size()));
        Item it = new Item();
        it.id = s.nextItemId++;
        it.rarity = rarity;
        it.classLabel = c.itemClasses.get(idx);
        it.wishlistItemId = w.id();
        it.name = w.name();
        it.cursed = r.nextDouble() < Math.max(0, c.curseChance - c.curseLessPerLuck * Math.max(0, ch.luck(c) - 10));
        it.foundAt = at;
        it.source = source;
        s.inventory.add(it);
        return it;
    }

    // =================================================================== Boltac's Trading Post

    /** A price after the CHA discount (−2% per point above 10). */
    public int price(Character ch, int base) {
        double off = c.chaDiscountPerPoint * Math.max(0, ch.stat(Stat.CHA) - 10);
        return (int) Math.round(base * Math.max(0.2, 1 - off));
    }

    public int identifyPrice(Character ch, Rarity r) {
        return price(ch, c.identifyPrice.get(r.ordinal()));
    }

    public int buyPrice(Character ch, Rarity r) {
        return price(ch, c.buyPrice.get(r.ordinal()));
    }

    private Item held(State s, long id) {
        return s.inventory.stream().filter(i -> i.id == id && i.held()).findFirst().orElse(null);
    }

    public String identify(State s, long itemId, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        Item it = held(s, itemId);
        if (it == null) return "You don't have item #" + itemId + ". /inventory lists yours.";
        if (it.state != ItemState.UNIDENTIFIED) return it.name + " is already identified. /use " + it.id + " to claim it.";
        int cost = identifyPrice(ch, it.rarity);
        if (ch.gold < cost) return "Boltac wants " + cost + " gold to identify a " + it.classLabel + ". You have " + ch.gold + ".";
        ch.gold -= cost;
        Map<String, Object> data;
        String story;
        if (it.cursed) {
            it.state = ItemState.CURSED;
            ch.curses++;
            story = Lore.pick(Lore.CURSE, "c" + it.id, Map.of());
            data = Cards.item(it);
            data.put("cursed", true);
        } else {
            it.state = ItemState.IDENTIFIED;
            story = Lore.pick(Lore.IDENTIFIED_ITEM, "i" + it.id, Map.of("item", it.name));
            data = Cards.item(it);
            data.put("cursed", false);
        }
        data.put("story", story);
        data.put("cost", cost);
        out.print("item", now, data);
        out.event("identified_item", now, "item", it.id, "cursed", it.cursed, "cost", cost);
        return it.cursed
                ? "💀 " + story + " (−" + cost + " gold, LUCK −" + c.curseLuckPenalty + " until /temple uncurse)"
                : "✨ " + story + " (−" + cost + " gold) /use " + it.id + " when you want to claim it.";
    }

    public String sell(State s, long itemId, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        Item it = held(s, itemId);
        if (it == null) return "You don't have item #" + itemId + ".";
        if (it.state != ItemState.UNIDENTIFIED) return "Boltac only buys sight unseen. /use " + it.id + " claims it instead.";
        int paid = c.identifyPrice.get(it.rarity.ordinal()) / 2;
        ch.gold += paid;
        it.state = ItemState.SOLD;
        out.event("sold", now, "item", it.id, "gold", paid);
        return "💰 Boltac takes the " + it.classLabel + " without looking and pays " + paid + " gold. Whatever it was, it's his now.";
    }

    public String use(State s, long itemId, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        Item it = held(s, itemId);
        if (it == null) return "You don't have item #" + itemId + ".";
        if (it.state != ItemState.IDENTIFIED) return "Identify it first: /identify " + it.id + ".";
        it.state = ItemState.USED;
        Map<String, Object> data = Cards.item(it);
        data.put("hero", ch.name);
        data.put("story", Lore.pick(Lore.CLAIM, "u" + it.id, Map.of()));
        out.print("claim", now, data);
        out.event("used", now, "item", it.id, "name", it.name);
        return "🎟 Your claim slip is printing: " + it.name + ". Go get it.";
    }

    public String buy(State s, WishItem w, Instant now, Outcome out) {
        Character ch = s.character;
        if (ch == null || ch.status == Status.LOST) return "You have no hero.";
        int cost = buyPrice(ch, w.rarity());
        if (ch.gold < cost) return "Boltac wants " + cost + " gold for " + w.name() + ". You have " + ch.gold + ".";
        ch.gold -= cost;
        Item it = new Item();
        it.id = s.nextItemId++;
        it.rarity = w.rarity();
        it.classLabel = c.itemClasses.get(w.rarity().ordinal());
        it.wishlistItemId = w.id();
        it.name = w.name();
        it.state = ItemState.IDENTIFIED;
        it.foundAt = now;
        it.source = "Boltac's Trading Post";
        s.inventory.add(it);
        out.event("bought", now, "item", it.id, "cost", cost);
        return "🛒 Boltac wraps up " + w.name() + " (−" + cost + " gold). It's item #" + it.id + ": /use " + it.id + " to claim it.";
    }

    // =================================================================== alignment

    private void align(State s, String taskId, String kind, int points, Instant at, Outcome out) {
        if (s.character == null || s.character.status == Status.LOST || points == 0) return;
        Model.Alignment before = c.alignmentOf(s.alignmentScore);
        s.alignmentScore += points;
        out.alignment.add(new AlignmentEvent(taskId, kind, points, at));
        Model.Alignment after = c.alignmentOf(s.alignmentScore);
        if (after != before) {
            out.line(switch (after) {
                case GOOD -> "😇 Your word has become your bond. Alignment: Good (+10% at the Temple).";
                case EVIL -> "😈 Promises bend around you now. Alignment: Evil (+25% gold from kills, −15% at the Temple).";
                case NEUTRAL -> "⚖ Your alignment drifts back to Neutral.";
            });
        }
    }

    /**
     * Compares the tasks now with the last snapshot: due dates moved later, removed, or overdue
     * tasks deleted all cost alignment (a completion in between makes it no reschedule). Then the
     * new list becomes the snapshot.
     */
    void syncTasks(State s, List<TaskSnap> tasksNow, Instant now, Outcome out) {
        Map<String, TaskSnap> next = new LinkedHashMap<>();
        Map<String, TaskSnap> fresh = new LinkedHashMap<>();
        for (TaskSnap t : tasksNow) fresh.put(t.id(), t);
        LocalDate today = now.atZone(zone).toLocalDate();
        boolean judge = s.snapshotAt != null;
        for (TaskSnap old : s.tasks.values()) {
            if (!judge) break;
            TaskSnap cur = fresh.get(old.id());
            Instant done = s.lastCompletion.get(old.id());
            boolean completedSince = done != null && done.isAfter(s.snapshotAt);
            if (completedSince) continue;
            if (cur == null) {
                if (!old.recurring() && old.dueDate() != null && old.dueDate().isBefore(today)) {
                    Instant touched = later(old.addedAt(), old.lastDueChangeAt());
                    if (touched != null && Duration.between(touched, now).toDays() >= c.zombieDays) {
                        out.line("🧹 \"" + old.content() + "\" is gone. Pruning dead tasks is healthy.");
                    } else {
                        align(s, old.id(), "abandoned", c.abandonedPoints, now, out);
                        out.line("🏳 You abandoned \"" + old.content() + "\" while it was overdue (alignment " + c.abandonedPoints + ").");
                    }
                }
                continue;
            }
            if (old.dueDate() != null && cur.dueDate() == null) {
                align(s, old.id(), "date_removed", c.dateRemovedPoints, now, out);
                out.line("📅 \"" + cur.content() + "\" lost its date (alignment " + c.dateRemovedPoints + ").");
            } else if (old.dueDate() != null && cur.dueDate() != null && cur.dueDate().isAfter(old.dueDate())) {
                Model.Effect malor = effect(s, "MALOR", now);
                if (malor != null) {
                    malor.count--;
                    out.line("🌀 \"" + cur.content() + "\" slips to " + DAY.format(cur.dueDate()) + " under MALOR. No stain.");
                } else {
                    align(s, old.id(), "rescheduled", c.reschedulePoints, now, out);
                    out.line("📅 \"" + cur.content() + "\" pushed to " + DAY.format(cur.dueDate()) + " (alignment " + c.reschedulePoints + ").");
                }
            }
        }
        for (TaskSnap t : tasksNow) {
            TaskSnap old = s.tasks.get(t.id());
            Instant changed;
            if (old == null) changed = now; // the clock starts when the game first sees a task
            else if (java.util.Objects.equals(old.dueDate(), t.dueDate())) changed = old.lastDueChangeAt();
            else changed = now;
            next.put(t.id(), new TaskSnap(t.id(), t.content(), t.projectName(), t.dueDate(), t.recurring(),
                    t.priority(), t.parentId(), t.addedAt(), changed));
        }
        s.tasks.clear();
        s.tasks.putAll(next);
        s.snapshotAt = now;
        // Zombies: announce each one once, when it rises.
        LocalDate todayNow = now.atZone(zone).toLocalDate();
        Set<String> risen = new java.util.TreeSet<>();
        for (TaskSnap t : s.tasks.values()) {
            if (!isZombie(s, t, todayNow.minusDays(1), now)) continue;
            risen.add(t.id());
            if (!s.zombies.contains(t.id()) && s.character != null && s.character.alive()) {
                out.line("🧟 " + Lore.pick(Lore.ZOMBIE_RISE, t.id(), Map.of("task", t.content()))
                        + " It hurts every night until you finish it (+" + c.zombieBonusXp + " XP) or delete it (free).");
            }
        }
        s.zombies.clear();
        s.zombies.addAll(risen);
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    // =================================================================== commands

    /** /target n pins a living monster by its number; null unpins everything. */
    public Monster pin(State s, Long monsterId) {
        Monster chosen = null;
        for (Monster m : s.monsters.values()) {
            if (monsterId != null && m.id == monsterId && m.alive()) chosen = m;
        }
        if (monsterId != null && chosen == null) return null;
        for (Monster m : s.monsters.values()) m.pinned = false;
        if (chosen != null) chosen.pinned = true;
        return chosen;
    }

    /**
     * A reply to a digest line: moves that completion's stat XP to another stat.
     * Returns null on success, else why not.
     */
    public String reassign(State s, String completionKey, Stat to) {
        Character ch = s.character;
        Stat from = s.completionStats.get(completionKey);
        Integer xp = s.completionXp.get(completionKey);
        Instant when = s.completionTimes.get(completionKey);
        if (ch == null || from == null || xp == null) return "I can't find that task anymore.";
        if (!to.trainable()) return to.label + " can't be trained by tasks; it grows on its own.";
        if (from == to) return "It already trained " + to.label + ".";
        if (ch.lastRestAt != null && when != null && when.isBefore(ch.lastRestAt)) {
            return "That one was already counted at your last rest.";
        }
        Map<Stat, Integer> m = ch.statXpSinceRest;
        m.merge(from, -xp, Integer::sum);
        if (m.getOrDefault(from, 0) <= 0) m.remove(from);
        m.merge(to, xp, Integer::sum);
        s.completionStats.put(completionKey, to);
        return null;
    }

    public int xpToNext(Character ch) {
        return Math.max(0, c.totalXpFor(ch.level + 1) - ch.xp);
    }

    public GameConfig config() {
        return c;
    }

    /** Randomness that depends only on the character and what happened, never on when we woke up. */
    static Random rng(Character ch, String key) {
        long seed = 1125899906842597L;
        String k = (ch == null ? 0 : ch.id) + "|" + key;
        for (int i = 0; i < k.length(); i++) seed = 31 * seed + k.charAt(i);
        return new Random(seed);
    }
}
