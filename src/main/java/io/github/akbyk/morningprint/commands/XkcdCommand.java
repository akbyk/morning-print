package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.XkcdClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** /xkcd [number|random]: a comic with its hover text. Wide ones are turned sideways to print long. */
@Component
public class XkcdCommand implements PrintCommand {

    private static final Logger log = LoggerFactory.getLogger(XkcdCommand.class);

    /** About 60 cm of paper. A few comics are metres long, and unreadable when squeezed. */
    private static final int MAX_HEIGHT = 5000;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final XkcdClient xkcd;

    public XkcdCommand(XkcdClient xkcd) {
        this.xkcd = xkcd;
    }

    @Override public String name() { return "xkcd"; }
    @Override public String usage() { return "(add a number or \"random\")"; }
    @Override public String description() { return "the latest xkcd comic, with its hover text"; }
    @Override public int order() { return 36; }

    @Override
    public BufferedImage render(CommandRequest request) {
        XkcdClient.Comic c;
        try {
            c = xkcd.find(request.args(), request.now().toLocalDate());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("/xkcd failed: {}", e.toString());
            throw new CommandException("I couldn't reach xkcd just now. Try again in a minute.");
        }
        if (c.image() == null) {
            throw new CommandException("I couldn't get the picture for xkcd " + c.number()
                    + " (interactive ones don't have one). Have a look: https://xkcd.com/" + c.number());
        }
        return draw(c, request, Fonts.shared());
    }

    static BufferedImage draw(XkcdClient.Comic c, CommandRequest request, Fonts fonts) {
        BufferedImage img = c.image().getWidth() > c.image().getHeight() ? SlipBits.sideways(c.image()) : c.image();
        if ((long) img.getHeight() * Slip.WIDTH / img.getWidth() > MAX_HEIGHT) {
            throw new CommandException("xkcd " + c.number() + " is too long to print. Have a look: https://xkcd.com/" + c.number());
        }
        Slip slip = new Slip(fonts, MAX_HEIGHT + 1000);
        slip.header("XKCD", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "sent by " + request.from()).space(6);

        slip.text(fonts.bold(32f), c.title(), 3).space(2);
        slip.text(fonts.regular(17f), "No. " + c.number() + "  ·  " + c.date().format(DAY)).space(10);
        // Extra contrast keeps the line art crisp; real greys still get dithered.
        SlipBits.picture(slip, img, MAX_HEIGHT, 1.8f);
        if (!c.alt().isEmpty()) slip.text(fonts.italic(20f), c.alt(), 20).space(8);
        SlipBits.credit(slip, fonts, "xkcd.com");
        return slip.finish();
    }
}
