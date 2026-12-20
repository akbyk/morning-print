package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.MonsterStatus;
import io.github.akbyk.morningprint.game.engine.Model.State;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The spec's acceptance checks for the rules, plus the basics of Phase 1. */
class GameEngineTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private final GameConfig config = new GameConfig();
    private final GameEngine engine = new GameEngine(config);

    private static Instant at(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant();
    }

    private State newGame(Instant created) {
        State s = new State();
        s.projectRules.put("school", Stat.IQ);
        s.projectRules.put("daily quests", Stat.PIETY);
        s.projectRules.put("career", Stat.CHA);
        s.keywordRules.put("gym", Stat.VITALITY);
        s.keywordRules.put("ders", Stat.IQ);
        Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
        alloc.put(Stat.IQ, 4);
        alloc.put(Stat.VITALITY, 4);
        engine.createCharacter(s, "Alaz", alloc, 8, Model.Mode.SOFTCORE, created, 1, new Outcome());
        engine.catchUp(s, List.of(), List.of(), created);
        return s;
    }

    private static Completion quest(String id, String title, Instant when, int apiPriority, LocalDate due) {
        return new Completion(id, due == null ? "" : due.toString(), when, title, "School", List.of(),
                Priority.fromApi(apiPriority), false, due, false);
    }

    private static Completion daily(String id, String title, Instant when, LocalDate due) {
        return new Completion(id, due.toString(), when, title, "Daily Quests", List.of(), Priority.P4, true, due, false);
    }

    private static DungeonEvent exam(String id, String title, Instant start, Instant created) {
        return new DungeonEvent(id, title, "Exam", start, false, null, created, created, false);
    }

    @Test
    void apiPriorityFourIsP1() {
        assertEquals(Priority.P1, Priority.fromApi(4));
        assertEquals(Priority.P4, Priority.fromApi(1));
    }

    @Test
    void sameCompletionSeenTwiceIsCreditedOnce() {
        State s = newGame(at(1, 8, 0));
        Completion c = quest("t1", "Read chapter 3", at(1, 10, 0), 1, null);
        engine.catchUp(s, List.of(c), List.of(), at(1, 13, 0));
        int xp = s.character.xp;
        engine.catchUp(s, List.of(c, c), List.of(), at(1, 18, 0));
        assertEquals(xp, s.character.xp);
        assertEquals(15, xp);
    }

    @Test
    void recompletingTheSameOccurrenceNeverPaysTwice() {
        State s = newGame(at(1, 8, 0));
        LocalDate due = LocalDate.of(2026, 12, 3);
        Completion first = quest("t1", "Homework", at(1, 10, 0), 2, due);
        Completion again = quest("t1", "Homework", at(1, 11, 0), 2, due); // uncompleted and completed again
        engine.catchUp(s, List.of(first, again), List.of(), at(1, 13, 0));
        assertEquals(1, s.creditedKeys.size());
    }

    @Test
    void threeDaysInOneWakeEqualThreeDailyWakes() {
        List<Completion> completions = new ArrayList<>();
        for (int d = 2; d <= 4; d++) {
            for (int i = 0; i < 6; i++) {
                completions.add(daily("d" + i, "Daily " + i, at(d, 9 + i, 0), LocalDate.of(2026, 12, d)));
            }
            completions.add(quest("q" + d, "Ders çalış", at(d, 20, 0), 3, LocalDate.of(2026, 12, d + 1)));
        }
        List<DungeonEvent> cal = List.of(exam("e1", "Algo Midterm", at(6, 10, 0), at(1, 9, 0)));

        State once = newGame(at(1, 8, 0));
        engine.catchUp(once, completions, cal, at(5, 9, 0));

        State daily = newGame(at(1, 8, 0));
        for (int d = 2; d <= 5; d++) engine.catchUp(daily, completions, cal, at(d, 9, 0));

        assertEquals(daily.character.xp, once.character.xp);
        assertEquals(daily.character.gold, once.character.gold);
        assertEquals(daily.character.hp, once.character.hp);
        assertEquals(daily.murphyKillCount, once.murphyKillCount);
        assertEquals(daily.monsters.get("e1").hp, once.monsters.get("e1").hp);
        assertEquals(3, once.murphyKillCount);
    }

    @Test
    void completionOneMinuteBeforeArrivalHitsOneMinuteAfterDoesNot() {
        State before = newGame(at(1, 8, 0));
        List<DungeonEvent> cal = List.of(exam("e1", "Final", at(5, 10, 0), at(1, 9, 0)));
        engine.catchUp(before, List.of(quest("t1", "Study", at(5, 9, 59), 1, null)), cal, at(5, 12, 0));
        Monster m1 = before.monsters.get("e1");
        assertEquals(30 - 2, m1.hp); // P4 base 1, I.Q. vs Exam: x2
        assertEquals(MonsterStatus.STRUCK, m1.status);

        State after = newGame(at(1, 8, 0));
        engine.catchUp(after, List.of(quest("t1", "Study", at(5, 10, 1), 1, null)), cal, at(5, 12, 0));
        assertEquals(30, after.monsters.get("e1").hp);
    }

    @Test
    void monsterSpawnsUnseenAndFirstHitIdentifiesIt() {
        State s = newGame(at(1, 8, 0));
        List<DungeonEvent> cal = List.of(exam("e1", "Embedded Final!", at(20, 10, 0), at(1, 9, 0)));
        Outcome o = engine.catchUp(s, List.of(), cal, at(1, 12, 0));
        Monster m = s.monsters.get("e1");
        assertEquals(MonsterStatus.UNSEEN, m.status); // Dragon: spawns 21 days early, so at once
        assertEquals(80, m.maxHp);
        assertTrue(o.prints.stream().anyMatch(p -> p.type().equals("spawn")));
        engine.catchUp(s, List.of(quest("t1", "Embedded notes", at(1, 13, 0), 4, null)), cal, at(1, 14, 0));
        assertNotNull(m.identifiedAt);
        assertEquals("Lich of Embedded Final", Bestiary.name(m));
        assertEquals(80 - 8, m.hp); // P1 base 4, I.Q. weakness x2
    }

    @Test
    void ogreWaitsUntilTenDaysBeforeArrival() {
        State s = newGame(at(1, 8, 0));
        List<DungeonEvent> cal = List.of(exam("e1", "Quiz", at(20, 10, 0), at(1, 9, 0)));
        engine.catchUp(s, List.of(), cal, at(1, 12, 0));
        assertEquals(MonsterStatus.PENDING, s.monsters.get("e1").status);
        engine.catchUp(s, List.of(), cal, at(10, 12, 0));
        assertEquals(MonsterStatus.UNSEEN, s.monsters.get("e1").status);
    }

    @Test
    void movingAnEventKeepsTheMonstersHp() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(quest("t1", "Study", at(2, 9, 0), 4, null)),
                List.of(exam("e1", "Final", at(8, 10, 0), at(1, 9, 0))), at(2, 10, 0));
        int hp = s.monsters.get("e1").hp;
        engine.catchUp(s, List.of(), List.of(exam("e1", "Final", at(9, 10, 0), at(1, 9, 0))), at(3, 10, 0));
        assertEquals(hp, s.monsters.get("e1").hp);
        assertEquals(1, s.monsters.get("e1").moveCount);
    }

    @Test
    void killingAMonsterPaysAndArrivalOfAliveMonsterHurts() {
        State s = newGame(at(1, 8, 0));
        List<DungeonEvent> cal = List.of(
                new DungeonEvent("e1", "Coffee chat", "Gathering", at(3, 10, 0), false, null, at(1, 9, 0), at(1, 9, 0), false));
        List<Completion> many = new ArrayList<>();
        for (int i = 0; i < 8; i++) many.add(quest("c" + i, "Call mentor " + i, at(2, 9, i), 4, null));
        s.keywordRules.put("call", Stat.CHA);
        engine.catchUp(s, many, cal, at(2, 12, 0));
        Monster m = s.monsters.get("e1");
        assertEquals(MonsterStatus.SLAIN, m.status); // 8 x (4 x2 CHA weakness) >= 30
        assertTrue(s.character.xp >= 150);

        State t = newGame(at(1, 8, 0));
        int hp = t.character.hp;
        engine.catchUp(t, List.of(), cal, at(3, 12, 0));
        assertEquals(hp - 30 <= 0 ? 0 : hp - 30, t.character.hp);
    }

    @Test
    void innRestLevelsUpOnceAndHeals() {
        State s = newGame(at(1, 8, 0));
        s.character.xp = 1300; // enough for level 2 and 3, but only one level per rest
        s.character.hp = 5;
        s.character.gold = 200; // Merchant room (150g) heals 75%, enough for 17 missing of 22
        engine.catchUp(s, List.of(daily("inn", "Rest at the Inn", at(6, 20, 0), LocalDate.of(2026, 12, 6))),
                List.of(), at(6, 21, 0));
        assertEquals(2, s.character.level);
        assertEquals(s.character.maxHp(config), s.character.hp);
    }

    @Test
    void stats3to18AndMageNeedsIq() {
        State s = new State();
        Map<Stat, Integer> lowIq = new EnumMap<>(Stat.class);
        lowIq.put(Stat.STRENGTH, 8);
        assertThrows(IllegalArgumentException.class,
                () -> engine.createCharacter(s, "X", lowIq, 8, Model.Mode.HARDCORE, at(1, 8, 0), 1, new Outcome()));
    }

    @Test
    void murphysGhostFallsWhenTheDailyGoalIsMet() {
        State s = newGame(at(1, 8, 0));
        List<Completion> four = new ArrayList<>();
        for (int i = 0; i < 4; i++) four.add(daily("d" + i, "x", at(2, 9 + i, 0), LocalDate.of(2026, 12, 2)));
        engine.catchUp(s, four, List.of(), at(3, 9, 0));
        assertEquals(0, s.murphyKillCount);
        assertFalse(s.murphyKills.contains(LocalDate.of(2026, 12, 2)));
    }

    @Test
    void levelCostsMatchTheSpecTable() {
        assertEquals(500, config.xpToReach(2));
        assertEquals(700, config.xpToReach(3));
        assertEquals(1372, config.xpToReach(5));
        assertEquals(24577, config.totalXpFor(10));
        assertEquals(18, config.maxHp(1, 12));
    }

    private static DungeonEvent cancelled(String id, Instant start, Instant created, Instant deleted) {
        return new DungeonEvent(id, "Final", "Exam", start, false, null, created, deleted, true);
    }

    @Test
    void deletingASpawnedEventIsAFleeAttempt() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(exam("e1", "Final", at(8, 10, 0), at(1, 9, 0))), at(1, 12, 0));
        assertEquals(MonsterStatus.UNSEEN, s.monsters.get("e1").status);
        int hp = s.character.hp;
        Outcome o = engine.catchUp(s, List.of(), List.of(cancelled("e1", at(8, 10, 0), at(1, 9, 0), at(2, 9, 0))), at(2, 12, 0));
        MonsterStatus st = s.monsters.get("e1").status;
        assertTrue(st == MonsterStatus.FLED || st == MonsterStatus.STRUCK);
        if (st == MonsterStatus.STRUCK) assertEquals(Math.max(0, hp - 30), Math.max(0, s.character.hp));
        assertTrue(o.events.stream().anyMatch(e -> e.type().equals("fled") || e.type().equals("flee_failed")));
    }

    @Test
    void deletingAnEventBeforeItSpawnsIsSilent() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(exam("e1", "Quiz", at(28, 10, 0), at(1, 9, 0))), at(1, 12, 0));
        Outcome o = engine.catchUp(s, List.of(), List.of(), at(2, 12, 0));
        assertEquals(MonsterStatus.GONE, s.monsters.get("e1").status);
        assertTrue(o.digest.isEmpty());
    }

    @Test
    void thirdLaterMoveTriggersAFleeRoll() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(exam("e1", "Final", at(8, 10, 0), at(1, 9, 0))), at(1, 12, 0));
        for (int d = 2; d <= 4; d++) {
            DungeonEvent moved = new DungeonEvent("e1", "Final", "Exam", at(8 + d, 10, 0), false, null, at(1, 9, 0), at(d, 9, 0), false);
            Outcome o = engine.catchUp(s, List.of(), List.of(moved), at(d, 12, 0));
            boolean rolled = o.events.stream().anyMatch(e -> e.type().equals("fled") || e.type().equals("flee_failed"));
            assertEquals(d == 4, rolled);
        }
    }

    @Test
    void anEventLoggedAfterItHappenedNeverStrikes() {
        State s = newGame(at(1, 8, 0));
        int hp = s.character.hp;
        engine.catchUp(s, List.of(), List.of(exam("e1", "Meeting", at(2, 10, 0), at(2, 15, 0))), at(2, 16, 0));
        assertTrue(s.monsters.isEmpty());
        assertEquals(hp, s.character.hp);
    }

    @Test
    void movingAnEventAfterItsArrivalDoesNotDodgeIt() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(exam("e1", "Final", at(3, 10, 0), at(1, 9, 0))), at(1, 12, 0));
        DungeonEvent movedLate = new DungeonEvent("e1", "Final", "Exam", at(9, 10, 0), false, null, at(1, 9, 0), at(3, 11, 0), false);
        engine.catchUp(s, List.of(), List.of(movedLate), at(3, 13, 0));
        assertEquals(MonsterStatus.STRUCK, s.monsters.get("e1").status);
    }

    @Test
    void noCalendarKeepsExistingMonsters() {
        State s = newGame(at(1, 8, 0));
        engine.catchUp(s, List.of(), List.of(exam("e1", "Final", at(8, 10, 0), at(1, 9, 0))), at(1, 12, 0));
        engine.catchUp(s, List.of(), null, at(2, 12, 0));
        assertEquals(MonsterStatus.UNSEEN, s.monsters.get("e1").status);
    }

    @Test
    void shortKeywordsMatchWholeWordsOnly() {
        assertTrue(GameEngine.matchesKeyword("annemi ara", "ara"));
        assertFalse(GameEngine.matchesKeyword("araştırma yap", "ara"));
        assertTrue(GameEngine.matchesKeyword("studying graphs", "study"));
        assertFalse(GameEngine.matchesKeyword("runtime bug", "run"));
        assertTrue(GameEngine.matchesKeyword("fix the bug", "bug"));
    }

    @Test
    void classificationOrderKeywordThenLabelThenProject() {
        State s = newGame(at(1, 8, 0));
        s.labelRules.put("embedded systems", Stat.IQ);
        Completion gym = new Completion("a", "", at(2, 9, 0), "Gym day", "School", List.of(), Priority.P4, false, null, false);
        Completion labeled = new Completion("b", "", at(2, 9, 0), "Read notes", "Career", List.of("Embedded Systems"), Priority.P4, false, null, false);
        Completion plain = new Completion("c", "", at(2, 9, 0), "Read notes", "Career", List.of(), Priority.P4, false, null, false);
        Completion inbox = new Completion("d", "", at(2, 9, 0), "Something", "Inbox", List.of(), Priority.P4, false, null, false);
        assertEquals(Stat.VITALITY, engine.classify(s, gym));
        assertEquals(Stat.IQ, engine.classify(s, labeled));
        assertEquals(Stat.CHA, engine.classify(s, plain));
        assertEquals(Stat.STRENGTH, engine.classify(s, inbox));
    }

    @Test
    void werdnaTakesSplashFromIqTasksButIsNeverTheDefaultTarget() {
        State s = newGame(at(1, 8, 0));
        List<DungeonEvent> cal = List.of(
                new DungeonEvent("w", "Graduation defense !!", "Exam", ZonedDateTime.of(2027, 6, 1, 10, 0, 0, 0, IST).toInstant(),
                        false, null, at(1, 9, 0), at(1, 9, 0), false));
        engine.catchUp(s, List.of(quest("t1", "Ders çalış", at(1, 13, 0), 1, null)), cal, at(1, 14, 0));
        Monster w = s.monsters.get("w");
        assertEquals(Model.Size.WERDNA, w.size);
        assertEquals(299, w.hp);
        engine.catchUp(s, List.of(new Completion("t2", "", at(1, 15, 0), "Laundry", "Inbox", List.of(), Priority.P1, false, null, false)),
                cal, at(1, 16, 0)); // STRENGTH: no splash, and Werdna is never the default target
        assertEquals(299, w.hp);
    }

    @Test
    void farmingCapHalvesPayAfterFortyADay() {
        State s = newGame(at(1, 8, 0));
        List<Completion> many = new ArrayList<>();
        for (int i = 0; i < 41; i++) many.add(daily("d" + i, "x", at(2, 9, i), LocalDate.of(2026, 12, 2)));
        engine.catchUp(s, many, List.of(), at(2, 12, 0));
        assertEquals(40 * 5 + 2, s.character.xp);
    }

    @Test
    void roomCapKeepsTheInnCheap() {
        State s = newGame(at(1, 8, 0));
        s.character.gold = 500;
        s.character.hp = 2;
        s.roomCap = "Economy";
        engine.catchUp(s, List.of(daily("inn", "Rest at the Inn", at(6, 20, 0), LocalDate.of(2026, 12, 6))), List.of(), at(6, 21, 0));
        assertEquals(500 + 1 - 50, s.character.gold); // +1g for the daily, -50g for Economy (not the Royal Suite)
        assertEquals(2 + 9, s.character.hp);           // Economy heals 50% of 18
    }
}
