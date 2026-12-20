package io.github.akbyk.morningprint.game.print;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * A game slip laid out like a 48-column receipt: normal and bold lines in a monospace font,
 * "wide" lines (double width, 24 columns) in a pixel font, and pixel-art sprites. Every line
 * respects the column limit, so the slip reads the same as the spec's text-only layout, but it
 * prints as an image and keeps Turkish letters intact.
 */
public final class TextSlip {

    public static final int COLS = 48;
    public static final int WIDE_COLS = 24;
    public static final int WIDTH = 576;
    private static final int CELL = WIDTH / COLS;       // 12 px per column
    private static final int LINE = 26;                 // normal line height
    private static final int WIDE_LINE = 34;

    public enum Style { NORMAL, BOLD, WIDE }

    public record Line(String text, Style style, boolean center) {}

    private sealed interface Item permits LineItem, SpriteItem, GapItem {}

    private record LineItem(Line line) implements Item {}

    private record SpriteItem(String[] rows, int scale) implements Item {}

    private record GapItem(int px) implements Item {}

    private final List<Item> items = new ArrayList<>();

    // ------------------------------------------------------------------ building

    /** Word-wrapped normal text; a leading indent carries over to continuation lines. */
    public TextSlip text(String s) {
        return add(s, Style.NORMAL, false);
    }

    public TextSlip bold(String s) {
        return add(s, Style.BOLD, false);
    }

    public TextSlip center(String s) {
        return add(s, Style.NORMAL, true);
    }

    public TextSlip boldCenter(String s) {
        return add(s, Style.BOLD, true);
    }

    /** Double-width pixel-font text, centered, 24 columns. */
    public TextSlip wide(String s) {
        return add(s.toUpperCase(java.util.Locale.ENGLISH), Style.WIDE, true);
    }

    /** A full-width line of one character, e.g. '═' or '─'. */
    public TextSlip rule(char c) {
        items.add(new LineItem(new Line(String.valueOf(c).repeat(COLS), Style.NORMAL, false)));
        return this;
    }

    /** Left text and right text on one line, padded apart (the right side wins if they don't fit). */
    public TextSlip kv(String left, String right) {
        int room = COLS - right.length() - 1;
        String l = left.length() > room ? left.substring(0, Math.max(0, room)) : left;
        items.add(new LineItem(new Line(l + " ".repeat(Math.max(1, COLS - l.length() - right.length())) + right,
                Style.NORMAL, false)));
        return this;
    }

    public TextSlip blank() {
        items.add(new GapItem(LINE / 2));
        return this;
    }

    public TextSlip sprite(String[] rows) {
        if (rows != null) items.add(new SpriteItem(rows, 8));
        return this;
    }

    private TextSlip add(String s, Style style, boolean center) {
        int width = style == Style.WIDE ? WIDE_COLS : COLS;
        for (String paragraph : (s == null ? "" : s).split("\n", -1)) {
            for (String line : wrap(paragraph, width)) items.add(new LineItem(new Line(line, style, center)));
        }
        return this;
    }

