package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import io.github.akbyk.morningprint.source.TelegramFiles;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Finds the command for a Telegram message, checks who may use it, and renders it. */
@Service
public class CommandService {

    private static final Logger log = LoggerFactory.getLogger(CommandService.class);

    private final BriefProperties props;
    private final TelegramFiles telegram;
    private final Map<String, PrintCommand> commands = new LinkedHashMap<>();

    public CommandService(List<PrintCommand> all, BriefProperties props, TelegramFiles telegram) {
        this.props = props;
        this.telegram = telegram;
        all.stream()
                .sorted(Comparator.comparingInt(PrintCommand::order).thenComparing(PrintCommand::name))
                .forEach(c -> commands.put(c.name(), c));
        log.info("Telegram commands: {}", commands.keySet());
    }

    /**
     * @param friend true when a friend sent it (from = their name), false for you
     * @throws CommandException with a message for the sender when something is wrong
     */
    public BufferedImage render(String name, String args, String from, boolean friend) {
        return render(name, args, from, friend, null);
    }

    /** @param photoFileId a Telegram photo sent together with the command (as its caption), or null */
    public BufferedImage render(String name, String args, String from, boolean friend, String photoFileId) {
        String key = name == null ? "" : name.toLowerCase(Locale.ROOT).replaceFirst("^/", "").replaceFirst("@.*$", "");
        PrintCommand command = commands.get(key);
        if (command == null) {
            throw new CommandException("I don't know /" + key + ". Send /help to see what I can print.");
        }
        if (friend && command.ownerOnly()) {
            throw new CommandException("/" + key + " is only for the printer's owner.");
        }
        BufferedImage photo = null;
        if (photoFileId != null && !photoFileId.isBlank()) {
            try {
                photo = telegram.downloadPhoto(photoFileId);
            } catch (RuntimeException e) {
                throw new CommandException("I couldn't get the photo from Telegram: " + e.getMessage());
            }
        }
        try {
            return command.render(new CommandRequest(args == null ? "" : args.strip(),
                    friend ? from : null, ZonedDateTime.now(props.zone()), photo));
        } catch (CommandException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("/{} failed", key, e);
            throw new CommandException("Something went wrong with /" + key + ": "
                    + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public byte[] escPos(String name, String args, String from, boolean friend, String photoFileId) {
        BriefProperties.Printer p = props.printer();
        return EscPosEncoder.encode(render(name, args, from, friend, photoFileId), p.feedLines(), p.cut());
    }

    /** The /help text for you or for friends. */
    public String help(boolean friend) {
        StringBuilder sb = new StringBuilder("Send me a text or a photo and I'll print it. Or tap a command:");
        String heading = "";
        for (PrintCommand c : commands.values()) {
            if (friend && c.ownerOnly()) continue;
            if (!heading.equals(heading(c.order()))) {
                heading = heading(c.order());
                sb.append("\n\n").append(heading);
            }
            sb.append("\n/").append(c.name());
            if (!c.usage().isBlank()) sb.append(' ').append(c.usage());
            sb.append(" — ").append(c.description());
        }
        return sb.append("\n\n/help — this list").toString();
    }

    /** /help is sorted by order(), and each range has its own heading. */
    static String heading(int order) {
        if (order < 10) return "📰 JUST FOR YOU";
        if (order < 36) return "🧩 PUZZLES AND SURPRISES";
        if (order < 37) return "💬 COMICS";
        if (order < 38) return "📖 POEMS, STORIES AND ARTICLES";
        if (order < 40) return "🔭 PICTURES, SPACE AND NEWS";
        if (order < 70) return "🔎 LOOK SOMETHING UP";
        if (order < 100) return "✂️ MAKE YOUR OWN";
        return "✨ MORE";
    }
}
