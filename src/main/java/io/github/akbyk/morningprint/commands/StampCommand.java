package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Random;

/**
 * /stamp APPROVED: a small rubber-stamp graphic with a worn ink look, slightly tilted, to cut out.
 * Add "round" at the end for a round stamp. About half the paper wide, so the slip stays short.
 */
@Component
public class StampCommand implements PrintCommand {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final Locale TR = Locale.forLanguageTag("tr");
    private final Random random = new SecureRandom();

    @Override public String name() { return "stamp"; }
    @Override public String usage() { return "<word> (add \"round\" for a round one)"; }
    @Override public String description() { return "a rubber stamp to cut out"; }
    @Override public int order() { return 85; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String text = request.args().strip();
        boolean round = false;
        if (text.toLowerCase(Locale.ROOT).matches(".*\\b(round|yuvarlak)$")) {
            round = true;
            text = text.replaceFirst("(?i)\\s*\\b(round|yuvarlak)$", "").strip();
        }
        if (text.isBlank()) throw new CommandException("What should it say? /stamp APPROVED or /stamp DONE round");
        if (text.length() > 24) throw new CommandException("Stamps work best short: 24 letters at most.");
        String date = request.now().format(DATE).toUpperCase(Locale.ENGLISH);
        double angle = Math.toRadians(-7 + random.nextDouble() * 14);
        return draw(text.toUpperCase(TR), date, round, angle, random.nextLong(), request, Fonts.shared());
    }

    static BufferedImage draw(String text, String date, boolean round, double angle, long seed,
                              CommandRequest request, Fonts fonts) {
        BufferedImage stamp = round ? roundStamp(text, date, fonts) : rectStamp(text, date, fonts);
        wear(stamp, new Random(seed));

        Slip slip = new Slip(fonts, 700);
        if (request.from() != null) slip.text(fonts.italic(16f), "stamped by " + request.from()).space(2);
        // Rotate around the centre; the frame is the rotated size, so corners aren't cut off.
        int frameW = (int) Math.ceil(Math.abs(stamp.getWidth() * Math.cos(angle)) + Math.abs(stamp.getHeight() * Math.sin(angle)));
        int frameH = (int) Math.ceil(Math.abs(stamp.getWidth() * Math.sin(angle)) + Math.abs(stamp.getHeight() * Math.cos(angle)));
        Graphics2D g = slip.g();
        int cx = Slip.WIDTH / 2, cy = slip.y() + 10 + frameH / 2;
        var old = g.getTransform();
        g.translate(cx, cy);
        g.rotate(angle);
        g.drawImage(stamp, -stamp.getWidth() / 2, -stamp.getHeight() / 2, null);
        g.setTransform(old);
        slip.y(slip.y() + frameH + 20);
        return slip.finish();
    }

    private static BufferedImage rectStamp(String text, String date, Fonts fonts) {
        int w = 300;
        Font f = fit(fonts.black(54f), text, w - 56);
        BufferedImage img = canvas(w, 150);
        Graphics2D g = graphics(img);
        FontMetrics fm = g.getFontMetrics(f);
        int textH = fm.getAscent() - fm.getDescent();
        Font small = Slip.tracked(fonts.bold(14f), 0.3f);
        FontMetrics sm = g.getFontMetrics(small);
        int h = 26 + textH + 14 + sm.getAscent() + 24;
        img = canvas(w, h);
        g = graphics(img);
        g.setStroke(new BasicStroke(7f));
        g.draw(new RoundRectangle2D.Double(4, 4, w - 8, h - 8, 18, 18));
        g.setStroke(new BasicStroke(2f));
        g.draw(new RoundRectangle2D.Double(14, 14, w - 28, h - 28, 10, 10));
        g.setFont(f);
        int base = 26 + fm.getAscent() - fm.getDescent() / 2;
        g.drawString(text, (w - fm.stringWidth(text)) / 2, base);
        g.setFont(small);
        g.drawString(date, (w - sm.stringWidth(date)) / 2, base + 14 + sm.getAscent());
        g.dispose();
        return img;
    }

