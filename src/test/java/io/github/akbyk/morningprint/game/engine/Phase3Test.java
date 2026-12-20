package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.MonsterStatus;
import io.github.akbyk.morningprint.game.engine.Model.State;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 3: spells, zombies, CAMP, blessings, Werdna. */
class Phase3Test {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private final GameConfig config = new GameConfig();
    private final GameEngine engine = new GameEngine(config);

    private static Instant at(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant();
    }

    private static LocalDate d(int day) {
        return LocalDate.of(2026, 12, day);
    }

    /** VIT 11 → 16 max HP; I.Q. 13. */
    private State newGame(Instant created) {
        State s = new State();
        Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
        alloc.put(Stat.IQ, 5);
        alloc.put(Stat.VITALITY, 3);
        engine.createCharacter(s, "Alaz", alloc, 8, Model.Mode.SOFTCORE, created, 1, new Outcome());
        engine.catchUp(s, List.of(), List.of(), created);
        return s;
    }

    private static DungeonEvent event(String id, String title, Instant start) {
        return new DungeonEvent(id, title, null, start, false, null, at(1, 7, 0), at(1, 7, 0), false);
    }

    private static Completion quest(String id, Instant when, String title) {
        return new Completion(id, "", when, title, "Inbox", List.of(), Priority.P1, false, null, false);
    }

    private static TaskSnap task(String id, LocalDate due, boolean recurring) {
        return new TaskSnap(id, "Task " + id, "School", due, recurring, Priority.P4, null, at(1, 7, 0), at(1, 7, 0));
    }

    // ------------------------------------------------------------------ spells

    @Test
    void aNewMageKnowsLevelOneWithTwoPoints() {
        State s = newGame(at(1, 8, 0));
        assertEquals(1, s.character.spellsKnown);
        assertEquals(2, s.character.spellPoints[0]);
        assertTrue(engine.cast(s, "TILTOWAIT", "", at(1, 9, 0), new Outcome()).contains("character level 13"));
    }

