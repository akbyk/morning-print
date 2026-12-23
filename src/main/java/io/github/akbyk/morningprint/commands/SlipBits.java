package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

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
