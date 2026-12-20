package io.github.akbyk.morningprint.game.print;

import io.github.akbyk.morningprint.game.engine.Outcome;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lays out every game slip: what prints when a monster spawns, is revealed, slain or strikes,
 * when the hero is born, rests at the Inn or dies. Each slip is a page of the hero's chronicle.
 */
public final class GameSlips {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", Locale.ENGLISH);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", Locale.ENGLISH);

    private final ZoneId zone;
    /** The moment the slip being composed describes; countdowns are relative to it. */
    private Instant ref = Instant.now();

    public GameSlips(ZoneId zone) {
        this.zone = zone;
    }

    public synchronized TextSlip compose(Outcome.Print p) {
        ref = p.at();
        Map<String, Object> d = p.data();
        TextSlip s = new TextSlip();
        switch (p.type()) {
            case "spawn" -> spawn(s, d);
            case "identified" -> identified(s, d);
            case "trophy" -> trophy(s, d);
            case "strike" -> strike(s, d);
            case "death" -> death(s, d);
            case "character" -> character(s, d);
            case "rest", "sheet" -> sheet(s, d, p.type().equals("rest"));
            case "murphy" -> murphy(s, d);
            case "chest" -> chest(s, d);
            case "item" -> item(s, d);
            case "claim" -> claim(s, d);
            case "temple" -> temple(s, d);
            case "ashes" -> ashes(s, d);
            case "tombstone" -> tombstone(s, d);
            case "hall" -> hall(s, d);
            case "scroll" -> scroll(s, d);
            case "map" -> map(s, d);
            case "bestiary" -> bestiary(s, d);
            case "amulet" -> amulet(s, d);
            case "test" -> {
                s.rule('═').wide("Test print").rule('═');
                s.sprite(Sprites.WIZARD);
                s.wide("It works!");
                s.rule('─');
                s.text(" " + str(d.get("story")));
            }
            default -> s.rule('═').wide(p.type()).text(String.valueOf(d));
        }
        footer(s, p.at());
        return s;
    }

    // ------------------------------------------------------------------ slips

    private void spawn(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Omen").rule('═');
        s.sprite(Sprites.named(d.get("sprite")));
        s.wide("An unseen being");
        s.center("arrives " + when(d.get("arrive")));
        s.center(countdown(d.get("arrive")) + "  ·  HP ???");
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.text(" Every task you finish strikes the nearest threat. Hit it once and it shows its name.");
    }

    private void identified(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Revealed").rule('═');
        s.sprite(Sprites.named(d.get("sprite")));
        s.wide(str(d.get("name")));
        s.center(d.get("type") + " · " + d.get("size"));
        s.rule('─');
        s.text(" HP       " + num(d.get("hp")) + "/" + num(d.get("maxHp")) + "  " + bar(num(d.get("hp")), num(d.get("maxHp")), 20));
        s.text(" WEAK     " + list(d.get("weak")) + "   ×2 damage");
        s.text(" RESISTS  " + list(d.get("resists")));
        s.text(" ARRIVES  " + when(d.get("arrive")) + " (" + countdown(d.get("arrive")) + ")");
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(" First blow: " + d.get("blow"));
    }

    private void trophy(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Victory").rule('═');
        s.sprite(Sprites.SWORD);
        s.wide(str(d.get("name")));
        long early = num(d.get("daysEarly"));
        s.center(early == 0 ? "slain on its last day" : "slain " + early + (early == 1 ? " day" : " days") + " early");
        s.rule('─');
        s.text("  XP   +" + num(d.get("xpGained")) + pad(18 - String.valueOf(num(d.get("xpGained"))).length())
                + "GOLD +" + num(d.get("goldGained")));
        s.text("  Final blow: " + d.get("blow"));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.kv(" " + str(d.get("hero")).toUpperCase(Locale.ENGLISH) + " THE MAGE  LV " + num(d.get("level")),
                "Foes slain: " + num(d.get("kills")) + " ");
    }

    private void strike(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide(Boolean.TRUE.equals(d.get("fleeing")) ? "Caught!" : "It arrives").rule('═');
        s.sprite(Sprites.named(d.get("sprite")));
        s.wide(str(d.get("name")));
        s.rule('─');
        s.text(" It strikes for " + num(d.get("damage")) + " HP.");
        s.text(" HP " + num(d.get("hp")) + "/" + num(d.get("maxHp")) + "  " + bar(num(d.get("hp")), num(d.get("maxHp")), 24));
        s.rule('─');
        s.text(" " + str(d.get("story")));
    }

    private void death(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("R.I.P.").rule('═');
        s.sprite(Sprites.TOMB);
        s.wide(str(d.get("hero")));
        s.center("Mage · level " + num(d.get("level")) + " · " + num(d.get("days")) + " days in the maze");
        s.center(str(d.get("cause")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.text(" Your tasks still earn gold while you lie here. Only the Temple of Cant can raise you.");
    }

    private void character(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("A hero rises").rule('═');
        s.sprite(Sprites.WIZARD);
        heroBlock(s, d, false);
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.text(" Rest at the Inn once a week to heal and grow. Monsters come from the Dungeon calendar.");
    }

    private void sheet(TextSlip s, Map<String, Object> d, boolean week) {
        s.rule('═').wide(week ? "The Inn" : "Character").rule('═');
        if (week) s.sprite(Sprites.INN);
        heroBlock(s, d, !week);
        if (week) {
            s.rule('─');
            s.bold(" THIS WEEK");
            String price = num(d.get("cost")) == 0 ? "free" : "-" + num(d.get("cost")) + " g";
            s.kv(" Room: " + d.get("room") + " (" + price + ")", "Foes slain: " + num(d.get("weekKills")) + " ");
            long oldLevel = num(d.get("oldLevel")), level = num(d.get("level"));
            String lv = level > oldLevel ? " Level " + oldLevel + " → " + level : " Level " + level;
            List<?> changes = d.get("changes") instanceof List<?> l ? l : List.of();
            s.text(lv + (changes.isEmpty() ? "     no stat changes" : "     " + String.join("   ", changes.stream().map(String::valueOf).toList())));
            s.text(" XP +" + num(d.get("weekXp")) + "   Gold +" + num(d.get("weekGold")) + "   Quests " + num(d.get("weekQuests"))
                    + "   Murphy " + num(d.get("weekMurphy")) + "/7");
        }
        Object near = d.get("near");
        if (near instanceof List<?> l && !l.isEmpty()) {
            s.rule('─');
            boolean first = true;
            for (Object o : l) {
                if (!(o instanceof Map<?, ?> m)) continue;
                String right = countdown(m.get("arrive")) + "  HP " + m.get("hp");
                String left = (first ? " NEAR  " : "       ") + (Boolean.TRUE.equals(m.get("pinned")) ? "» " : "") + m.get("name");
                s.kv(left, right + " ");
                first = false;
            }
        }
        if (d.get("items") instanceof List<?> items && !items.isEmpty()) {
            s.rule('─');
            s.text(" PACK  " + String.join(", ", items.stream().map(String::valueOf).toList()));
        }
        s.rule('─');
        s.text(" Murphy's Ghost slain " + num(d.get("murphy")) + " times"
                + (num(d.get("streak")) > 1 ? " (" + num(d.get("streak")) + " days running)" : ""));
        if (d.get("story") != null) {
            s.blank();
            s.text(" " + str(d.get("story")));
        }
    }

    private void murphy(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Murphy's Ghost").rule('═');
        s.sprite(Sprites.GHOST);
        s.wide("Kill #" + num(d.get("kills")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(" The daily grind, slain again. Keep it up.");
    }

    private void chest(TextSlip s, Map<String, Object> d) {
        boolean quest = d.get("quest") != null;
        s.rule('═').wide(quest ? "A find" : "Treasure").rule('═');
        s.sprite(Sprites.CHEST);
        if (quest) {
            s.center("found while finishing:");
            s.center(str(d.get("quest")));
        } else {
            s.center("left behind by " + d.get("monster"));
        }
        s.rule('─');
        Object trap = d.get("trap");
        if (trap != null) {
            boolean avoided = Boolean.TRUE.equals(d.get("avoided"));
            s.text(" TRAP     " + trap + (avoided ? " (disarmed)" : ""));
            if (num(d.get("trapDamage")) > 0) {
                s.text(" HURT     −" + num(d.get("trapDamage")) + " HP  (" + num(d.get("hp")) + "/" + num(d.get("maxHp")) + ")");
            }
        }
        s.text(" FOUND    " + d.get("found"));
        if (d.get("itemId") != null) {
            s.sprite(Sprites.named(d.get("sprite")));
            s.wide(str(d.get("class")));
            s.center("item #" + num(d.get("itemId")) + " · " + str(d.get("rarity")).toLowerCase(Locale.ENGLISH));
        }
        s.rule('─');
        s.text(" " + str(d.get("story")));
        if (d.get("itemId") != null) s.text(" Only Boltac can tell what it is: /identify " + num(d.get("itemId")));
    }

    private void item(TextSlip s, Map<String, Object> d) {
        boolean cursed = Boolean.TRUE.equals(d.get("cursed"));
        s.rule('═').wide(cursed ? "Cursed!" : "Identified").rule('═');
        s.sprite(cursed ? Sprites.SKULL : Sprites.named(d.get("sprite")));
        s.wide(str(d.get("name")));
        s.center(str(d.get("rarity")).toLowerCase(Locale.ENGLISH) + " · was a " + d.get("class") + " · item #" + num(d.get("itemId")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(cursed ? " No reward. LUCK −2 until the Temple lifts it: /temple uncurse"
                : " Claim it when you like: /use " + num(d.get("itemId")));
    }

    private void claim(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Claim slip").rule('═');
        s.sprite(Sprites.TICKET);
        s.center("REDEEM");
        s.wide(str(d.get("name")));
        s.center("for " + str(d.get("hero")) + " the Mage · item #" + num(d.get("itemId")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(" Found: " + str(d.get("source")));
    }

    private void temple(TextSlip s, Map<String, Object> d) {
        boolean ok = Boolean.TRUE.equals(d.get("success"));
        s.rule('═').wide("Temple of Cant").rule('═');
        s.sprite(Sprites.ANKH);
        s.wide(ok ? "Raised!" : "DEAD".equals(d.get("from")) ? "Ashes" : "Lost");
        s.center(str(d.get("hero")) + " · tithe " + num(d.get("tithe")) + " gold · " + num(d.get("chance")) + "% chance");
        s.rule('─');
        s.text(" " + str(d.get("story")));
        if (ok) s.text(" HP 1/" + num(d.get("maxHp")) + ". VITALITY −1. Rest at the Inn before anything finds you.");
    }

    private void ashes(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Ashes").rule('═');
        s.sprite(Sprites.TOMB);
        s.wide(str(d.get("hero")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(" The Temple can still try, for a higher tithe. In 14 more days the ashes scatter for good.");
    }

    private void tombstone(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Here lies").rule('═');
        s.sprite(Sprites.TOMB);
        s.wide(str(d.get("hero")));
        s.center("Mage · level " + num(d.get("level")) + " · " + ("HARDCORE".equals(d.get("mode")) ? "Hardcore" : "Softcore"));
        s.rule('─');
        s.text(" DAYS     " + num(d.get("days")) + " in the Proving Grounds");
        s.text(" SLAIN    " + num(d.get("kills")) + (num(d.get("kills")) == 1 ? " foe" : " foes"));
        s.text(" XP       " + num(d.get("xp")));
        s.text(" CAUSE    " + str(d.get("cause")));
        Object titles = d.get("titles");
        if (titles instanceof List<?> l && !l.isEmpty()) s.text(" TITLES   " + String.join(", ", l.stream().map(String::valueOf).toList()));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.center("· R E S T   I N   P E A C E ·");
    }

    private void hall(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Hall of the").wide("Fallen").rule('═');
        s.sprite(Sprites.TOMB);
        Object fallen = d.get("fallen");
        if (fallen instanceof List<?> l) {
            for (Object o : l) {
                if (!(o instanceof Map<?, ?> m)) continue;
                s.kv(" " + m.get("hero") + ", level " + num(m.get("level")), num(m.get("days")) + " days ");
                s.text("   " + num(m.get("kills")) + " slain · " + m.get("cause"));
            }
        }
    }

    private void scroll(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("A new scroll").rule('═');
        s.sprite(Sprites.SCROLL);
        s.wide("Level " + num(d.get("spellLevel")) + " magic");
        s.center("learned by " + str(d.get("hero")) + " the Mage");
        s.rule('─');
        if (d.get("spells") instanceof List<?> l) for (Object o : l) s.text(" " + o);
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.text(" Cast with /cast <NAME>. Points refill at the Inn.");
    }

    private void map(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Dumapic").rule('═');
        s.sprite(Sprites.COMPASS);
        s.center("the dungeon as your spell sees it");
        if (Boolean.TRUE.equals(d.get("camping"))) s.center("(you are camping)");
        s.rule('─');
        s.bold(" MONSTERS");
        List<?> near = d.get("near") instanceof List<?> l ? l : List.of();
        if (near.isEmpty()) s.text("   none. Nothing hunts you.");
        for (Object o : near) {
            if (!(o instanceof Map<?, ?> m)) continue;
            s.kv(" " + m.get("id") + ". " + m.get("name"), countdown(m.get("arrive")) + " ");
            s.text("     HP " + m.get("hp") + (Boolean.TRUE.equals(m.get("pinned")) ? "   « target »" : ""));
        }
        s.rule('─');
        s.bold(" ZOMBIES");
        List<?> zombies = d.get("zombies") instanceof List<?> l ? l : List.of();
        if (zombies.isEmpty()) s.text("   none. The backlog sleeps.");
        for (Object o : zombies) {
            if (o instanceof Map<?, ?> m) s.text("   " + m.get("task") + " (" + m.get("days") + "d)");
        }
    }

    private void bestiary(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Bestiary").rule('═');
        s.sprite(Sprites.BOOK);
        for (String k : List.of("slain", "fled", "struck")) {
            List<?> rows = d.get(k) instanceof List<?> l ? l : List.of();
            s.rule('─');
            s.bold(" " + switch (k) {
                case "slain" -> "SLAIN";
                case "fled" -> "ESCAPED";
                default -> "STRUCK YOU";
            } + " (" + rows.size() + ")");
            for (Object o : rows) {
                if (!(o instanceof Map<?, ?> m)) continue;
                String right = m.get("early") == null ? str(m.get("date")) : num(m.get("early")) + "d early ";
                s.kv("  " + m.get("name"), right);
            }
        }
    }

    private void amulet(TextSlip s, Map<String, Object> d) {
        s.rule('═').wide("Amulet of").wide("Werdna").rule('═');
        s.sprite(Sprites.AMULET);
        s.center("BE IT KNOWN THAT");
        s.wide(str(d.get("hero")));
        s.center("the Mage, level " + num(d.get("level")));
        s.center("has defeated the Mad Overlord");
        s.center(str(d.get("defense")));
        s.rule('─');
        s.text(" " + str(d.get("story")));
        s.blank();
        s.center("« WERDNA-SLAYER »");
    }

    // ------------------------------------------------------------------ parts

    private void heroBlock(TextSlip s, Map<String, Object> d, boolean growth) {
        s.wide(str(d.get("hero")));
        String mode = "HARDCORE".equals(d.get("mode")) ? "Hardcore" : "Softcore";
        s.center("Mage · Level " + num(d.get("level")) + " · " + (d.get("alignment") == null ? "Neutral" : d.get("alignment")) + " · " + mode);
        s.rule('─');
        s.text(" HP    " + num(d.get("hp")) + "/" + num(d.get("maxHp")) + "  " + bar(num(d.get("hp")), num(d.get("maxHp")), 20));
        long xp = num(d.get("xp")), next = num(d.get("xpNext"));
        s.text(" XP    " + xp + " / " + next + "  (" + Math.max(0, next - xp) + " to level " + (num(d.get("level")) + 1) + ")");
        s.text(" GOLD  " + num(d.get("gold")) + (num(d.get("curses")) > 0 ? "     CURSED (LUCK −" + 2 * num(d.get("curses")) + ")" : ""));
        s.rule('─');
        Map<?, ?> stats = d.get("stats") instanceof Map<?, ?> m ? m : Map.of();
        Map<?, ?> grow = d.get("growth") instanceof Map<?, ?> m ? m : Map.of();
        for (Map.Entry<?, ?> e : stats.entrySet()) {
            long v = num(e.getValue());
            String label = String.valueOf(e.getKey());
            String line = " " + label + pad(10 - label.length()) + (v < 10 ? " " : "") + v + " " + bar(v, 18, 18);
            if (growth && grow.get(e.getKey()) != null) line += "  " + grow.get(e.getKey());
            s.text(line);
        }
        Object titles = d.get("titles");
        if (titles instanceof List<?> l && !l.isEmpty()) s.center("« " + String.join(" · ", l.stream().map(String::valueOf).toList()) + " »");
    }

    private void footer(TextSlip s, Instant at) {
        s.rule('─');
        s.kv(" PROVING GROUNDS", STAMP.format(at.atZone(zone)).toUpperCase(Locale.ENGLISH) + " ");
        s.rule('═');
    }

    static String bar(long value, long max, int width) {
        if (max <= 0) return "";
        int filled = (int) Math.round(Math.max(0, Math.min(value, max)) * (double) width / max);
        return "█".repeat(filled) + "░".repeat(width - filled);
    }

    private String when(Object iso) {
        if (iso == null) return "?";
        return WHEN.format(Instant.parse(String.valueOf(iso)).atZone(zone));
    }

    /** "in 6d", "in 5h", "now", relative to the moment the slip describes. */
    private String countdown(Object iso) {
        if (iso == null) return "";
        Duration left = Duration.between(ref, Instant.parse(String.valueOf(iso)));
        if (left.isNegative()) return "now";
        if (left.toDays() >= 1) return "in " + left.toDays() + "d";
        if (left.toHours() >= 1) return "in " + left.toHours() + "h";
        return "in " + Math.max(1, left.toMinutes()) + "m";
    }

    private static String list(Object o) {
        if (o instanceof List<?> l) return l.isEmpty() ? "nothing" : String.join(", ", l.stream().map(String::valueOf).toList());
        return "nothing";
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String pad(int n) {
        return " ".repeat(Math.max(1, n));
    }
}