    static List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        if (text.length() <= width) { // fits: keep it exactly, spacing included (columns line up)
            out.add(text);
            return out;
        }
        int indentLen = 0;
        while (indentLen < text.length() && text.charAt(indentLen) == ' ') indentLen++;
        String indent = " ".repeat(Math.min(indentLen, width / 2));
        String rest = text.substring(indentLen);
        if (rest.isEmpty()) {
            out.add(indent.isEmpty() ? "" : indent);
            return out;
        }
        StringBuilder line = new StringBuilder(indent);
        for (String word : rest.split(" +")) {
            while (indent.length() + word.length() > width) { // a word longer than a line: cut it
                if (line.length() > indent.length()) {
                    out.add(line.toString());
                    line = new StringBuilder(indent);
                }
                int take = width - indent.length();
                out.add(indent + word.substring(0, take));
                word = word.substring(take);
            }
            if (word.isEmpty()) continue;
            int needed = line.length() == indent.length() ? word.length() : word.length() + 1;
            if (line.length() + needed > width) {
                out.add(line.toString());
                line = new StringBuilder(indent);
            }
            if (line.length() > indent.length()) line.append(' ');
            line.append(word);
        }
        if (line.length() > indent.length() || out.isEmpty()) out.add(line.toString());
        return out;
    }

    /** Every text line, for checks such as "no line is longer than 48 columns". */
    public List<Line> lines() {
        List<Line> out = new ArrayList<>();
        for (Item i : items) if (i instanceof LineItem li) out.add(li.line());
        return out;
    }

    // ------------------------------------------------------------------ drawing

    public BufferedImage render() {
        int h = 8;
        for (Item i : items) h += height(i);
        h += 8;
        BufferedImage img = new BufferedImage(WIDTH, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, h);
        g.setColor(Color.BLACK);
        int y = 8;
        for (Item i : items) {
            switch (i) {
                case LineItem li -> draw(g, li.line(), y);
                case SpriteItem sp -> drawSprite(g, sp, y);
                case GapItem gap -> { }
            }
            y += height(i);
        }
        g.dispose();
        return img;
    }

    private static int height(Item i) {
        return switch (i) {
            case LineItem li -> li.line().style() == Style.WIDE ? WIDE_LINE : LINE;
            case SpriteItem sp -> sp.rows().length * sp.scale() + 12;
            case GapItem gap -> gap.px();
        };
    }

    private static void draw(Graphics2D g, Line line, int top) {
        Fonts f = Fonts.get();
        boolean wide = line.style() == Style.WIDE;
        Font font = wide ? f.pixel : line.style() == Style.BOLD ? f.monoBold : f.mono;
        int cell = wide ? CELL * 2 : CELL;
        int cols = wide ? WIDE_COLS : COLS;
        g.setFont(font);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                wide ? RenderingHints.VALUE_TEXT_ANTIALIAS_OFF : RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        String text = line.text();
        int x0 = line.center() ? (cols - text.length()) * cell / 2 : 0;
        int baseline = top + (wide ? 27 : 20);
        // Draw cell by cell so every character sits exactly on the 48-column grid.
        for (int k = 0, col = 0; k < text.length(); col++) {
            int cp = text.codePointAt(k);
            String ch = new String(Character.toChars(cp));
            if (cp == '█' || cp == '░' || cp == '▓' || cp == '▒') {
                drawShade(g, cp, x0 + col * cell, top + 3, cell, (wide ? WIDE_LINE : LINE) - 6);
            } else if (cp == '═' || cp == '─') {
                int y = top + LINE / 2;
                g.fillRect(x0 + col * cell, y - (cp == '═' ? 3 : 1), cell, 2);
                if (cp == '═') g.fillRect(x0 + col * cell, y + 2, cell, 2);
            } else if (cp != ' ') {
                g.drawString(ch, x0 + col * cell, baseline);
            }
            k += Character.charCount(cp);
        }
    }

    /** Bars drawn as shapes: crisper than font glyphs once the slip is turned into dots. */
    private static void drawShade(Graphics2D g, int cp, int x, int y, int w, int h) {
        if (cp == '█') {
            g.fillRect(x + 1, y, w - 2, h);
            return;
        }
        g.fillRect(x + 1, y, w - 2, 1); // a hollow track: top and bottom edges
        g.fillRect(x + 1, y + h - 1, w - 2, 1);
        if (cp != '░') {
            int step = cp == '▓' ? 2 : 3;
            for (int yy = y; yy < y + h; yy += step) {
                for (int xx = x + 1 + (yy / step % 2); xx < x + w - 1; xx += step) g.fillRect(xx, yy, 1, 1);
            }
        }
    }

    private static void drawSprite(Graphics2D g, SpriteItem sp, int top) {
        int w = sp.rows()[0].length() * sp.scale();
        int x0 = (WIDTH - w) / 2;
        for (int r = 0; r < sp.rows().length; r++) {
            String row = sp.rows()[r];
            for (int c = 0; c < row.length(); c++) {
                char p = row.charAt(c);
                int x = x0 + c * sp.scale(), y = top + 6 + r * sp.scale();
                if (p == '#') {
                    g.fillRect(x, y, sp.scale(), sp.scale());
                } else if (p == '+') { // gray: a checkerboard of pixels
                    for (int yy = 0; yy < sp.scale(); yy += 2) {
                        for (int xx = (yy / 2) % 2; xx < sp.scale(); xx += 2) g.fillRect(x + xx, y + yy, 1, 1);
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ fonts

    /** IBM Plex Mono (12 px per column at 20 px) and Press Start 2P (24 px cells), both OFL. */
    static final class Fonts {
        private static Fonts shared;
        final Font mono;
        final Font monoBold;
        final Font pixel;

        private Fonts() {
            mono = load("/fonts/game/IBMPlexMono-Regular.ttf").deriveFont(20f);
            monoBold = load("/fonts/game/IBMPlexMono-Bold.ttf").deriveFont(20f);
            pixel = load("/fonts/game/PressStart2P-Regular.ttf").deriveFont(24f);
        }

        static synchronized Fonts get() {
            if (shared == null) shared = new Fonts();
            return shared;
        }

        private static Font load(String path) {
            try (InputStream in = TextSlip.class.getResourceAsStream(path)) {
                if (in == null) throw new IllegalStateException("Missing font " + path);
                return Font.createFont(Font.TRUETYPE_FONT, in);
            } catch (IOException | FontFormatException e) {
                throw new IllegalStateException("Can't load font " + path, e);
            }
        }
    }
}
