package io.github.akbyk.morningprint.game.engine;

import java.util.List;
import java.util.Map;

/**
 * The narrator. Every big moment gets a line of story, chosen by a hash of what happened, so the
 * same event always reads the same (no matter how often the app wakes) and the slips don't repeat
 * each other. Placeholders: {name} {hero} {task} {days} {date} {room} {n} {hp}.
 */
public final class Lore {

    private Lore() {}

    static final List<String> SPAWN = List.of(
            "The torches gutter. Something has entered the maze.",
            "Fresh claw marks on the stair down to the first level.",
            "A cold wind rises from below, carrying a name you cannot read yet.",
            "The guild clerk pins a new notice to the board: BEWARE.",
            "Somewhere in the dark, a door that was shut now stands open.",
            "The innkeeper lowers his voice: someone saw a shape on level one.",
            "Your candle burns blue. That is never a good sign.",
            "Footsteps that are not yours echo in the corridor.");

    static final List<String> IDENTIFY = List.of(
            "The shadow takes shape. It is a {name}!",
            "Your spell lights the corridor, and the thing in it: {name}.",
            "It stops hiding. You know its name now: {name}.",
            "The fog parts. {name} snarls at the light.");

    static final List<String> TROPHY = List.of(
            "{name} falls {days} days before it could reach you.",
            "It came for you. It never arrived.",
            "The maze is quieter tonight.",
            "{task}. That was the blow that ended it.",
            "The guild will hear of this.",
            "You stand over it and catch your breath. One less.",
            "Its name goes into the bestiary, in red ink.");

    static final List<String> TROPHY_LAST_DAY = List.of(
            "Struck down on the very threshold. Too close.",
            "It was at the door. You were faster.",
            "Last day, last blow. It still counts.");

    static final List<String> STRIKE = List.of(
            "{name} found you unready.",
            "It arrived, and you were not done.",
            "The thing walked out of the dark and you had nothing left.",
            "No spell, no blade, no time. It hits hard.");

    static final List<String> STRIKE_UNOPPOSED = List.of(
            "{name} walks through an empty dungeon. No one is there to stop it.");

    static final List<String> FLED = List.of(
            "You slip into a side passage. When you look back, it is gone.",
            "A quick step, a closed door, and {name} loses your trail.",
            "You run. Not proud, but alive.");

    static final List<String> FLEE_FAILED = List.of(
            "You turn to run, but {name} is faster.",
            "The door you ran for is locked. {name} catches you.",
            "No escape. {name} strikes as you flee.");

    static final List<String> DEATH = List.of(
            "{hero} falls in the Proving Grounds. The torch rolls from a cold hand.",
            "{hero} is DEAD. The maze keeps what it takes.",
            "Darkness. Somewhere far above, the Temple bell rings once.");

    static final List<String> REST = List.of(
            "The innkeeper takes {cost} gold and shows you to the {room}.",
            "You sleep in the {room}. For one night, nothing hunts you.",
            "A fire, a meal, a bed in the {room}. The week behind you settles.",
            "You count your scars and your coins, and sleep in the {room}.");

    static final List<String> REST_STABLES = List.of(
            "You bed down in the Stables with the horses. It costs nothing, and heals nothing.",
            "Straw, a horse blanket, an empty purse. The Stables it is.");

    static final List<String> REST_FULL = List.of(
            "You need no healing, only a quiet night. The innkeeper lets you sleep in the Stables for free.",
            "Unhurt, you take the cheapest bed in the house and sleep like a stone.");

    static final List<String> LEVEL_UP = List.of(
            "You wake up stronger. You are now level {n}.",
            "Something has changed in you overnight. Level {n}.",
            "The guild master nods. Level {n}, Mage.");

    static final List<String> NEW_HERO = List.of(
            "{hero} steps through the gate of the Proving Grounds. Trebor's castle looms above.",
            "A new name in the guild ledger: {hero}, Mage, level 1.",
            "{hero} arrives with {n} gold, a spellbook and no idea what waits below.");

    static final List<String> MURPHY = List.of(
            "Murphy's Ghost falls again. Kill #{n}.");

    static final List<String> MURPHY_CARD = List.of(
            "Kill #{n}. The ghost is getting used to you.",
            "Kill #{n}. Some say it is the same ghost every day. Some say you are the ghost now.",
            "Kill #{n}. The grind is the dungeon too.");

    static final List<String> BLEED = List.of(
            "The undone things follow you into the night.",
            "Every unfinished task is a small wound. They add up.",
            "The backlog bleeds you a little more.",
            "You sleep badly. The list remembers what you forgot.");

    static final List<String> CHEST = List.of(
            "It leaves a chest behind.",
            "Among the remains: an iron-bound chest.",
            "A chest, scratched and heavy, where it fell.");

