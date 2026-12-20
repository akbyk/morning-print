package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Model.Item;
import io.github.akbyk.morningprint.game.engine.Model.ItemState;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.MonsterStatus;
import io.github.akbyk.morningprint.game.engine.Model.Rarity;
import io.github.akbyk.morningprint.game.engine.Model.State;
import io.github.akbyk.morningprint.game.engine.Model.Status;
import io.github.akbyk.morningprint.game.engine.Model.TaskSnap;
import io.github.akbyk.morningprint.game.engine.Model.WishItem;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 2: the backlog, death and the Temple, decay, loot, Boltac's and alignment. */
class Phase2Test {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");
    private final GameConfig config = new GameConfig();
    private final GameEngine engine = new GameEngine(config);

    private static Instant at(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant();
    }

    private static LocalDate d(int day) {
        return LocalDate.of(2026, 12, day);
    }

    /** VIT 11 → 16 max HP at level 1. */
    private State newGame(Instant created, Model.Mode mode) {
        State s = new State();
        s.projectRules.put("school", Stat.IQ);
        Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
        alloc.put(Stat.IQ, 5);
        alloc.put(Stat.VITALITY, 3);
        engine.createCharacter(s, "Alaz", alloc, 8, mode, created, 1, new Outcome());
        engine.catchUp(s, List.of(), List.of(), created);
        return s;
    }

    private static TaskSnap task(String id, LocalDate due, boolean recurring, Priority p) {
        return new TaskSnap(id, "Task " + id, "School", due, recurring, p, null, Instant.parse("2026-11-01T00:00:00Z"), null);
    }

    private static Completion done(String id, String occ, Instant when, boolean recurring, LocalDate due) {
        return new Completion(id, occ, when, "Task " + id, "School", List.of(), Priority.P4, recurring, due, false);
    }

    // ------------------------------------------------------------------ the backlog

