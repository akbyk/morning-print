package io.github.akbyk.morningprint.render;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A small layout helper for one printed slip (sudoku, fortune, book...): you draw top to bottom,
 * it keeps track of where you are, and {@link #finish()} returns the 1-bit image to print.
 * Photos are dithered separately and laid on top at the end, so they keep their dot pattern.
 */
public final class Slip {

    public static final int WIDTH = BriefRenderer.WIDTH;
    public static final int MARGIN = 12;
    public static final int CONTENT = WIDTH - 2 * MARGIN;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", Locale.ENGLISH);

    private final Fonts fonts;
    private final BufferedImage canvas;
    private final Graphics2D g;
    private final List<Dots> photos = new ArrayList<>();
    private int y = 4;

    private record Dots(int x, int y, int w, int h, boolean[] dots) {}

    public Slip(Fonts fonts) {
        this(fonts, 6000);
    }

    public Slip(Fonts fonts, int maxHeight) {
        this.fonts = fonts;
        this.canvas = new BufferedImage(WIDTH, maxHeight, BufferedImage.TYPE_INT_RGB);
        this.g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, maxHeight);
        g.setColor(Color.BLACK);
    }

    public Fonts fonts() { return fonts; }
    public Graphics2D g() { return g; }
    public int y() { return y; }
    public Slip y(int newY) { this.y = newY; return this; }
    public Slip space(int px) { y += px; return this; }

    /** The black bar with white letters used across the paper; the stamp sits on the right. */
    public Slip header(String label, ZonedDateTime at) {
        return header(label, at == null ? null : at.format(STAMP).toUpperCase(Locale.ENGLISH));
    }

    public Slip header(String label, String right) {
        int h = 32;
        g.setColor(Color.BLACK);
        g.fillRect(MARGIN, y, CONTENT, h);
        g.setColor(Color.WHITE);
        g.setFont(tracked(fonts.black(19f), 0.18f));
        FontMetrics fm = g.getFontMetrics();
        int base = y + (h + fm.getAscent() - fm.getDescent()) / 2;
        g.drawString(label, MARGIN + 10, base);
        if (right != null && !right.isBlank()) {
            g.setFont(tracked(fonts.bold(15f), 0.08f));
            fm = g.getFontMetrics();
            g.drawString(right, MARGIN + CONTENT - 10 - fm.stringWidth(right), base);
        }
        g.setColor(Color.BLACK);
        y += h + 14;
        return this;
    }

    /** Word-wrapped text at the left margin. */
    public Slip text(Font f, String text) {
        return text(f, text, MARGIN, CONTENT, 0);
    }

    public Slip text(Font f, String text, int maxLines) {
        return text(f, text, MARGIN, CONTENT, maxLines);
    }

    /** Word-wrapped text in a column; returns the slip with y moved below it. */
    public Slip text(Font f, String text, int x, int width, int maxLines) {
        y = drawText(f, text, x, y, width, maxLines, false);
        return this;
    }

    public Slip centered(Font f, String text) {
        y = drawText(f, text, MARGIN, y, CONTENT, 0, true);
        return this;
    }

    /** Draws wrapped text without moving the slip's position; returns the y below it. */
    public int drawText(Font f, String text, int x, int top, int width, int maxLines, boolean center) {
        String clean = NoteRenderer.printable(text, f);
        if (clean.isEmpty()) return top;
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        List<String> lines = BriefRenderer.wrap(clean, fm, width);
        if (maxLines > 0 && lines.size() > maxLines) {
            lines = new ArrayList<>(lines.subList(0, maxLines));
            String last = lines.get(maxLines - 1);
            while (!last.isEmpty() && fm.stringWidth(last + "…") > width) last = last.substring(0, last.length() - 1);
            lines.set(maxLines - 1, last.stripTrailing() + "…");
        }
        int lineH = fm.getAscent() + fm.getDescent();
        for (String line : lines) {
            int lx = center ? x + (width - fm.stringWidth(line)) / 2 : x;
            g.drawString(line, lx, top + fm.getAscent());
            top += lineH;
        }
        return top;
    }

    public Slip dotted() {
        for (int x = MARGIN; x < MARGIN + CONTENT; x += 6) g.fillRect(x, y, 3, 2);
        y += 12;
        return this;
    }

    public Slip rule(int thickness) {
        g.fillRect(MARGIN, y, CONTENT, thickness);
        y += thickness + 8;
        return this;
    }

    /** Dithers a photo into the slip at (x, top), at most width × maxHeight; returns its height. */
    public int photo(BufferedImage img, int x, int top, int width, int maxHeight) {
        return photo(img, x, top, width, maxHeight, 1f);
    }

    /** @param contrast 1 = as is; higher pushes greys towards black or white before dithering */
    public int photo(BufferedImage img, int x, int top, int width, int maxHeight, float contrast) {
        int w = width;
        int h = (int) Math.round((double) img.getHeight() * w / img.getWidth());
        if (h > maxHeight) {
            w = (int) Math.round((double) w * maxHeight / h);
            h = maxHeight;
        }
        float[] gray = NoteRenderer.scaleToGray(img, w, h);
        if (contrast != 1f) {
            for (int i = 0; i < gray.length; i++) {
                gray[i] = Math.max(0f, Math.min(255f, 128f + (gray[i] - 128f) * contrast));
            }
        }
        boolean[] dots = NoteRenderer.dither(gray, w, h);
        photos.add(new Dots(x + (width - w) / 2, top, w, h, dots));
        return h;
    }

    /** A crisp black-and-white picture (QR codes, grids drawn elsewhere), no dithering. */
    public void stamp(BufferedImage img, int x, int top) {
        g.drawImage(img, x, top, null);
    }

    /** Draws a picture rotated 180°, centered: the classic upside-down answer key. */
    public Slip upsideDown(BufferedImage img) {
        int x = (WIDTH - img.getWidth()) / 2;
        AffineTransform old = g.getTransform();
        g.translate(x + img.getWidth(), y + img.getHeight());
        g.rotate(Math.PI);
        g.drawImage(img, 0, 0, null);
        g.setTransform(old);
        y += img.getHeight();
        return this;
    }

    /** A white canvas for drawing a sub-picture (e.g. an answer key) with the same settings. */
    public static Graphics2D sheet(BufferedImage img) {
        Graphics2D sg = img.createGraphics();
        sg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        sg.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        sg.setColor(Color.WHITE);
        sg.fillRect(0, 0, img.getWidth(), img.getHeight());
        sg.setColor(Color.BLACK);
        sg.setStroke(new BasicStroke(1f));
        return sg;
    }

    /** Word wrap, for code outside this package. */
    public static List<String> wrap(String text, FontMetrics fm, int width) {
        return BriefRenderer.wrap(text, fm, width);
    }

    public static Font tracked(Font f, float tracking) {
        return f.deriveFont(Map.of(TextAttribute.TRACKING, tracking));
    }

    /** Ends the slip with a dotted line and returns the printable 1-bit image. */
    public BufferedImage finish() {
        dotted();
        g.dispose();
        int height = Math.min(y, canvas.getHeight());
        BufferedImage out = new BufferedImage(WIDTH, height, BufferedImage.TYPE_BYTE_BINARY);
        int black = Color.BLACK.getRGB(), white = Color.WHITE.getRGB();
        for (int py = 0; py < height; py++) {
            for (int px = 0; px < WIDTH; px++) {
                int rgb = canvas.getRGB(px, py);
                int lum = (((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000;
                out.setRGB(px, py, lum < 150 ? black : white);
            }
        }
        for (Dots d : photos) {
            for (int py = 0; py < d.h() && d.y() + py < height; py++) {
                for (int px = 0; px < d.w(); px++) {
                    out.setRGB(d.x() + px, d.y() + py, d.dots()[py * d.w() + px] ? black : white);
                }
            }
        }
        return out;
    }
}