    private static BufferedImage roundStamp(String text, String date, Fonts fonts) {
        int d = 250;
        BufferedImage img = canvas(d, d);
        Graphics2D g = graphics(img);
        g.setStroke(new BasicStroke(7f));
        g.draw(new Ellipse2D.Double(5, 5, d - 10, d - 10));
        g.setStroke(new BasicStroke(2f));
        g.draw(new Ellipse2D.Double(17, 17, d - 34, d - 34));
        g.fillRect(40, d / 2 - 46, d - 80, 3);
        g.fillRect(40, d / 2 + 44, d - 80, 3);

        // The word in the middle band: one line, or two if it's long.
        String[] lines = text.contains(" ") && g.getFontMetrics(fonts.black(40f)).stringWidth(text) > d - 90
                ? text.split(" ", 2) : new String[]{text};
        float size = lines.length == 1 ? 44f : 30f;
        int bandW = d - 70;
        Font f = fonts.black(size);
        for (String line : lines) f = fit(f, line, bandW);
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int lineH = fm.getAscent() - fm.getDescent() + 6;
        int y = d / 2 - (lineH * lines.length) / 2 + fm.getAscent() - fm.getDescent();
        for (String line : lines) {
            g.drawString(line, (d - fm.stringWidth(line)) / 2, y);
            y += lineH;
        }
        Font small = Slip.tracked(fonts.bold(13f), 0.25f);
        g.setFont(small);
        FontMetrics sm = g.getFontMetrics();
        g.drawString(date, (d - sm.stringWidth(date)) / 2, d / 2 + 44 + 14 + sm.getAscent());
        star(g, d / 2, 46, 11);
        g.dispose();
        return img;
    }

    /** Knocks out speckles and patches of ink, like a real stamp pressed a little unevenly. */
    private static void wear(BufferedImage img, Random r) {
        int w = img.getWidth(), h = img.getHeight(), cell = 14;
        int gw = w / cell + 2, gh = h / cell + 2;
        double[] grid = new double[gw * gh];
        for (int i = 0; i < grid.length; i++) grid[i] = r.nextDouble();
        int white = Color.WHITE.getRGB();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((img.getRGB(x, y) & 0xFF) > 128) continue;
                double fx = (double) x / cell, fy = (double) y / cell;
                int ix = (int) fx, iy = (int) fy;
                double tx = fx - ix, ty = fy - iy;
                double blob = lerp(lerp(grid[iy * gw + ix], grid[iy * gw + ix + 1], tx),
                        lerp(grid[(iy + 1) * gw + ix], grid[(iy + 1) * gw + ix + 1], tx), ty);
                double chance = Math.max(0, blob - 0.62) * 1.6 + 0.04;
                if (r.nextDouble() < chance) img.setRGB(x, y, white);
            }
        }
    }

    private static double lerp(double a, double b, double t) {
        double s = t * t * (3 - 2 * t);
        return a + (b - a) * s;
    }

    private static void star(Graphics2D g, int cx, int cy, int r) {
        java.awt.Polygon p = new java.awt.Polygon();
        for (int k = 0; k < 10; k++) {
            double rad = k % 2 == 0 ? r : r * 0.45;
            double a = -Math.PI / 2 + k * Math.PI / 5;
            p.addPoint((int) Math.round(cx + Math.cos(a) * rad), (int) Math.round(cy + Math.sin(a) * rad));
        }
        g.fill(p);
    }

    private static Font fit(Font f, String text, int width) {
        BufferedImage tmp = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = tmp.createGraphics();
        Font cur = f;
        while (cur.getSize2D() > 16f && g.getFontMetrics(cur).stringWidth(text) > width) cur = cur.deriveFont(cur.getSize2D() - 2f);
        g.dispose();
        return cur;
    }

    private static BufferedImage canvas(int w, int h) {
        return new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
    }

    private static Graphics2D graphics(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(Color.BLACK);
        return g;
    }
}
