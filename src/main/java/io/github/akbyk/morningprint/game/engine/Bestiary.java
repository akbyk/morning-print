package io.github.akbyk.morningprint.game.engine;

import io.github.akbyk.morningprint.game.engine.Model.MonsterType;
import io.github.akbyk.morningprint.game.engine.Model.Size;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/** Monster types and sizes from Dungeon events, their names, weaknesses and resistances. */
public final class Bestiary {

    private Bestiary() {}

    public static MonsterType typeFromLabel(String labelName) {
        if (labelName == null) return MonsterType.WANDERING;
        return switch (labelName.strip().toLowerCase(Locale.ROOT)) {
            case "exam", "sınav", "sinav" -> MonsterType.EXAM;
            case "interview", "mülakat", "mulakat" -> MonsterType.INTERVIEW;
            case "deadline", "teslim" -> MonsterType.DEADLINE;
            case "gathering", "etkinlik" -> MonsterType.GATHERING;
            default -> MonsterType.WANDERING;
        };
    }

    /**
     * The type when the event has no label: a guess from words in the title, so an unlabeled
     * "Algo midterm" still becomes an Exam. A label always wins over this.
     */
    public static MonsterType typeFromTitle(String title) {
        if (title == null) return MonsterType.WANDERING;
        String t = " " + title.toLowerCase(Locale.forLanguageTag("tr")).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
        if (hasAny(t, "exam", "midterm", "final", "quiz", "sınav", "sinav", "vize", "büt", "test")) return MonsterType.EXAM;
        if (hasAny(t, "interview", "mülakat", "mulakat", "görüşme", "gorusme")) return MonsterType.INTERVIEW;
        if (hasAny(t, "deadline", "due", "teslim", "submission", "son gün", "son gun")) return MonsterType.DEADLINE;
        if (hasAny(t, "presentation", "sunum", "networking", "meetup", "etkinlik", "konferans", "conference")) return MonsterType.GATHERING;
        return MonsterType.WANDERING;
    }

    /** The label if it names a type, else the title guess. */
    public static MonsterType type(String labelName, String title) {
        MonsterType byLabel = typeFromLabel(labelName);
        return byLabel != MonsterType.WANDERING || labelName != null ? byLabel : typeFromTitle(title);
    }

    private static boolean hasAny(String paddedText, String... words) {
        for (String w : words) if (paddedText.contains(" " + w + " ")) return true;
        return false;
    }

    public static String typeName(MonsterType t) {
        return switch (t) {
            case EXAM -> "Exam";
            case INTERVIEW -> "Interview";
            case DEADLINE -> "Deadline";
            case GATHERING -> "Gathering";
            case WANDERING -> "Wandering creature";
        };
    }

    public static String sizeName(Size s) {
        return switch (s) {
            case OGRE -> "Ogre-sized";
            case DRAGON -> "Dragon-sized";
            case WERDNA -> "the Mad Overlord's own";
        };
    }

    public static Size sizeFromTitle(String title) {
        if (title == null) return Size.OGRE;
        if (title.contains("!!")) return Size.WERDNA;
        if (title.contains("!")) return Size.DRAGON;
        return Size.OGRE;
    }

    /** The event title without the size marks. */
    public static String cleanTitle(String title) {
        return title == null ? "" : title.replace("!", "").strip();
    }

    public static Set<Stat> weaknesses(MonsterType t) {
        return switch (t) {
            case EXAM -> EnumSet.of(Stat.IQ);
            case INTERVIEW -> EnumSet.of(Stat.CHA);
            case DEADLINE -> EnumSet.of(Stat.IQ, Stat.STRENGTH);
            case GATHERING -> EnumSet.of(Stat.CHA);
            case WANDERING -> EnumSet.noneOf(Stat.class);
        };
    }

    public static Set<Stat> resistances(MonsterType t) {
        return switch (t) {
            case EXAM -> EnumSet.of(Stat.CHA);
            case INTERVIEW -> EnumSet.of(Stat.STRENGTH);
            default -> EnumSet.noneOf(Stat.class);
        };
    }

    /** "Lich of Embedded Final"; Werdna is always just Werdna. */
    public static String name(Model.Monster m) {
        if (m.size == Size.WERDNA) return "Werdna";
        String kind = switch (m.type) {
            case EXAM -> m.size == Size.OGRE ? "Gargoyle" : "Lich";
            case INTERVIEW -> m.size == Size.OGRE ? "Doppelganger" : "Vampire Lord";
            case DEADLINE -> m.size == Size.OGRE ? "Gas Cloud" : "Fire Giant";
            case GATHERING -> m.size == Size.OGRE ? "Gaze Hound" : "Greater Demon";
            case WANDERING -> m.size == Size.OGRE ? "Ogre" : "Dragon";
        };
        return kind + " of " + cleanTitle(m.eventTitle);
    }

    /** What the player sees: the real name once identified, otherwise "an unseen being". */
    public static String shownName(Model.Monster m) {
        return m.identified() ? name(m) : "AN UNSEEN BEING";
    }
}
