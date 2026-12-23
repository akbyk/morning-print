package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * A command that prints something from a website. Subclasses only fetch and draw; anything that
 * goes wrong on the way becomes a friendly "try again" for the sender and a line in the log.
 */
abstract class SiteCommand implements PrintCommand {

    static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    /** Longest picture to print, in dots: about a metre of paper, 580 KB of the ESP32's 1.3 MB storage. */
    static final int RIBBON = 8000;

    private final Logger log = LoggerFactory.getLogger(getClass());

    /** The site's name for the error message. */
    abstract String site();

    abstract BufferedImage print(CommandRequest request, Fonts fonts);

    @Override
    public final BufferedImage render(CommandRequest request) {
        try {
            return print(request, Fonts.shared());
        } catch (CommandException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("/{} failed: {}", name(), e.toString());
            throw new CommandException("I couldn't get anything from " + site() + " just now. Try again in a minute.");
        }
    }

    /** A new slip with the black bar, and the friend's name when there is one. */
    static Slip slip(String label, int maxHeight, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, maxHeight);
        slip.header(label, request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "sent by " + request.from()).space(6);
        return slip;
    }

    static void title(Slip slip, Fonts fonts, String title) {
        slip.text(fonts.bold(32f), title, 4).space(4);
    }

    /** "22 December 2026", or "" when the feed has no usable date. */
    static String day(Instant at, CommandRequest request) {
        return at == null ? "" : at.atZone(request.now().getZone()).format(DAY);
    }
}
