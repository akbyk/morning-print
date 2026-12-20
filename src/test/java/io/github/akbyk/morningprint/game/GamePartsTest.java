package io.github.akbyk.morningprint.game;

import io.github.akbyk.morningprint.game.engine.Cards;
import io.github.akbyk.morningprint.game.engine.GameConfig;
import io.github.akbyk.morningprint.game.engine.GameEngine;
import io.github.akbyk.morningprint.game.engine.Model;
import io.github.akbyk.morningprint.game.engine.Model.Completion;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import io.github.akbyk.morningprint.game.engine.Outcome;
import io.github.akbyk.morningprint.game.engine.Priority;
import io.github.akbyk.morningprint.game.engine.Stat;
import io.github.akbyk.morningprint.game.print.GameSlips;
import io.github.akbyk.morningprint.game.print.MqttPublisher;
import io.github.akbyk.morningprint.game.print.PrintOutbox;
import io.github.akbyk.morningprint.game.print.QuietHours;
import io.github.akbyk.morningprint.game.print.TextSlip;
import io.github.akbyk.morningprint.game.source.Mappers;
import io.github.akbyk.morningprint.game.source.ServiceAccount;
import io.github.akbyk.morningprint.game.store.DatabaseUrl;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Everything around the engine that can be checked without a network or a database. */
class GamePartsTest {

    private static final ZoneId IST = ZoneId.of("Europe/Istanbul");

    private static Instant at(int day, int hour, int minute) {
        return ZonedDateTime.of(2026, 12, day, hour, minute, 0, 0, IST).toInstant();
    }

