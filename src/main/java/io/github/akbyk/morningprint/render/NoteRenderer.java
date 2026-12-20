package io.github.akbyk.morningprint.render;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.awt.image.BufferedImage;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lays out notes and photos sent from Telegram, in the same style as the morning paper.
 * Text notes get bigger type the shorter they are; photos are dithered for the thermal head.
 */
public class NoteRenderer {

    private static final int WIDTH = BriefRenderer.WIDTH;
    private static final int MARGIN = 12;
    private static final int CONTENT = WIDTH - 2 * MARGIN;
    private static final int MAX_PHOTO_HEIGHT = 1400;
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("EEE d MMM · HH:mm", Locale.ENGLISH);

    private final Fonts fonts;

    public NoteRenderer(Fonts fonts) {
        this.fonts = fonts;
    }

    public BufferedImage renderText(String text, ZonedDateTime at) {
        return renderText(text, at, null);
    }

    /** @param from the sender's name for friends' notes, or null for your own */
    public BufferedImage renderText(String text, ZonedDateTime at, String from) {
        BufferedImage canvas = canvas(4000);
        Graphics2D g = graphics(canvas);
        int y = header(g, label("NOTE", from), at, 4);

        String body = printable(text, fonts.regular(30f));
        Font f;
        if (body.length() <= 40) f = fonts.bold(40f);
        else if (body.length() <= 220) f = fonts.regular(30f);
        else f = fonts.regular(24f);
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int lineH = fm.getAscent() + fm.getDescent();
        for (String line : BriefRenderer.wrap(body, fm, CONTENT)) {
            if (y + lineH > canvas.getHeight() - 40) break;
            g.drawString(line, MARGIN, y + fm.getAscent());
            y += lineH;
        }
        y = endRule(g, y + 12);
        g.dispose();
        return toOneBit(canvas, y);
    }

    public BufferedImage renderPhoto(BufferedImage photo, String caption, ZonedDateTime at) {
        return renderPhoto(photo, caption, at, null);
    }

    public BufferedImage renderPhoto(BufferedImage photo, String caption, ZonedDateTime at, String from) {
        // Scale to the full paper width (or less, for very tall photos).
        int w = WIDTH;
        int h = (int) Math.round((double) photo.getHeight() * w / photo.getWidth());
        if (h > MAX_PHOTO_HEIGHT) {
            w = (int) Math.round((double) w * MAX_PHOTO_HEIGHT / h);
            h = MAX_PHOTO_HEIGHT;
        }
        boolean[] dots = dither(scaleToGray(photo, w, h), w, h);

        BufferedImage canvas = canvas(h + 1200);
        Graphics2D g = graphics(canvas);
        int y = header(g, label("PHOTO", from), at, 4);
        int photoTop = y;
        y += h + 10;
        if (caption != null && !caption.isBlank()) {
            g.setFont(fonts.italic(22f));
            FontMetrics fm = g.getFontMetrics();
            List<String> lines = BriefRenderer.wrap(printable(caption, fm.getFont()), fm, CONTENT);
            for (String line : lines.subList(0, Math.min(lines.size(), 12))) {
                g.drawString(line, MARGIN, y + fm.getAscent());
                y += fm.getAscent() + fm.getDescent();
            }
        }
        y = endRule(g, y + 8);
        g.dispose();

        BufferedImage out = toOneBit(canvas, y);
        int left = (WIDTH - w) / 2;
        int black = Color.BLACK.getRGB();
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                if (dots[py * w + px]) out.setRGB(left + px, photoTop + py, black);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- photo processing

    private static float[] scaleToGray(BufferedImage src, int w, int h) {
        // Halve first while the photo is much bigger: one big bicubic step looks mushy.
        BufferedImage current = src;
        while (current.getWidth() / 2 >= w * 1.5) {
            current = resize(current, current.getWidth() / 2, current.getHeight() / 2);
        }
        current = resize(current, w, h);

        float[] lum = new float[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = current.getRGB(x, y);
                lum[y * w + x] = (((rgb >> 16) & 0xFF) * 0.299f + ((rgb >> 8) & 0xFF) * 0.587f + (rgb & 0xFF) * 0.114f);
            }
        }
        // Stretch contrast between the 2nd and 98th percentile, then lighten a bit:
        // thermal paper prints dark, and phone photos are often low-contrast.
        int[] hist = new int[256];
        for (float v : lum) hist[Math.max(0, Math.min(255, (int) v))]++;
        int lo = percentile(hist, lum.length, 0.02), hi = percentile(hist, lum.length, 0.98);
        float range = Math.max(1, hi - lo);
        for (int i = 0; i < lum.length; i++) {
            float v = Math.max(0f, Math.min(1f, (lum[i] - lo) / range));
            lum[i] = (float) Math.pow(v, 0.8) * 255f;
        }
        return lum;
    }

