package io.github.akbyk.morningprint.commands;

import java.awt.image.BufferedImage;

/**
 * One Telegram command, like /sudoku. Every Spring bean implementing this is picked up
 * automatically: add a class, push, and the bot knows the new command. No reflashing.
 */
public interface PrintCommand {

    /** The command without the slash, lower case: "sudoku". */
    String name();

    /** Shown in /help, e.g. "easy|medium|hard". Empty when there are no arguments. */
    default String usage() { return ""; }

    /** One short line for /help. */
    String description();

    /** Owner-only commands (your calendar, your tasks) are refused for friends. */
    default boolean ownerOnly() { return false; }

    /** Position in /help; lower comes first. It also decides the heading, see {@link CommandService#heading}. */
    default int order() { return 100; }

    /**
     * Draws the slip. Throw {@link CommandException} with a friendly message for anything the
     * sender can fix (bad arguments, a link that doesn't work); it is sent back to Telegram.
     */
    BufferedImage render(CommandRequest request);
}
