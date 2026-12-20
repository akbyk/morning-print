package io.github.akbyk.morningprint.commands;

import java.awt.image.BufferedImage;
import java.time.ZonedDateTime;

/**
 * @param args  everything after the command, trimmed ("" when nothing was given)
 * @param from  the friend's name, or null when you sent it yourself
 * @param now   the current time in your time zone
 * @param photo the photo the command was sent with (as its caption), or null
 */
public record CommandRequest(String args, String from, ZonedDateTime now, BufferedImage photo) {

    public CommandRequest(String args, String from, ZonedDateTime now) {
        this(args, from, now, null);
    }

    /** The arguments split on whitespace, lower case. */
    public String[] words() {
        return args.isBlank() ? new String[0] : args.toLowerCase(java.util.Locale.ROOT).split("\\s+");
    }
}
