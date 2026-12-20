package io.github.akbyk.morningprint.game.engine;

import java.util.Locale;

/** The Mage's seven stats: Wizardry's six plus CHA. They run 3-18. */
public enum Stat {
    IQ("I.Q."), CHA("CHA"), PIETY("PIETY"), VITALITY("VITALITY"), STRENGTH("STRENGTH"), AGILITY("AGILITY"), LUCK("LUCK");

    public final String label;

    Stat(String label) {
        this.label = label;
    }

    /** Stats a task can train directly (AGILITY and LUCK are derived). */
    public boolean trainable() {
        return this != AGILITY && this != LUCK;
    }

    /** Accepts "iq", "i.q.", "cha", "vit", "str", "pie"... as typed in Telegram. */
    public static Stat parse(String s) {
        String t = s.toLowerCase(Locale.ROOT).replace(".", "").strip();
        return switch (t) {
            case "iq", "int" -> IQ;
            case "cha", "charisma" -> CHA;
            case "pie", "piety" -> PIETY;
            case "vit", "vitality" -> VITALITY;
            case "str", "strength" -> STRENGTH;
            case "agi", "agility" -> AGILITY;
            case "luck", "luk" -> LUCK;
            default -> throw new IllegalArgumentException("Unknown stat: " + s);
        };
    }
}