    private static BufferedImage resize(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h); // transparent PNGs become white, not black
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    private static int percentile(int[] hist, int total, double p) {
        long target = Math.round(total * p), seen = 0;
        for (int i = 0; i < 256; i++) {
            seen += hist[i];
            if (seen >= target) return i;
        }
        return 255;
    }

    /** Floyd–Steinberg error diffusion: true = print a dot. */
    private static boolean[] dither(float[] lum, int w, int h) {
        boolean[] dots = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                float old = lum[i];
                boolean dark = old < 128f;
                dots[i] = dark;
                float err = old - (dark ? 0f : 255f);
                if (x + 1 < w) lum[i + 1] += err * 7 / 16;
                if (y + 1 < h) {
                    if (x > 0) lum[i + w - 1] += err * 3 / 16;
                    lum[i + w] += err * 5 / 16;
                    if (x + 1 < w) lum[i + w + 1] += err * 1 / 16;
                }
            }
        }
        return dots;
    }

    // ---------------------------------------------------------------- shared drawing

    /** "NOTE" or "NOTE FROM DENİZ" (Turkish upper-casing, so i becomes İ). */
    private String label(String kind, String from) {
        if (from == null || from.isBlank()) return kind;
        String name = printable(from, fonts.black(19f)).toUpperCase(Locale.forLanguageTag("tr"));
        if (name.isEmpty()) return kind;
        if (name.length() > 16) name = name.substring(0, 15).strip() + "…";
        return kind + " FROM " + name;
    }

    /** Drops characters the font can't draw (mostly emoji), so they don't print as empty boxes. */
    static String printable(String text, Font font) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        text.codePoints().forEach(cp -> {
            if (cp == '\n' || font.canDisplay(cp)) sb.appendCodePoint(cp);
        });
        return sb.toString().replaceAll("[ \\t]{2,}", " ").strip();
    }

    private int header(Graphics2D g, String label, ZonedDateTime at, int y) {
        int h = 32;
        g.setColor(Color.BLACK);
        g.fillRect(MARGIN, y, CONTENT, h);
        g.setColor(Color.WHITE);
        g.setFont(fonts.black(19f).deriveFont(Map.of(TextAttribute.TRACKING, 0.18f)));
        FontMetrics fm = g.getFontMetrics();
        int base = y + (h + fm.getAscent() - fm.getDescent()) / 2;
        g.drawString(label, MARGIN + 10, base);
        String stamp = at.format(STAMP).toUpperCase(Locale.ENGLISH);
        g.setFont(fonts.bold(15f).deriveFont(Map.of(TextAttribute.TRACKING, 0.08f)));
        fm = g.getFontMetrics();
        g.drawString(stamp, MARGIN + CONTENT - 10 - fm.stringWidth(stamp), base);
        g.setColor(Color.BLACK);
        return y + h + 14;
    }

    private static int endRule(Graphics2D g, int y) {
        for (int x = MARGIN; x < MARGIN + CONTENT; x += 6) g.fillRect(x, y, 3, 2);
        return y + 12;
    }

    private static BufferedImage canvas(int height) {
        BufferedImage c = new BufferedImage(WIDTH, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = c.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, WIDTH, height);
        g.dispose();
        return c;
    }

    private static Graphics2D graphics(BufferedImage canvas) {
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setColor(Color.BLACK);
        return g;
    }

    private static BufferedImage toOneBit(BufferedImage src, int height) {
        BufferedImage out = new BufferedImage(WIDTH, height, BufferedImage.TYPE_BYTE_BINARY);
        int black = Color.BLACK.getRGB(), white = Color.WHITE.getRGB();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int rgb = src.getRGB(x, y);
                int lum = (((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000;
                out.setRGB(x, y, lum < 150 ? black : white);
            }
        }
        return out;
    }
}
