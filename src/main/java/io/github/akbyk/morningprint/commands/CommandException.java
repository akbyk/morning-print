package io.github.akbyk.morningprint.commands;

/** A problem the sender can fix. The message goes back to them in Telegram as is. */
public class CommandException extends RuntimeException {
    public CommandException(String message) {
        super(message);
    }
}
