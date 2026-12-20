package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.security.SecureRandom;

/**
 * /sudoku easy|medium|hard: a fresh puzzle with exactly one solution, answers upside down.
 * Levels are set by clue count (38 / 31 / 26), which tracks difficulty only roughly.
 */
@Component
public class SudokuCommand implements PrintCommand {

    @Override public String name() { return "sudoku"; }
    @Override public String usage() { return "easy|medium|hard"; }
    @Override public String description() { return "a new sudoku (answer upside down)"; }
    @Override public int order() { return 10; }

    @Override
    public BufferedImage render(CommandRequest request) {
        SudokuGenerator.Level level = SudokuGenerator.Level.MEDIUM;
        if (request.words().length > 0) {
            level = switch (request.words()[0]) {
                case "easy", "e", "kolay" -> SudokuGenerator.Level.EASY;
                case "medium", "m", "normal", "orta" -> SudokuGenerator.Level.MEDIUM;
                case "hard", "h", "zor" -> SudokuGenerator.Level.HARD;
                default -> throw new CommandException("Pick a level: /sudoku easy, /sudoku medium or /sudoku hard");
            };
        }
        SudokuGenerator.Puzzle p = SudokuGenerator.generate(level, new SecureRandom());
        return draw(p, request, Fonts.shared());
    }

    static BufferedImage draw(SudokuGenerator.Puzzle p, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 1600);
        slip.header("SUDOKU · " + p.level().name(), request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "for you, from " + request.from()).space(6);

        int cell = 58;
        int size = cell * 9;
        int left = (Slip.WIDTH - size) / 2;
        int top = slip.y();
        Graphics2D g = slip.g();
        g.setFont(fonts.bold(34f));
        FontMetrics fm = g.getFontMetrics();
        for (int i = 0; i < 81; i++) {
            if (p.puzzle()[i] == 0) continue;
            String d = String.valueOf(p.puzzle()[i]);
            int x = left + (i % 9) * cell + (cell - fm.stringWidth(d)) / 2;
            int y = top + (i / 9) * cell + (cell + fm.getAscent() - fm.getDescent()) / 2;
            g.drawString(d, x, y);
        }
        drawGrid(g, left, top, cell, 1.5f, 4f);
        slip.y(top + size + 14);

        slip.text(fonts.regular(16f), p.clues() + " clues, exactly one solution. Answers below, upside down.")
            .space(10);

        // Small answer key, rotated 180°.
        int small = 20;
        BufferedImage key = new BufferedImage(small * 9 + 4, small * 9 + 4, BufferedImage.TYPE_INT_RGB);
        Graphics2D kg = Slip.sheet(key);
        kg.setFont(fonts.regular(13f));
        FontMetrics kfm = kg.getFontMetrics();
        for (int i = 0; i < 81; i++) {
            String d = String.valueOf(p.solution()[i]);
            int x = 2 + (i % 9) * small + (small - kfm.stringWidth(d)) / 2;
            int y = 2 + (i / 9) * small + (small + kfm.getAscent() - kfm.getDescent()) / 2;
            kg.drawString(d, x, y);
        }
        drawGrid(kg, 2, 2, small, 0.8f, 2f);
        kg.dispose();
        slip.upsideDown(key).space(10);
        return slip.finish();
    }

    private static void drawGrid(Graphics2D g, int left, int top, int cell, float thin, float thick) {
        int size = cell * 9;
        for (int k = 0; k <= 9; k++) {
            g.setStroke(new BasicStroke(k % 3 == 0 ? thick : thin));
            g.drawLine(left + k * cell, top, left + k * cell, top + size);
            g.drawLine(left, top + k * cell, left + size, top + k * cell);
        }
    }
}