    @Test
    void halitoDoublesTheNextHitAndPointsRunOut() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(9, 10, 0))), at(1, 9, 0));
        engine.cast(s, "halito", "", at(1, 9, 30), new Outcome());
        engine.catchUp(s, List.of(quest("q", at(1, 10, 0), "anything")), List.of(event("e", "Ogre", at(9, 10, 0))), at(1, 11, 0));
        assertEquals(30 - 8, s.monsters.get("e").hp); // P1 base 4 × 2
        engine.cast(s, "HALITO", "", at(1, 12, 0), new Outcome());
        assertTrue(engine.cast(s, "HALITO", "", at(1, 12, 5), new Outcome()).contains("No level 1 points"));
    }

    @Test
    void theInnTeachesNewLevelsAndRefillsPoints() {
        State s = newGame(at(1, 8, 0));
        s.character.level = 4;
        s.character.spellPoints[0] = 0;
        Outcome o = engine.catchUp(s, List.of(new Completion("inn", "2026-12-06", at(6, 20, 0), "Rest at the Inn", "Daily Quests",
                List.of(), Priority.P4, true, d(6), false)), List.of(), at(6, 21, 0));
        assertEquals(2, s.character.spellsKnown); // level 4: spell level 2 opens at 3; level 3 waits for 5
        assertEquals(1, o.prints.stream().filter(p -> p.type().equals("scroll")).count());
        assertEquals(config.spellBasePoints + 1, s.character.spellPoints[0]); // level 4: 2 + (4−1)/2
    }

    @Test
    void directDamageSpellsHitAndRevealTheTarget() {
        State s = newGame(at(1, 8, 0));
        s.character.spellsKnown = 3;
        s.character.spellPoints[2] = 2;
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(9, 10, 0))), at(1, 9, 0));
        engine.cast(s, "MAHALITO", "", at(1, 10, 0), new Outcome());
        Monster m = s.monsters.get("e");
        assertEquals(22, m.hp);
        assertTrue(m.identified());
        engine.cast(s, "MOLITO", "", at(1, 10, 5), new Outcome());
        assertEquals(18, m.hp);
    }

    @Test
    void katinoSparesOneOverdueTaskForOneNight() {
        State s = newGame(at(1, 8, 0));
        s.character.hp = 100;
        List<TaskSnap> tasks = List.of(task("a", d(1), false));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));
        engine.cast(s, "KATINO", "task a", at(1, 22, 30), new Outcome());
        engine.catchUp(s, List.of(), List.of(), tasks, at(2, 8, 0));
        assertEquals(100, s.character.hp);
        engine.catchUp(s, List.of(), List.of(), tasks, at(3, 8, 0));
        assertEquals(99, s.character.hp);
    }

    @Test
    void sopicSparesADailyToday() {
        State s = newGame(at(1, 8, 0));
        s.character.spellsKnown = 2;
        s.character.spellPoints[1] = 1;
        List<TaskSnap> tasks = List.of(task("r", d(1), true), task("x", d(1), true));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 12, 0));
        engine.cast(s, "SOPIC", "task r", at(1, 13, 0), new Outcome());
        engine.catchUp(s, List.of(), List.of(), tasks, at(2, 8, 0));
        assertEquals(16 - 2, s.character.hp); // only "x" hurt
    }

    @Test
    void morlisAndMamorlisSoftenArrivals() {
        State s = newGame(at(1, 8, 0));
        s.character.hp = 100;
        s.character.spellsKnown = 5;
        s.character.spellPoints[3] = 1;
        s.character.spellPoints[4] = 1;
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(3, 10, 0))), at(1, 9, 0));
        engine.cast(s, "MORLIS", "", at(1, 10, 0), new Outcome());
        engine.cast(s, "MAMORLIS", "", at(1, 10, 5), new Outcome());
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(3, 10, 0))), at(3, 12, 0));
        assertEquals(100 - 12, s.character.hp); // 30 → 15 → ceil(11.25) = 12
    }

    @Test
    void malorForgivesOneReschedule() {
        State s = newGame(at(1, 8, 0));
        s.character.spellsKnown = 7;
        s.character.spellPoints[6] = 1;
        engine.catchUp(s, List.of(), List.of(), List.of(task("a", d(2), false), task("b", d(2), false)), at(1, 9, 0));
        engine.cast(s, "MALOR", "", at(1, 10, 0), new Outcome());
        engine.catchUp(s, List.of(), List.of(), List.of(task("a", d(5), false), task("b", d(5), false)), at(1, 12, 0));
        assertEquals(-1, s.alignmentScore); // one forgiven, one not
    }

    @Test
    void hamanTradesALevelForABoon() {
        State s = newGame(at(1, 8, 0));
        s.character.level = 11;
        s.character.spellsKnown = 6;
        s.character.spellPoints[5] = 1;
        String r = engine.cast(s, "HAMAN", "", at(1, 10, 0), new Outcome());
        assertEquals(10, s.character.level);
        assertEquals(config.totalXpFor(10), s.character.xp);
        assertTrue(r.contains("HAMAN"));
    }

    // ------------------------------------------------------------------ zombies

    @Test
    void forgottenTasksRiseAsZombiesHurtAndCrumble() {
        State s = newGame(at(1, 8, 0));
        s.character.hp = 100;
        List<TaskSnap> tasks = List.of(task("u", null, false));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 9, 0)); // first seen now
        Outcome o = engine.catchUp(s, List.of(), List.of(), tasks, at(16, 9, 0));
        assertTrue(s.zombies.contains("u"));
        assertEquals(1, o.digest.stream().filter(l -> l.text().startsWith("🧟")).count());
        Outcome again = engine.catchUp(s, List.of(), List.of(), tasks, at(16, 12, 0));
        assertEquals(0, again.digest.stream().filter(l -> l.text().startsWith("🧟")).count()); // rises once
        int hp = s.character.hp;
        engine.catchUp(s, List.of(), List.of(), tasks, at(17, 9, 0));
        assertEquals(hp - 2, s.character.hp); // p4 overdue 1 + zombie 1
        int xp = s.character.xp;
        engine.catchUp(s, List.of(quest("u", at(17, 10, 0), "Task u")), List.of(), List.of(), at(17, 11, 0));
        assertEquals(xp + 30 + config.zombieBonusXp, s.character.xp);
        assertFalse(s.zombies.contains("u"));
    }

    @Test
    void ignoredProjectsNeverHurt() {
        State s = newGame(at(1, 8, 0));
        config.ignoredProjects = new ArrayList<>(List.of("Someday"));
        TaskSnap someday = new TaskSnap("s", "Learn piano", "Someday", d(1), false, Priority.P1, null, at(1, 7, 0), at(1, 7, 0));
        engine.catchUp(s, List.of(), List.of(), List.of(someday), at(1, 22, 0));
        engine.catchUp(s, List.of(), List.of(), List.of(someday), at(2, 8, 0));
        assertEquals(16, s.character.hp);
    }

    @Test
    void diltoAndZilwanHoldTheZombiesOff() {
        State s = newGame(at(1, 8, 0));
        s.character.hp = 100;
        s.character.spellsKnown = 6;
        s.character.spellPoints[1] = 1;
        s.character.spellPoints[5] = 1;
        List<TaskSnap> tasks = List.of(task("u", null, false));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 9, 0));
        engine.catchUp(s, List.of(), List.of(), tasks, at(16, 9, 0));
        engine.cast(s, "DILTO", "", at(16, 10, 0), new Outcome());
        int hp = s.character.hp;
        engine.catchUp(s, List.of(), List.of(), tasks, at(18, 9, 0)); // two nights
        assertEquals(hp, s.character.hp);
        engine.cast(s, "ZILWAN", "", at(18, 10, 0), new Outcome());
        engine.catchUp(s, List.of(), List.of(), tasks, at(20, 9, 0));
        assertEquals(hp, s.character.hp); // clocks reset: not zombies for 14 days
    }

    // ------------------------------------------------------------------ camp

    @Test
    void campStopsTheBacklogAndMonstersWaitAtTheEdge() {
        State s = newGame(at(1, 8, 0));
        s.character.gold = 100;
        List<TaskSnap> tasks = List.of(task("a", d(1), false));
        List<DungeonEvent> cal = List.of(event("e", "Ogre", at(2, 10, 0)));
        engine.catchUp(s, List.of(), cal, tasks, at(1, 12, 0));
        engine.camp(s, at(1, 13, 0), new Outcome());
        engine.catchUp(s, List.of(), cal, tasks, at(2, 12, 0));
        assertEquals(16, s.character.hp);       // no backlog, no strike
        assertEquals(90, s.character.gold);     // one night: 10 × level 1
        Monster m = s.monsters.get("e");
        assertTrue(m.waiting && m.alive());
        engine.catchUp(s, List.of(quest("q", at(2, 13, 0), "hit")), cal, tasks, at(2, 14, 0));
        assertEquals(26, m.hp);                 // waiting monsters can still be fought
        s.character.hp = 100;
        engine.leave(s, at(2, 15, 0), new Outcome());
        assertEquals(MonsterStatus.STRUCK, m.status);
        assertEquals(100 - 26, s.character.hp);
    }

    @Test
    void campIsLimitedAndPaid() {
        State s = newGame(at(1, 8, 0));
        s.character.gold = 1000;
        engine.camp(s, at(1, 9, 0), new Outcome());
        engine.catchUp(s, List.of(), List.of(), at(7, 9, 0));
        assertEquals(null, s.campSince); // broke after 5 nights
        assertEquals(1000 - 50, s.character.gold);
        assertTrue(engine.camp(s, at(7, 10, 0), new Outcome()).contains("5 days this month"));
        State poor = newGame(at(1, 8, 0));
        poor.character.gold = 5;
        engine.camp(poor, at(1, 9, 0), new Outcome());
        engine.catchUp(poor, List.of(), List.of(), at(2, 9, 0));
        assertEquals(null, poor.campSince);
    }

    // ------------------------------------------------------------------ blessings and Werdna

    @Test
    void blessingsAddLuckUpToThree() {
        State s = newGame(at(1, 8, 0));
        int luck = s.character.luck(config);
        for (String f : List.of("Elif", "Can", "Deniz")) assertTrue(engine.bless(s, f, at(1, 9, 0), new Outcome()).contains(f));
        assertEquals(luck + 6, s.character.luck(config));
        assertEquals("", engine.bless(s, "Ece", at(1, 9, 5), new Outcome()));
        engine.refreshEffects(s, at(2, 10, 0));
        assertEquals(luck, s.character.luck(config));
    }

    @Test
    void slayingWerdnaPrintsTheAmulet() {
        State s = newGame(at(1, 8, 0));
        Instant defense = ZonedDateTime.of(2027, 6, 1, 10, 0, 0, 0, IST).toInstant();
        List<DungeonEvent> cal = List.of(new DungeonEvent("w", "Graduation defense !!", "Exam", defense, false, null,
                at(1, 7, 0), at(1, 7, 0), false));
        engine.catchUp(s, List.of(), cal, at(1, 9, 0));
        s.monsters.get("w").hp = 3;
        s.monsters.get("w").pinned = true;
        Outcome o = engine.catchUp(s, List.of(quest("q", at(1, 10, 0), "defense slides")), cal, at(1, 11, 0));
        assertTrue(o.prints.stream().anyMatch(p -> p.type().equals("amulet")));
        assertTrue(s.character.titles.contains("Werdna-slayer"));
    }

    @Test
    void mapAndBestiaryListWhatTheyShould() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(9, 10, 0))), List.of(task("u", null, false)), at(1, 9, 0));
        engine.catchUp(s, List.of(), List.of(event("e", "Ogre", at(9, 10, 0))), List.of(task("u", null, false)), at(16, 9, 0));
        Map<String, Object> map = engine.map(s, at(16, 10, 0));
        assertEquals(1, ((List<?>) map.get("zombies")).size());
        assertEquals(1, ((List<?>) engine.bestiary(s).get("struck")).size()); // the Ogre arrived on the 9th
    }
}
