package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.ApodClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** /apod [YYYY-MM-DD]: NASA's Astronomy Picture of the Day. Videos print a frame and a QR code. */
@Component
public class ApodCommand implements PrintCommand {

    private static final Logger log = LoggerFactory.getLogger(ApodCommand.class);
    private static final int MAX_HEIGHT = 1400;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final ApodClient apod;

    public ApodCommand(ApodClient apod) {
        this.apod = apod;
    }

    @Override public String name() { return "apod"; }
    @Override public String usage() { return "(add a date like 2024-04-08)"; }
    @Override public String description() { return "NASA's astronomy picture of the day"; }
    @Override public int order() { return 38; }

    @Override
    public BufferedImage render(CommandRequest request) {
        ApodClient.Picture p;
        try {
            p = apod.find(request.args(), request.now());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            log.warn("/apod failed: {}", e.toString());
            throw new CommandException("I couldn't reach NASA just now. Try again in a minute.");
        }
        return draw(p, request, Fonts.shared());
    }

    static BufferedImage draw(ApodClient.Picture p, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3600);
        slip.header("ASTRONOMY PICTURE", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "sent by " + request.from()).space(6);

        slip.text(fonts.bold(32f), p.title(), 3).space(2);
        slip.text(fonts.regular(17f), p.date().format(DAY)).space(10);
        if (p.image() != null) {
            int h = slip.photo(p.image(), 0, slip.y(), Slip.WIDTH, MAX_HEIGHT, 1.35f);
            slip.space(h + 8);
        }
        if (!p.credit().isEmpty()) slip.text(fonts.italic(14f), "Credit: " + p.credit(), 2).space(8);
        if (!p.explanation().isEmpty()) slip.text(fonts.regular(19f), p.explanation(), 16).space(8);
        if (p.video() || p.image() == null) {
            slip.dotted().space(4);
            SlipBits.qr(slip, fonts, p.url(), p.video() ? "Scan to watch the video" : "Scan to see it on NASA's site");
        }
        return slip.finish();
    }
}
