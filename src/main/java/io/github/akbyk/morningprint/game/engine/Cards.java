package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.Character;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.State;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Snapshots for printed slips. A slip shows the world as it was at that moment, so prints carry
 * copies of the values rather than references to objects that keep changing.
 */
public final class Cards {

    private Cards() {}

    public static Map<String, Object> hero(Character ch, GameConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("hero", ch.name);
        m.put("level", ch.level);
        m.put("hp", Math.max(0, ch.hp));
        m.put("maxHp", ch.maxHp(c));
        m.put("xp", ch.xp);
        m.put("xpNext", c.totalXpFor(ch.level + 1));
        m.put("gold", ch.gold);
        m.put("status", ch.status.name());
        m.put("mode", ch.mode.name());
        Map<String, Object> stats = new LinkedHashMap<>();
        for (Stat s : Stat.values()) stats.put(s.label, ch.stat(s));
        m.put("stats", stats);
        Map<String, Object> growth = new LinkedHashMap<>();
        for (Stat s : Stat.values()) {
            if (s.trainable()) growth.put(s.label, ch.statXpSinceRest.getOrDefault(s, 0) + "/" + c.statGrowthFactor * ch.stat(s));
        }
        m.put("growth", growth);
        m.put("kills", ch.totalKills);
        m.put("curses", ch.curses);
        m.put("titles", new ArrayList<>(ch.titles));
        if (ch.createdAt != null) m.put("since", ch.createdAt.toString());
        return m;
    }

    public static Map<String, Object> monster(Monster mo) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("monsterId", mo.id);
        m.put("name", Bestiary.shownName(mo));
        m.put("identified", mo.identified());
        m.put("arrive", mo.arriveAt.toString());
        m.put("sprite", sprite(mo));
        if (mo.identified()) {
            m.put("type", Bestiary.typeName(mo.type));
            m.put("size", Bestiary.sizeName(mo.size));
            m.put("hp", mo.hp);
            m.put("maxHp", mo.maxHp);
            m.put("weak", Bestiary.weaknesses(mo.type).stream().map(s -> s.label).toList());
            m.put("resists", Bestiary.resistances(mo.type).stream().map(s -> s.label).toList());
        }
        return m;
    }

    /** Which pixel-art sprite a monster prints with; unseen ones are just an eye in the dark. */
    public static String sprite(Monster mo) {
        if (!mo.identified()) return "eye";
        if (mo.size == Model.Size.WERDNA) return "wizard";
        return switch (mo.type) {
            case EXAM -> "skull";
            case INTERVIEW -> "mask";
            case DEADLINE -> "flame";
            case GATHERING -> "demon";
            case WANDERING -> "dragon";
        };
    }

    /** Living monsters, nearest first, as the sheet and /status show them. */
    public static List<Map<String, Object>> near(State s, Instant now, int max) {
        return s.monsters.values().stream()
                .filter(Monster::alive)
                .sorted(Comparator.comparing((Monster m) -> m.arriveAt))
                .limit(max)
                .map(m -> {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("id", m.id);
                    e.put("name", Bestiary.shownName(m));
                    e.put("arrive", m.arriveAt.toString());
                    e.put("hp", m.identified() ? m.hp + "/" + m.maxHp : "???");
                    e.put("pinned", m.pinned);
                    return e;
                })
                .toList();
    }

    /** The character sheet: hero, nearest threats and Murphy's count. */
    public static Map<String, Object> sheet(State s, GameConfig c, Instant now) {
        Map<String, Object> m = hero(s.character, c);
        m.putAll(alignment(s, c));
        m.put("near", near(s, now, 4));
        m.put("items", s.inventory.stream().filter(Model.Item::held).map(Model.Item::shownName).toList());
        m.put("murphy", s.murphyKillCount);
        m.put("streak", s.murphyStreak);
        return m;
    }

    public static Map<String, Object> alignment(State s, GameConfig c) {
        Map<String, Object> m = new LinkedHashMap<>();
        Model.Alignment a = c.alignmentOf(s.alignmentScore);
        m.put("alignment", a.name().charAt(0) + a.name().substring(1).toLowerCase(java.util.Locale.ROOT));
        m.put("alignmentScore", s.alignmentScore);
        return m;
    }

    public static Map<String, Object> item(Model.Item it) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("itemId", it.id);
        m.put("rarity", it.rarity.name());
        m.put("class", it.classLabel);
        m.put("name", it.shownName());
        m.put("source", it.source);
        m.put("sprite", switch (it.rarity) {
            case COMMON -> "potion";
            case UNCOMMON -> "scroll";
            case RARE -> "ring";
            case LEGENDARY -> "staff";
        });
        return m;
    }

    @SafeVarargs
    static Map<String, Object> merge(Map<String, Object>... parts) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Map<String, Object> p : parts) m.putAll(p);
        return m;
    }
}
