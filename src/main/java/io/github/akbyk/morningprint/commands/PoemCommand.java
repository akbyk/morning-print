package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.PoemClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/** /poem: a short poem, set like an old broadside: double rules, big title, centered lines. */
@Component
public class PoemCommand implements PrintCommand {

    private static final Logger log = LoggerFactory.getLogger(PoemCommand.class);
    private final PoemClient poems;

    public PoemCommand(PoemClient poems) {
        this.poems = poems;
    }

    @Override public String name() { return "poem"; }
    @Override public String description() { return "a short poem, for the fridge"; }
    @Override public int order() { return 37; }

    @Override
    public BufferedImage render(CommandRequest request) {
        PoemClient.Poem p;
        try {
            p = poems.random();
        } catch (RuntimeException e) {
            log.warn("/poem failed: {}", e.toString());
            throw new CommandException("PoetryDB didn't answer just now. Try again in a minute.");
        }
        return draw(p, "from PoetryDB", request, Fonts.shared());
    }

    static BufferedImage draw(PoemClient.Poem p, String credit, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 7000);
        slip.rule(5).space(-4).rule(1).space(18);
        slip.centered(fonts.masthead(42f), p.title()).space(6);
        slip.centered(fonts.italic(21f), "by " + p.author()).space(16);
        ornament(slip);
        slip.space(20);

        // Smaller type for long lines, so they don't leave single words dangling.
        float size = 22f;
        while (size > 16f && widest(slip, p, fonts.regular(size)) > Slip.CONTENT) size -= 1f;
        for (String line : p.lines()) {
            if (line.isEmpty()) slip.space(20);
            else slip.centered(fonts.regular(size), line).space(7);
        }

        slip.space(16);
        ornament(slip);
        slip.space(14);
        if (request.from() != null) slip.centered(fonts.italic(16f), "sent by " + request.from()).space(8);
        slip.centered(fonts.regular(13f), credit).space(8);
        return slip.rule(1).space(-4).rule(5).finish();
    }

    private static int widest(Slip slip, PoemClient.Poem p, Font f) {
        FontMetrics fm = slip.g().getFontMetrics(f);
        return p.lines().stream().mapToInt(fm::stringWidth).max().orElse(0);
    }

    /** A small diamond between two short lines, centered. */
    private static void ornament(Slip slip) {
        Graphics2D g = slip.g();
        int cx = Slip.WIDTH / 2, cy = slip.y() + 7;
        g.fillPolygon(new int[]{cx - 7, cx, cx + 7, cx}, new int[]{cy, cy - 7, cy, cy + 7}, 4);
        g.fillRect(cx - 90, cy - 1, 70, 2);
        g.fillRect(cx + 20, cy - 1, 70, 2);
        slip.space(14);
    }
}