    static final List<String> FOUND = List.of(
            "Inside, wrapped in old cloth: {item}.",
            "You lift out {item}. What is it? Only Boltac can say.",
            "Something glints at the bottom: {item}.");

    static final List<String> QUEST_DROP = List.of(
            "As you finish, something drops at your feet: {item}.",
            "A stranger presses {item} into your hand and is gone.",
            "Tucked behind the finished work: {item}.");

    static final Map<String, String> TRAPS = Map.of(
            "POISON_NEEDLE", "A poison needle springs from the lock.",
            "GAS_BOMB", "The lid lifts and gas pours out.",
            "ALARM", "A bell rings somewhere deep in the maze. Something heard it.",
            "TELEPORTER", "The chest shimmers and vanishes, with whatever was inside.",
            "STUNNER", "A flash of light. Your spellbook goes dark.");

    static final List<String> TRAP_AVOIDED = List.of(
            "You spot the wire before it springs. The trap is harmless.",
            "Careful fingers. The trap never fires.");

    static final List<String> IDENTIFIED_ITEM = List.of(
            "Boltac squints, sniffs, and smiles: it's {item}.",
            "Under the dust, the truth: {item}.",
            "The wrapping falls away. {item}. It's real.");

    static final List<String> CURSE = List.of(
            "Boltac drops it at once. Cursed. Your luck sours.",
            "It grows cold in your hand. A curse. Fortune turns away from you.",
            "Black writing crawls across it. Cursed, and now so are you.");

    static final List<String> TEMPLE_SUCCESS = List.of(
            "The priests chant. Breath returns. {hero} lives, weak and shaking.",
            "Light, then pain, then air. {hero} rises from the altar.",
            "The tithe is accepted. {hero} opens their eyes.");

    static final List<String> TEMPLE_FAIL_DEAD = List.of(
            "The chant falters. The body crumbles to ashes.",
            "Something goes wrong. Where {hero} lay, only ashes remain.");

    static final List<String> TEMPLE_FAIL_ASHES = List.of(
            "The ashes scatter on a cold wind. {hero} is lost.",
            "The priests bow their heads. There is nothing left to save.");

    static final List<String> ASHES = List.of(
            "No one came for {hero}. The body has turned to ashes.",
            "Fourteen days in the dark. {hero} is ashes now.");

    static final List<String> LOST = List.of(
            "{hero} is LOST. The maze keeps its own.",
            "The last trace of {hero} is gone. Only the name remains, in the Hall of the Fallen.");

    static final List<String> CLAIM = List.of(
            "You earned this. Go and get it.",
            "Proof of a hard week, redeemable in the real world.",
            "No refunds, no excuses. Enjoy it.");

    static final List<String> ZOMBIE_RISE = List.of(
            "The forgotten task \"{task}\" rises as a Zombie.",
            "Something you abandoned claws its way back: \"{task}\" is a Zombie now.",
            "\"{task}\" was left too long in the dark. It shambles toward you.");

    static final List<String> ZOMBIE_CRUMBLE = List.of(
            "The zombie crumbles.",
            "It falls apart at last. Good riddance.",
            "Dust and old intentions. The zombie is gone.");

    static final List<String> CAMP = List.of(
            "You make camp in a dry corner of the maze and let the fire burn low.",
            "Tent, fire, silence. For now, the dungeon waits.");

    static final List<String> CAMP_WAIT = List.of(
            "{name} arrives and finds your camp. It waits at the edge of the firelight.",
            "{name} circles your camp but won't cross the fire. It will wait.");

    static final List<String> BLESSING = List.of(
            "{from} blesses you. +{n} LUCK for a day.",
            "A blessing from {from} settles on your shoulders. +{n} LUCK for a day.",
            "{from} lights a candle for you. +{n} LUCK for a day.");

    static final List<String> SCROLL = List.of(
            "The guild hands you a sealed scroll. Level {n} magic is yours.",
            "New words burn themselves into your spellbook: level {n}.",
            "You understand at last. Level {n} spells answer your call.");

    static final List<String> AMULET = List.of(
            "Werdna falls. The Amulet is yours. The Mad Overlord's dungeon has a new master.",
            "The defense is won. Werdna kneels, and the Amulet of Werdna glows in your hand.");

    /** Picks a line by seed and fills placeholders. */
    static String pick(List<String> lines, String seed, Map<String, ?> values) {
        String line = lines.get(Math.floorMod(seed.hashCode() * 31 + lines.size(), lines.size()));
        return fill(line, values);
    }

    static String fill(String line, Map<String, ?> values) {
        String out = line;
        for (Map.Entry<String, ?> e : values.entrySet()) {
            out = out.replace("{" + e.getKey() + "}", String.valueOf(e.getValue()));
        }
        return out;
    }
}
