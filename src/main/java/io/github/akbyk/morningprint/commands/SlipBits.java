package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;

/** Pieces shared by the card commands: checkboxes, fill-in lines, section labels, QR codes. */
final class SlipBits {

    private SlipBits() {}

    /** A small spaced-out bold label, like "INGREDIENTS". */
    static void label(Slip slip, Fonts fonts, String text) {
        slip.text(Slip.tracked(fonts.black(16f), 0.15f), text).space(6);
    }

    /**
     * A checklist row: an empty box, the text (wrapped), and optionally something right-aligned
     * on the first line (a song's length).
     */
    static void checkItem(Slip slip, Font f, String text, String right) {
        Graphics2D g = slip.g();
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int box = 16, indent = 28;
        int rowTop = slip.y();
        int rightW = right == null ? 0 : fm.stringWidth(right) + 12;
        g.setStroke(new BasicStroke(2f));
        g.drawRect(Slip.MARGIN + 1, rowTop + (fm.getAscent() - box) / 2 + 2, box, box);
        int after = slip.drawText(f, text, Slip.MARGIN + indent, rowTop, Slip.CONTENT - indent - rightW, 3, false);
        if (right != null) g.drawString(right, Slip.MARGIN + Slip.CONTENT - fm.stringWidth(right), rowTop + fm.getAscent());
        slip.y(after + 6);
    }

    /** "Label ______________" across the slip, to fill in with a pen. */
    static void writeLine(Slip slip, Fonts fonts, String label) {
        int rowTop = slip.y();
        int after = slip.drawText(fonts.bold(18f), label, Slip.MARGIN, rowTop, 140, 1, false);
        Graphics2D g = slip.g();
        g.setStroke(new BasicStroke(1.5f));
        g.drawLine(Slip.MARGIN + 150, after - 4, Slip.MARGIN + Slip.CONTENT, after - 4);
        slip.y(after + 14);
    }

    /** "Label ☆☆☆☆☆" with five empty stars to colour in. */
    static void ratingRow(Slip slip, Fonts fonts, String label) {
        int rowTop = slip.y();
        int after = slip.drawText(fonts.bold(18f), label, Slip.MARGIN, rowTop, 140, 1, false);
        BookCommand.stars(slip, 0, Slip.MARGIN + 150, rowTop - 2);
        slip.y(Math.max(after, rowTop + 22) + 12);
    }

    /** A centered QR code with a caption under it. */
    static void qr(Slip slip, Fonts fonts, String url, String caption) {
        if (url == null) return;
        BufferedImage qr = QrImages.qr(url, 4, 200);
        slip.stamp(qr, (Slip.WIDTH - qr.getWidth()) / 2, slip.y());
        slip.space(qr.getHeight() + 6).centered(fonts.italic(15f), caption).space(4);
    }

    /** A dithered picture across the whole paper (576 px), with a contrast boost: 1 = none, 1.8 = line art. */
    static void picture(Slip slip, BufferedImage img, int maxHeight, float contrast) {
        slip.space(slip.photo(img, 0, slip.y(), Slip.WIDTH, maxHeight, contrast) + 12);
    }

    /** Turned 90° clockwise. */
    static BufferedImage sideways(BufferedImage img) {
        BufferedImage out = new BufferedImage(img.getHeight(), img.getWidth(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = Slip.sheet(out);
        g.translate(img.getHeight(), 0);
        g.rotate(Math.PI / 2);
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return out;
    }

    /** Lightens a dark painting, which would print as a black block; brighter pictures come back as they are. */
    static BufferedImage lighten(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight(), all = 0;
        int[] count = new int[256];
        for (int y = 0; y < h; y += 4) {
            for (int x = 0; x < w; x += 4) {
                int rgb = img.getRGB(x, y);
                count[(((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000]++;
                all++;
            }
        }
        int median = 0;
        for (int seen = count[0]; seen < all / 2; seen += count[median]) median++;
        if (median > 110) return img;
        // The curve that brings the middle tone up to a light grey, within reason.
        double gamma = Math.max(0.4, Math.log(120 / 255.0) / Math.log(Math.max(1, median) / 255.0));
        int[] curve = new int[256];
        for (int i = 0; i < 256; i++) curve[i] = (int) Math.round(255 * Math.pow(i / 255.0, gamma));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = img.getRGB(x, y);
                out.setRGB(x, y, curve[(rgb >> 16) & 0xFF] << 16 | curve[(rgb >> 8) & 0xFF] << 8 | curve[rgb & 0xFF]);
            }
        }
        return out;
    }

    /** The small line at the bottom that says where it came from. */
    static void credit(Slip slip, Fonts fonts, String text) {
        slip.text(fonts.regular(13f), text).space(2);
    }

    /** Paragraphs with a little air between them. */
    static void paragraphs(Slip slip, Font f, List<String> paragraphs) {
        for (String p : paragraphs) slip.text(f, p).space(9);
    }

    /** 142 → "2 h 22 min". */
    static String runtime(int minutes) {
        return minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min";
    }

    /** 225000 → "3:45". */
    static String mmss(int ms) {
        int s = Math.round(ms / 1000f);
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }
}