    @Test
    void jsonRoundTrip() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("text", "Gö \"quoted\"\nline");
        m.put("n", 42);
        m.put("list", List.of(1, "two", true));
        m.put("none", null);
        Json.Node back = Json.parse(Json.write(m));
        assertEquals("Gö \"quoted\"\nline", back.get("text").text());
        assertEquals(Long.valueOf(42), back.get("n").asLong());
        assertEquals("two", back.get("list").at(1).text());
        assertTrue(back.get("none").isNull());
        assertTrue(back.get("missing").get("deeper").isNull());
        assertEquals("ü", Json.parse("{\"a\":\"\\u00fc\"}").get("a").text());
    }

    @Test
    void jobsMadeInQuietHoursWaitForEight() {
        QuietHours q = new QuietHours(LocalTime.of(23, 0), LocalTime.of(8, 0), IST);
        assertEquals(at(21, 8, 0), q.releaseAfter(at(20, 23, 30)));
        assertEquals(at(21, 8, 0), q.releaseAfter(at(21, 2, 0)));
        assertEquals(at(20, 22, 0), q.releaseAfter(at(20, 22, 0)));
        assertTrue(q.isQuiet(at(21, 7, 59)));
        assertFalse(q.isQuiet(at(21, 8, 0)));
        // A 23:30 job is not released at a 07:59 wake, but is at the 08:00 one.
        Instant release = q.releaseAfter(at(20, 23, 30));
        assertTrue(release.isAfter(at(21, 7, 59)));
        assertFalse(release.isAfter(at(21, 8, 0)));
    }

    @Test
    void neonUrlBecomesJdbc() {
        DatabaseUrl u = DatabaseUrl.parse(
                "postgresql://alaz:p%40ss@ep-cool-1234.eu-central-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require",
                null, null);
        assertEquals("jdbc:postgresql://ep-cool-1234.eu-central-1.aws.neon.tech/neondb?sslmode=require", u.jdbcUrl());
        assertEquals("alaz", u.username());
        assertEquals("p@ss", u.password());
        assertEquals("jdbc:postgresql://h/db", DatabaseUrl.parse("jdbc:postgresql://h/db", "u", "p").jdbcUrl());
    }

    @Test
    void serviceAccountSignsAVerifiableJwt() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        String pem = "-----BEGIN PRIVATE KEY-----\n"
                + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(kp.getPrivate().getEncoded())
                + "\n-----END PRIVATE KEY-----\n";
        String json = Json.write(Map.of("type", "service_account", "client_email", "pg@x.iam.gserviceaccount.com",
                "private_key", pem, "token_uri", "https://oauth2.googleapis.com/token"));
        for (String given : List.of(json, Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)))) {
            ServiceAccount sa = ServiceAccount.parse(given);
            String jwt = sa.assertion("scope-x", Instant.ofEpochSecond(1_800_000_000L));
            String[] parts = jwt.split("\\.");
            assertEquals(3, parts.length);
            Json.Node claims = Json.parse(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            assertEquals("pg@x.iam.gserviceaccount.com", claims.get("iss").text());
            assertEquals(Long.valueOf(1_800_003_600L), claims.get("exp").asLong());
            Signature v = Signature.getInstance("SHA256withRSA");
            v.initVerify(kp.getPublic());
            v.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            assertTrue(v.verify(Base64.getUrlDecoder().decode(parts[2])));
        }
    }

    /** Shaped like real activity-log records (snake_case API fields). */
    private static final String ACTIVITY = """
            {"results":[
             {"id":"1","object_type":"item","object_id":"rec1","event_type":"completed","event_date":"2026-12-20T19:38:52.949Z",
              "parent_project_id":"pDaily","initiator_id":"61803546",
              "extra_data":{"content":"Tidy up (10 minutes)","completed_due_date":"2026-12-20T20:59:59.000000Z",
                            "completed_due_date_local":"2026-12-20T23:59:59","is_recurring":true,"priority":"p4"}},
             {"id":"2","object_type":"item","object_id":"q1","event_type":"completed","event_date":"2026-12-20T09:00:00Z",
              "parent_project_id":"pSchool","initiator_id":"61803546",
              "extra_data":{"content":"Embedded lab report","due_date":"2026-12-21T20:59:59Z","is_recurring":false,"priority":4}},
             {"id":"3","object_type":"item","object_id":"q2","event_type":"completed","event_date":"2026-12-20T10:00:00Z",
              "parent_project_id":"pInbox","initiator_id":"999",
              "extra_data":{"content":"Someone else's task"}},
             {"id":"4","object_type":"item","object_id":"q3","event_type":"completed","event_date":"2026-12-20T11:00:00Z",
              "parent_project_id":"pInbox","initiator_id":"61803546","extra_data":{"content":"Undated thing"}}
            ],"next_cursor":null}""";

    @Test
    void activityLogBecomesCompletions() {
        List<Json.Node> events = Json.parse(ACTIVITY).get("results").list();
        List<Json.Node> tasks = Json.parse("""
                [{"id":"q1","labels":["Embedded Systems"],"priority":4,"project_id":"pSchool"},
                 {"id":"sub","parent_id":"q1","content":"part 1"}]""").list();
        Map<String, String> projects = Map.of("pDaily", "Daily Quests", "pSchool", "School", "pInbox", "Inbox");
        List<Completion> cs = Mappers.completions(events, tasks, projects, "61803546", IST);
        assertEquals(3, cs.size());

        Completion daily = cs.get(0);
        assertEquals("rec1|2026-12-20T23:59:59", daily.key());
        assertTrue(daily.recurring());
        assertEquals(LocalDate.of(2026, 12, 20), daily.dueDate());
        assertEquals(Priority.P4, daily.priority());
        assertEquals("Daily Quests", daily.projectName());

        Completion quest = cs.get(1);
        assertEquals(Priority.P1, quest.priority()); // API 4 = p1
        assertEquals(LocalDate.of(2026, 12, 21), quest.dueDate());
        assertEquals(List.of("Embedded Systems"), quest.labels());
        assertTrue(quest.chainParent());

        Completion undated = cs.get(2);
        assertEquals("q3|", undated.key());
        assertNull(undated.dueDate());
    }

    @Test
    void calendarEventsBecomeDungeonEvents() {
        Map<String, String> labels = Mappers.labels(Json.parse("""
                {"id":"dungeon","labelProperties":{"eventLabels":[
                  {"id":"L1","name":"Exam","backgroundColor":"#f00"},{"id":"L2","name":"Deadline"}]}}"""));
        List<DungeonEvent> evs = Mappers.events(Json.parse("""
                {"items":[
                 {"id":"a","status":"confirmed","summary":"Algo Midterm!","start":{"dateTime":"2027-01-08T10:00:00+03:00"},
                  "created":"2026-12-01T09:00:00.000Z","updated":"2026-12-02T09:00:00.000Z","eventLabelId":"L1"},
                 {"id":"b","status":"confirmed","summary":"Report due","start":{"date":"2027-01-10"},
                  "created":"2026-12-01T09:00:00Z","updated":"2026-12-01T09:00:00Z","eventLabelId":"L2"},
                 {"id":"c","status":"cancelled","updated":"2026-12-05T09:00:00Z"}
                ]}""").get("items").list(), labels);
        assertEquals(3, evs.size());
        assertEquals("Exam", evs.get(0).labelName());
        assertEquals(Instant.parse("2027-01-08T07:00:00Z"), evs.get(0).start());
        assertTrue(evs.get(1).allDay());
        assertEquals(LocalDate.of(2027, 1, 10), evs.get(1).allDayDate());
        assertTrue(evs.get(2).cancelled());
    }

    @Test
    void everySlipLineFitsFortyEightColumns() {
        GameConfig c = new GameConfig();
        GameEngine e = new GameEngine(c);
        Model.State s = new Model.State();
        s.projectRules.put("school", Stat.IQ);
        Map<Stat, Integer> alloc = new EnumMap<>(Stat.class);
        alloc.put(Stat.IQ, 10);
        alloc.put(Stat.VITALITY, 8);
        List<Outcome.Print> prints = new ArrayList<>();
        Outcome o = new Outcome();
        e.createCharacter(s, "Alazzzzzzzzzzzzz", alloc, 18, Model.Mode.HARDCORE, at(1, 5, 0), 1, o);
        prints.addAll(o.prints);
        e.catchUp(s, List.of(), List.of(), at(1, 5, 0));
        String longTitle = "A very very long exam title that goes on and on Türkçe ğüşiöç";
        List<DungeonEvent> cal = List.of(
                new DungeonEvent("x", longTitle + " !", "Exam", at(20, 10, 0), false, null, at(1, 5, 30), at(1, 5, 30), false),
                new DungeonEvent("y", "Arrives soon", null, at(2, 10, 0), false, null, at(1, 5, 30), at(1, 5, 30), false));
        List<Completion> cs = new ArrayList<>();
        s.character.hp = 100; // survive the strike from "y" so the rest of the story can happen
        for (int i = 0; i < 11; i++) { // 11 × 8 damage slays the 80 HP Dragon
            cs.add(new Completion("t" + i, "", at(1, 6 + i, 0), longTitle + " " + longTitle, "School", List.of(),
                    Priority.P1, false, null, false));
        }
        prints.addAll(e.catchUp(s, cs, cal, at(1, 18, 0)).prints);
        prints.addAll(e.catchUp(s, List.of(), cal, at(3, 9, 0)).prints); // "y" arrives and strikes
        s.character.xp = 5000;
        prints.addAll(e.catchUp(s, List.of(new Completion("inn", "2026-12-06", at(6, 20, 0), "Rest at the Inn",
                "Daily Quests", List.of(), Priority.P4, true, LocalDate.of(2026, 12, 6), false)), cal, at(6, 21, 0)).prints);
        prints.add(new Outcome.Print("sheet", Cards.sheet(s, c, at(6, 22, 0)), at(6, 22, 0)));
        s.character.hp = 1;
        prints.addAll(e.catchUp(s, List.of(), List.of(
                new DungeonEvent("z", "Final boss", "Exam", at(7, 10, 0), false, null, at(6, 22, 0), at(6, 22, 0), false)),
                at(7, 12, 0)).prints); // strike and death
        Map<String, Object> murphy = Cards.hero(s.character, c);
        murphy.put("kills", 25);
        murphy.put("story", "Kill #25.");
        prints.add(new Outcome.Print("murphy", murphy, at(7, 0, 0)));

        // Phase 2: loot, Boltac's, the Temple, decay, the Hall.
        Model.State p2 = new Model.State();
        GameConfig c2 = new GameConfig();
        c2.trapChance = 1;
        c2.curseChance = 0;
        GameEngine e2 = new GameEngine(c2);
        Map<Stat, Integer> a2 = new EnumMap<>(Stat.class);
        a2.put(Stat.IQ, 8);
        e2.createCharacter(p2, "Bilge the Unbearably Long", a2, 8, Model.Mode.HARDCORE, at(1, 5, 0), 2, new Outcome());
        p2.character.hp = 500;
        for (Model.Rarity r : Model.Rarity.values()) {
            p2.wishlist.add(new Model.WishItem(r.ordinal() + 1, "A very long reward name for rarity " + r + " ğüşiöç", r));
        }
        e2.catchUp(p2, List.of(), List.of(), at(1, 5, 0));
        List<Completion> hits = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            hits.add(new Completion("k" + i, "", at(1, 6 + i, 0), "Hit " + i, "Inbox", List.of(), Priority.P1, false, null, false));
        }
        prints.addAll(e2.catchUp(p2, hits, List.of(new DungeonEvent("m", "Chest bearer", null, at(9, 10, 0), false, null,
                at(1, 5, 30), at(1, 5, 30), false)), at(1, 20, 0)).prints);
        Outcome o2 = new Outcome();
        p2.character.gold = 10_000;
        for (Model.Item it : List.copyOf(p2.inventory)) {
            e2.identify(p2, it.id, at(2, 9, 0), o2);
            e2.use(p2, it.id, at(2, 9, 5), o2);
        }
        p2.inventory.add(cursedItem());
        e2.identify(p2, 999, at(2, 9, 10), o2);
        p2.character.status = Model.Status.DEAD;
        c2.resurrectMin = 1;
        c2.resurrectMax = 1;
        e2.temple(p2, at(2, 10, 0), o2);
        p2.character.status = Model.Status.DEAD;
        p2.character.statusSince = at(2, 10, 0);
        prints.addAll(e2.catchUp(p2, List.of(), List.of(), at(17, 9, 0)).prints); // ashes
        prints.addAll(e2.catchUp(p2, List.of(), List.of(), at(31, 9, 0)).prints); // tombstone
        prints.addAll(o2.prints);
        Map<String, Object> hall = new java.util.HashMap<>();
        hall.put("fallen", List.of(Cards.hero(p2.character, c2)));
        prints.add(new Outcome.Print("hall", hall, at(31, 10, 0)));

        // Phase 3: scrolls, the map, the bestiary, the amulet.
        Model.State p3 = new Model.State();
        GameEngine e3 = new GameEngine(new GameConfig());
        Map<Stat, Integer> a3 = new EnumMap<>(Stat.class);
        a3.put(Stat.IQ, 8);
        Outcome o3 = new Outcome();
        e3.createCharacter(p3, "Cemre", a3, 8, Model.Mode.SOFTCORE, at(1, 5, 0), 3, o3);
        e3.catchUp(p3, List.of(), List.of(), at(1, 5, 0));
        p3.character.level = 9;
        p3.character.hp = 999;
        Instant defense = ZonedDateTime.of(2027, 6, 1, 10, 0, 0, 0, IST).toInstant();
        List<DungeonEvent> cal3 = List.of(
                new DungeonEvent("w", "Graduation defense: library community platform !!", "Exam", defense, false, null,
                        at(1, 5, 30), at(1, 5, 30), false),
                new DungeonEvent("o", "Some very long event title that keeps going forever", null, at(9, 10, 0), false, null,
                        at(1, 5, 30), at(1, 5, 30), false));
        e3.catchUp(p3, List.of(), cal3, List.of(new Model.TaskSnap("u", "An undated task nobody remembers anymore", "Inbox",
                null, false, Priority.P2, null, at(1, 5, 0), null)), at(1, 6, 0));
        e3.catchUp(p3, List.of(), cal3, null, at(17, 6, 0)); // "o" struck on the 9th; the task is a zombie now
        prints.addAll(e3.catchUp(p3, List.of(new Completion("inn", "2026-12-17", at(17, 20, 0), "Rest at the Inn", "Daily Quests",
                List.of(), Priority.P4, true, LocalDate.of(2026, 12, 17), false)), cal3, at(17, 21, 0)).prints);
        prints.add(new Outcome.Print("map", e3.map(p3, at(17, 22, 0)), at(17, 22, 0)));
        prints.add(new Outcome.Print("bestiary", e3.bestiary(p3), at(17, 22, 0)));
        p3.monsters.get("w").hp = 1;
        p3.monsters.get("w").pinned = true;
        prints.addAll(e3.catchUp(p3, List.of(new Completion("x", "", at(18, 9, 0), "slides", "Inbox", List.of(), Priority.P1,
                false, null, false)), cal3, at(18, 10, 0)).prints);

        java.util.Set<String> types = new java.util.TreeSet<>();
        GameSlips slips = new GameSlips(IST);
        for (Outcome.Print p : prints) {
            types.add(p.type());
            TextSlip t = slips.compose(p);
            for (TextSlip.Line l : t.lines()) {
                int limit = l.style() == TextSlip.Style.WIDE ? TextSlip.WIDE_COLS : TextSlip.COLS;
                assertTrue(l.text().length() <= limit, p.type() + ": " + l.text());
            }
            BufferedImage img = t.render();
            assertEquals(TextSlip.WIDTH, img.getWidth());
        }
        assertEquals(java.util.Set.of("amulet", "ashes", "bestiary", "character", "chest", "claim", "death", "hall", "identified",
                "item", "map", "murphy", "rest", "scroll", "sheet", "spawn", "strike", "temple", "tombstone", "trophy"), types);
    }

    private static Model.Item cursedItem() {
        Model.Item it = new Model.Item();
        it.id = 999;
        it.rarity = Model.Rarity.RARE;
        it.classLabel = "?RING";
        it.name = "Ring of Doubt";
        it.cursed = true;
        it.foundAt = at(1, 9, 0);
        it.source = "test";
        return it;
    }

    @Test
    void activeTasksBecomeASnapshotThatSurvivesStorage() {
        List<Json.Node> tasks = Json.parse("""
                [{"id":"a","content":"Lab report","project_id":"p","priority":4,"added_at":"2026-12-01T09:00:00Z",
                  "due":{"date":"2026-12-21","is_recurring":false}},
                 {"id":"b","content":"Shower","project_id":"p","priority":1,
                  "due":{"date":"2026-12-21T22:15:00","is_recurring":true}},
                 {"id":"c","content":"Someday","project_id":"p","priority":2,"due":null,"parent_id":"a"},
                 {"id":"d","content":"UTC time","project_id":"p","priority":1,"due":{"date":"2026-12-21T22:30:00Z"}}]""").list();
        List<Model.TaskSnap> snaps = Mappers.snapshots(tasks, Map.of("p", "School"), IST);
        assertEquals(4, snaps.size());
        assertEquals(Priority.P1, snaps.get(0).priority());
        assertEquals(LocalDate.of(2026, 12, 21), snaps.get(1).dueDate());
        assertTrue(snaps.get(1).recurring());
        assertNull(snaps.get(2).dueDate());
        assertEquals(LocalDate.of(2026, 12, 22), snaps.get(3).dueDate()); // 22:30 UTC is 01:30 in Istanbul
        List<Model.TaskSnap> back = io.github.akbyk.morningprint.game.store.GameStore.readSnapshot(
                io.github.akbyk.morningprint.game.store.GameStore.writeSnapshot(snaps));
        assertEquals(snaps, back);
    }

    @Test
    void batchedSlipsStackIntoOneImage() {
        BufferedImage a = new BufferedImage(576, 100, BufferedImage.TYPE_INT_RGB);
        BufferedImage b = new BufferedImage(576, 50, BufferedImage.TYPE_INT_RGB);
        assertEquals(100 + 36 + 50, PrintOutbox.stack(List.of(a, b)).getHeight());
        byte[] framed = MqttPublisher.frame("pg1-2", new byte[]{27, 64});
        assertEquals("PGJOB pg1-2\n", new String(framed, 0, 12, StandardCharsets.US_ASCII));
        assertEquals(14, framed.length);
    }

    @Test
    void brokerUrlAcceptsMqttsAndBareHosts() {
        assertEquals("ssl://b.emqxsl.com:8883", MqttPublisher.brokerUrl("mqtts://b.emqxsl.com:8883"));
        assertEquals("ssl://b.emqxsl.com:8883", MqttPublisher.brokerUrl(" ssl://b.emqxsl.com:8883 "));
        assertEquals("ssl://b.emqxsl.com:8883", MqttPublisher.brokerUrl("b.emqxsl.com"));
        assertEquals("ssl://b.emqxsl.com:8883", MqttPublisher.brokerUrl("mqtts://b.emqxsl.com/"));
    }
}