    @Test
    void overdueDamageInOneTickNeverExceedsFortyPercent() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        List<TaskSnap> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) tasks.add(task("t" + i, d(1), false, Priority.P1)); // 30 raw damage
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));     // first snapshot
        Outcome o = engine.catchUp(s, List.of(), List.of(), tasks, at(2, 8, 0)); // tick for the 1st
        assertEquals(16 - 6, s.character.hp); // floor(16 × 0.4) = 6
        assertTrue(o.digest.stream().anyMatch(l -> l.text().contains("capped from 30")));
    }

    @Test
    void aMonsterArrivalIsNotCapped() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        engine.catchUp(s, List.of(), List.of(new DungeonEvent("e", "Quiz", "Exam", at(2, 10, 0), false, null,
                at(1, 9, 0), at(1, 9, 0), false)), at(2, 12, 0));
        assertEquals(Status.DEAD, s.character.status); // 30 damage against 16 HP
    }

    @Test
    void missedDailiesAndPrioritiesAddUp() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        s.character.hp = 100;
        List<TaskSnap> tasks = List.of(task("a", d(1), false, Priority.P4), task("b", d(1), false, Priority.P2),
                task("c", d(1), true, Priority.P4), task("later", d(5), false, Priority.P1), task("undated", null, false, Priority.P1));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));
        engine.catchUp(s, List.of(), List.of(), tasks, at(2, 8, 0));
        assertEquals(100 - 5, s.character.hp); // 1 + 2 + 2, capped at 6
    }

    @Test
    void finishingBeforeMidnightSparesYou() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        List<TaskSnap> tasks = List.of(task("a", d(1), false, Priority.P1), task("r", d(1), true, Priority.P4));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));
        engine.catchUp(s, List.of(done("a", "", at(1, 23, 0), false, d(1)), done("r", "2026-12-01", at(1, 23, 30), true, d(1))),
                List.of(), List.of(task("r", d(2), true, Priority.P4)), at(2, 8, 0));
        assertEquals(16, s.character.hp);
    }

    @Test
    void finishingAfterMidnightStillHurts() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        List<TaskSnap> tasks = List.of(task("a", d(1), false, Priority.P1));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));
        engine.catchUp(s, List.of(done("a", "", at(2, 1, 0), false, d(1))), List.of(), List.of(), at(2, 8, 0));
        assertEquals(16 - 3, s.character.hp);
    }

    @Test
    void oldOverdueTasksGetAGracePeriod() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        s.character.hp = 100;
        List<TaskSnap> tasks = List.of(task("old", d(1).minusDays(10), false, Priority.P4));
        engine.catchUp(s, List.of(), List.of(), tasks, at(1, 22, 0));
        for (int day = 2; day <= 4; day++) engine.catchUp(s, List.of(), List.of(), tasks, at(day, 8, 0));
        assertEquals(100, s.character.hp); // ticks for the 1st, 2nd, 3rd: grace
        engine.catchUp(s, List.of(), List.of(), tasks, at(5, 8, 0));
        assertEquals(99, s.character.hp);  // the 4th: grace is over
    }

    // ------------------------------------------------------------------ alignment

    @Test
    void aRecurringCompletionIsNotAReschedule() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        engine.catchUp(s, List.of(), List.of(), List.of(task("r", d(1), true, Priority.P4)), at(1, 12, 0));
        Outcome o = engine.catchUp(s, List.of(done("r", "2026-12-01", at(1, 13, 0), true, d(1))), List.of(),
                List.of(task("r", d(2), true, Priority.P4)), at(1, 18, 0));
        assertTrue(o.alignment.isEmpty());
        assertEquals(0, s.alignmentScore);
    }

    @Test
    void pushingADateLaterOrRemovingItCostsAlignment() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        engine.catchUp(s, List.of(), List.of(), List.of(task("q", d(1), false, Priority.P4), task("u", d(1), false, Priority.P4),
                task("e", d(5), false, Priority.P4)), at(1, 12, 0));
        Outcome o = engine.catchUp(s, List.of(), List.of(), List.of(task("q", d(3), false, Priority.P4), task("u", null, false, Priority.P4),
                task("e", d(2), false, Priority.P4)), at(1, 18, 0)); // moving earlier is fine
        assertEquals(2, o.alignment.size());
        assertEquals(-2, s.alignmentScore);
    }

    @Test
    void deletingAnOverdueTaskIsAbandoningItUnlessItsAZombie() {
        State s = newGame(at(10, 8, 0), Model.Mode.SOFTCORE);
        TaskSnap fresh = new TaskSnap("f", "Fresh", "School", d(8), false, Priority.P4, null, at(7, 9, 0), null);
        TaskSnap zombie = new TaskSnap("z", "Zombie", "School", d(1).minusDays(20), false, Priority.P4, null,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-10-01T00:00:00Z"));
        engine.catchUp(s, List.of(), List.of(), List.of(fresh), at(10, 12, 0));
        s.tasks.put("z", zombie); // the game has known it, untouched, since October
        engine.catchUp(s, List.of(), List.of(), List.of(), at(10, 18, 0));
        assertEquals(-1, s.alignmentScore);
    }

    @Test
    void onTimeQuestsAreGoodVeryLateOnesAreNot() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        engine.catchUp(s, List.of(done("a", "2026-12-02", at(1, 10, 0), false, d(2)),
                done("b", "2026-11-25", at(1, 11, 0), false, LocalDate.of(2026, 11, 25))), List.of(), at(1, 12, 0));
        assertEquals(1 - 2, s.alignmentScore);
    }

    @Test
    void evilAlignmentPaysMoreForKills() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        s.alignmentScore = -10;
        s.character.gold = 0;
        config.trapChance = 0;
        Monster m = killOgre(s);
        assertEquals(MonsterStatus.SLAIN, m.status);
        // 75 for the kill (60 × 1.25), plus the chest's 25 gold (empty wishlist), plus task gold
        assertTrue(s.character.gold >= 75 + 25, "gold " + s.character.gold);
    }

    // ------------------------------------------------------------------ death, decay, Temple

    @Test
    void theDeadTurnToAshesThenAreLost() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        s.character.xp = 1000;
        s.character.status = Status.DEAD;
        s.character.diedAt = at(1, 10, 0);
        s.character.statusSince = at(1, 10, 0);
        engine.catchUp(s, List.of(), List.of(), at(15, 9, 0));
        assertEquals(Status.DEAD, s.character.status);  // 13.5 days at the last midnight
        engine.catchUp(s, List.of(), List.of(), at(16, 9, 0));
        assertEquals(Status.ASHES, s.character.status); // ashes since midnight on the 16th
        Outcome o = engine.catchUp(s, List.of(), List.of(), at(30, 9, 0));
        assertEquals(Status.LOST, s.character.status);
        assertEquals(1, o.fallen.size());
        assertTrue(o.prints.stream().anyMatch(p -> p.type().equals("tombstone")));
        assertEquals(100, s.inheritedXp);

        Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
        alloc.put(Stat.IQ, 8);
        engine.createCharacter(s, "Alaz II", alloc, 8, Model.Mode.SOFTCORE, at(30, 10, 0), 2, new Outcome());
        assertEquals(100, s.character.xp);
        assertEquals(0, s.inheritedXp);
    }

    @Test
    void hardcoreHeroesLeaveNothing() {
        State s = newGame(at(1, 8, 0), Model.Mode.HARDCORE);
        s.character.xp = 1000;
        s.character.status = Status.ASHES;
        s.character.statusSince = at(1, 10, 0);
        engine.catchUp(s, List.of(), List.of(), at(16, 9, 0));
        assertEquals(Status.LOST, s.character.status);
        assertEquals(0, s.inheritedXp);
    }

    @Test
    void theTempleRaisesTheDeadOrTurnsThemToAshes() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        s.character.status = Status.DEAD;
        s.character.gold = 50;
        assertTrue(engine.temple(s, at(2, 9, 0), new Outcome()).contains("want 100"));
        s.character.gold = 1000;
        config.resurrectMin = 1.0;
        config.resurrectMax = 1.0;
        Outcome o = new Outcome();
        engine.temple(s, at(2, 9, 0), o);
        assertEquals(Status.ALIVE, s.character.status);
        assertEquals(1, s.character.hp);
        assertEquals(10, s.character.stat(Stat.VITALITY)); // 11 − 1
        assertEquals(900, s.character.gold);
        assertTrue(o.prints.stream().anyMatch(p -> p.type().equals("temple")));

        s.character.status = Status.DEAD;
        config.resurrectMin = 0;
        config.resurrectMax = 0;
        engine.temple(s, at(3, 9, 0), new Outcome());
        assertEquals(Status.ASHES, s.character.status);
        Outcome lost = new Outcome();
        engine.temple(s, at(4, 9, 0), lost); // 250 gold
        assertEquals(Status.LOST, s.character.status);
        assertEquals(1, lost.fallen.size());
    }

    // ------------------------------------------------------------------ loot and Boltac's

    private Monster killOgre(State s) {
        List<DungeonEvent> cal = List.of(new DungeonEvent("o", "Ogre fight", null, at(9, 10, 0), false, null,
                at(1, 9, 0), at(1, 9, 0), false));
        List<Completion> hits = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            hits.add(new Completion("h" + i, "", at(1, 10 + i, 0), "Ogre fight prep " + i, "Inbox", List.of(),
                    Priority.P1, false, null, false));
        }
        engine.catchUp(s, hits, cal, at(1, 20, 0));
        return s.monsters.get("o");
    }

    @Test
    void killsDropWishlistLootAndItCanBeIdentifiedAndClaimed() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        config.trapChance = 0;
        config.curseChance = 0;
        config.questDropChance = 0;
        for (Rarity r : Rarity.values()) s.wishlist.add(new WishItem(r.ordinal() + 1, "Treat " + r, r));
        killOgre(s);
        assertEquals(1, s.inventory.size());
        Item it = s.inventory.getFirst();
        assertEquals(ItemState.UNIDENTIFIED, it.state);
        assertTrue(it.classLabel.startsWith("?"));
        s.character.gold = 1000;
        Outcome o = new Outcome();
        engine.identify(s, it.id, at(2, 9, 0), o);
        assertEquals(ItemState.IDENTIFIED, it.state);
        assertEquals(1000 - config.identifyPrice.get(it.rarity.ordinal()), s.character.gold);
        engine.use(s, it.id, at(2, 9, 5), o);
        assertEquals(ItemState.USED, it.state);
        assertTrue(o.prints.stream().anyMatch(p -> p.type().equals("claim")));
    }

    @Test
    void cursedItemsCostLuckUntilTheTempleLiftsIt() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        config.trapChance = 0;
        config.curseChance = 1;
        config.questDropChance = 0;
        for (Rarity r : Rarity.values()) s.wishlist.add(new WishItem(r.ordinal() + 1, "Treat " + r, r));
        killOgre(s);
        Item it = s.inventory.getFirst();
        s.character.gold = 1000;
        int luck = s.character.luck(config);
        engine.identify(s, it.id, at(2, 9, 0), new Outcome());
        assertEquals(ItemState.CURSED, it.state);
        assertEquals(luck - 2, s.character.luck(config));
        engine.uncurse(s, at(2, 10, 0), new Outcome());
        assertEquals(luck, s.character.luck(config));
    }

    @Test
    void anEmptyWishlistDropsGold() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        config.trapChance = 0;
        config.questDropChance = 0;
        s.character.gold = 0;
        killOgre(s);
        assertTrue(s.inventory.isEmpty());
        int fromTasks = 8 * 6; // P1 quest gold
        int chest = s.character.gold - fromTasks - 60;
        assertTrue(config.goldInstead.contains(chest), "chest gold " + chest);
    }

    @Test
    void sellingIsSightUnseenAndBuyingHonorsCharisma() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        config.trapChance = 0;
        config.questDropChance = 0;
        s.wishlist.add(new WishItem(1, "Fancy coffee", Rarity.COMMON));
        config.rarityQuestOgre = new ArrayList<>(List.of(100, 0, 0, 0));
        killOgre(s);
        Item it = s.inventory.getFirst();
        int before = s.character.gold;
        engine.sell(s, it.id, at(2, 9, 0), new Outcome());
        assertEquals(before + 10, s.character.gold); // half of 20
        assertEquals(ItemState.SOLD, it.state);

        s.character.stats.put(Stat.CHA, 15);
        s.character.gold = 200;
        engine.buy(s, s.wishlist.getFirst(), at(2, 10, 0), new Outcome());
        assertEquals(200 - 90, s.character.gold); // 100 − 10%
        assertEquals(ItemState.IDENTIFIED, s.inventory.getLast().state);
    }

    @Test
    void alarmMonstersAreNotChasedAwayByTheCalendar() {
        State s = newGame(at(1, 8, 0), Model.Mode.SOFTCORE);
        Monster a = new Monster();
        a.id = 99;
        a.eventId = GameEngine.ALARM + "99";
        a.eventTitle = "the Alarm";
        a.type = Model.MonsterType.WANDERING;
        a.size = Model.Size.OGRE;
        a.maxHp = a.hp = 30;
        a.spawnAt = at(1, 9, 0);
        a.arriveAt = at(3, 9, 0);
        a.status = MonsterStatus.UNSEEN;
        s.monsters.put(a.eventId, a);
        engine.catchUp(s, List.of(), List.of(), at(1, 12, 0));
        assertEquals(MonsterStatus.UNSEEN, a.status);
        s.character.hp = 100;
        engine.catchUp(s, List.of(), List.of(), at(3, 12, 0));
        assertEquals(MonsterStatus.STRUCK, a.status);
    }

    @Test
    void trapsHappenAndAreReported() {
        int traps = 0;
        for (int k = 0; k < 12; k++) {
            GameConfig c = new GameConfig();
            c.trapChance = 1;
            c.trapAvoidPerAgility = 0;
            c.trapAvoidPerLuck = 0;
            c.questDropChance = 0;
            GameEngine e = new GameEngine(c);
            State s = new State();
            Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
            alloc.put(Stat.IQ, 8);
            e.createCharacter(s, "T" + k, alloc, 8, Model.Mode.SOFTCORE, at(1, 8, 0), k + 1, new Outcome());
            s.character.hp = 100;
            e.catchUp(s, List.of(), List.of(), at(1, 8, 0));
            List<Completion> hits = new ArrayList<>();
            for (int i = 0; i < 8; i++) hits.add(new Completion("h" + i, "", at(1, 10 + i, 0), "Prep " + i, "Inbox",
                    List.of(), Priority.P1, false, null, false));
            Outcome o = e.catchUp(s, hits, List.of(new DungeonEvent("o" + k, "Fight", null, at(9, 10, 0), false, null,
                    at(1, 9, 0), at(1, 9, 0), false)), at(1, 20, 0));
            Outcome.Print chest = o.prints.stream().filter(p -> p.type().equals("chest")).findFirst().orElse(null);
            assertNotNull(chest);
            assertNotNull(chest.data().get("trap"));
            traps++;
            if ("Alarm".equals(chest.data().get("trap"))) {
                assertTrue(s.monsters.keySet().stream().anyMatch(id -> id.startsWith(GameEngine.ALARM)));
            }
            assertFalse(s.character.hp > 100);
        }
        assertEquals(12, traps);
    }
}
