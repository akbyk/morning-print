package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * /crossword: the day's small crossword (the same all day, new tomorrow).
 * /crossword new: a different one right away. Words and clues: resources/text/crossword-words.txt.
 */
@Component
public class CrosswordCommand implements PrintCommand {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH);
    private final List<CrosswordGenerator.Entry> words = load();

    @Override public String name() { return "crossword"; }
    @Override public String usage() { return "(add \"new\" for another one)"; }
    @Override public String description() { return "today's small crossword"; }
    @Override public int order() { return 20; }

    @Override
    public BufferedImage render(CommandRequest request) {
        boolean fresh = request.words().length > 0 && List.of("new", "random", "yeni").contains(request.words()[0]);
        Random random = fresh ? new SecureRandom() : new Random(request.now().toLocalDate().toEpochDay() * 7919L + 17);
        CrosswordGenerator.Crossword cw = CrosswordGenerator.generate(words, random, 9, 12);
        return draw(cw, fresh, request, Fonts.shared());
    }

    static BufferedImage draw(CrosswordGenerator.Crossword cw, boolean fresh, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3000);
        String right = fresh ? "BONUS" : request.now().format(DAY).toUpperCase(Locale.ENGLISH);
        slip.header("CROSSWORD", right);
        if (request.from() != null) slip.text(fonts.italic(18f), "from " + request.from()).space(6);

        int cell = Math.min(46, Slip.CONTENT / Math.max(cw.cols(), 1));
        int left = (Slip.WIDTH - cell * cw.cols()) / 2;
        int top = slip.y() + 4;
        Graphics2D g = slip.g();
        g.setStroke(new BasicStroke(2.5f));
        for (int r = 0; r < cw.rows(); r++) {
            for (int c = 0; c < cw.cols(); c++) {
                if (cw.grid()[r][c] != 0) g.drawRect(left + c * cell, top + r * cell, cell, cell);
            }
        }
        g.setFont(fonts.bold(Math.max(11f, cell * 0.30f)));
        FontMetrics fm = g.getFontMetrics();
        int lastNumber = 0;
        for (CrosswordGenerator.Placed p : cw.words()) {
            if (p.number() == lastNumber) continue;
            lastNumber = p.number();
            g.drawString(String.valueOf(p.number()), left + p.col() * cell + 3, top + p.row() * cell + fm.getAscent() + 1);
        }
        slip.y(top + cw.rows() * cell + 18);

        clues(slip, fonts, cw, true);
        clues(slip, fonts, cw, false);

        // Answers, upside down.
        StringBuilder answers = new StringBuilder();
        for (boolean across : new boolean[]{true, false}) {
            answers.append(across ? "ACROSS  " : "   DOWN  ");
            for (CrosswordGenerator.Placed p : cw.words()) {
                if (p.across() == across) answers.append(p.number()).append(' ').append(p.word()).append("  ");
            }
        }
        BufferedImage key = new BufferedImage(Slip.CONTENT, 120, BufferedImage.TYPE_INT_RGB);
        Graphics2D kg = Slip.sheet(key);
        kg.setFont(fonts.regular(15f));
        FontMetrics kfm = kg.getFontMetrics();
        int ky = 0;
        for (String line : Slip.wrap(answers.toString().strip(), kfm, Slip.CONTENT)) {
            kg.drawString(line, (Slip.CONTENT - kfm.stringWidth(line)) / 2, ky + kfm.getAscent());
            ky += kfm.getAscent() + kfm.getDescent();
        }
        kg.dispose();
        slip.space(8).upsideDown(key.getSubimage(0, 0, Slip.CONTENT, Math.max(ky, 1))).space(10);
        return slip.finish();
    }

    private static void clues(Slip slip, Fonts fonts, CrosswordGenerator.Crossword cw, boolean across) {
        slip.text(Slip.tracked(fonts.black(17f), 0.15f), across ? "ACROSS" : "DOWN").space(2);
        for (CrosswordGenerator.Placed p : cw.words()) {
            if (p.across() != across) continue;
            int numberWidth = 34;
            slip.drawText(fonts.bold(19f), String.valueOf(p.number()), Slip.MARGIN, slip.y(), numberWidth, 1, false);
            slip.text(fonts.regular(19f), p.clue() + " (" + p.word().length() + ")",
                    Slip.MARGIN + numberWidth, Slip.CONTENT - numberWidth, 3);
            slip.space(2);
        }
        slip.space(10);
    }

    private static List<CrosswordGenerator.Entry> load() {
        try (InputStream in = CrosswordCommand.class.getResourceAsStream("/text/crossword-words.txt")) {
            if (in == null) throw new IllegalStateException("crossword-words.txt is missing");
            List<CrosswordGenerator.Entry> list = new ArrayList<>();
            new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)).lines()
                    .map(String::strip)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#") && l.contains("|"))
                    .forEach(l -> {
                        String word = l.substring(0, l.indexOf('|')).strip().toUpperCase(Locale.ROOT);
                        String clue = l.substring(l.indexOf('|') + 1).strip();
                        if (word.matches("[A-Z]{3,8}")) list.add(new CrosswordGenerator.Entry(word, clue));
                    });
            return list;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
