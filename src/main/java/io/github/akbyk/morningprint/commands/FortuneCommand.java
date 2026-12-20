package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** /fortune: a fortune-cookie slip with lucky numbers. Fortunes live in resources/text/fortunes.txt. */
@Component
public class FortuneCommand implements PrintCommand {

    private final List<String> fortunes = load();
    private final Random random = new SecureRandom();

    @Override public String name() { return "fortune"; }
    @Override public String description() { return "a fortune cookie, with lucky numbers"; }
    @Override public int order() { return 30; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String fortune = fortunes.get(random.nextInt(fortunes.size()));
        TreeSet<Integer> lucky = new TreeSet<>();
        while (lucky.size() < 6) lucky.add(1 + random.nextInt(49));
        return draw(fortune, lucky, request, Fonts.shared());
    }

    static BufferedImage draw(String fortune, TreeSet<Integer> lucky, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 1200);
        slip.header("FORTUNE", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "cracked open by " + request.from()).space(6);

        int boxTop = slip.y() + 6;
        int pad = 26;
        int textBottom = slip.drawText(fonts.italic(30f), fortune, Slip.MARGIN + pad, boxTop + pad,
                Slip.CONTENT - 2 * pad, 0, true);
        Graphics2D g = slip.g();
        g.setStroke(new BasicStroke(3f));
        g.drawRoundRect(Slip.MARGIN + 6, boxTop, Slip.CONTENT - 12, textBottom - boxTop + pad - 4, 28, 28);
        g.setStroke(new BasicStroke(1f));
        g.drawRoundRect(Slip.MARGIN + 12, boxTop + 6, Slip.CONTENT - 24, textBottom - boxTop + pad - 16, 22, 22);
        slip.y(textBottom + pad + 16);

        slip.centered(Slip.tracked(fonts.bold(15f), 0.2f), "LUCKY NUMBERS").space(2);
        slip.centered(fonts.black(30f), lucky.stream().map(String::valueOf).collect(Collectors.joining(" · ")));
        return slip.space(10).finish();
    }

    private static List<String> load() {
        try (InputStream in = FortuneCommand.class.getResourceAsStream("/text/fortunes.txt")) {
            if (in == null) throw new IllegalStateException("fortunes.txt is missing");
            List<String> lines = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                    .map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .toList();
            if (lines.isEmpty()) throw new IllegalStateException("fortunes.txt has no fortunes");
            return lines;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
