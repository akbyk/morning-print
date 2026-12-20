package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Graphics2D;
import java.awt.geom.Area;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/**
 * /ticket Movie Night | Sat 27 Dec 20:00 | Alaz's place
 * A ticket with a logo, seat, barcode and tear-off stub. The logo is the photo the command was
 * sent with (put the command in the photo's caption), or else resources/images/ticket-logo.png.
 */
@Component
public class TicketCommand implements PrintCommand {

    private final Random random = new SecureRandom();
    private final BufferedImage defaultLogo = loadDefaultLogo();

    @Override public String name() { return "ticket"; }
    @Override public String usage() { return "<event> | <when> | <where> (send as a photo caption to add a logo)"; }
    @Override public String description() { return "a ticket with seat, barcode and stub"; }
    @Override public int order() { return 80; }

    @Override
    public BufferedImage render(CommandRequest request) {
        List<String> parts = new ArrayList<>(Arrays.stream(request.args().split("[|\\n]"))
                .map(String::strip).filter(s -> !s.isEmpty()).toList());
        if (parts.isEmpty()) {
            throw new CommandException("Send it like this: /ticket Movie Night | Sat 27 Dec 20:00 | Alaz's place\n"
                    + "Tip: send it as the caption of a photo to use that photo as the logo.");
        }
        String row = String.valueOf((char) ('A' + random.nextInt(11)));
        int seat = 1 + random.nextInt(30);
        String number = String.format("%06d", random.nextInt(1_000_000));
        BufferedImage logo = request.photo() != null ? request.photo() : defaultLogo;
        return draw(parts.get(0), parts.size() > 1 ? parts.get(1) : null, parts.size() > 2 ? parts.get(2) : null,
                logo, row, seat, number, request, Fonts.shared());
    }

    static BufferedImage draw(String event, String when, String where, BufferedImage logo,
                              String row, int seat, String number, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 1800);
        Graphics2D g = slip.g();
        int x0 = Slip.MARGIN + 2, w = Slip.CONTENT - 4, pad = 24;
        int top = slip.y() + 4;

        int y = slip.drawText(Slip.tracked(fonts.black(15f), 0.35f), "ADMIT ONE", x0, top + 18, w, 1, true) + 14;

        int logoH = 0, textX = x0 + pad;
        if (logo != null) {
            logoH = slip.photo(logo, x0 + pad, y, 130, 130);
            textX = x0 + pad + 148;
        }
        int textW = x0 + w - pad - textX;
        int eventBottom = slip.drawText(fonts.black(38f), event, textX, y - 4, textW, 3, false);
        y = Math.max(y + logoH, eventBottom) + 18;

        // Date and place.
        List<String[]> info = new ArrayList<>();
        if (when != null) info.add(new String[]{"WHEN", when});
        if (where != null) info.add(new String[]{"WHERE", where});
        y = fields(slip, fonts, info, x0 + pad, y, w - 2 * pad, 2) + 12;
        y = fields(slip, fonts, List.of(new String[]{"ROW", row}, new String[]{"SEAT", String.valueOf(seat)},
                new String[]{"TICKET", "No. " + number}), x0 + pad, y, w - 2 * pad, 1) + 18;

        BufferedImage bars = QrImages.barcode(number, 3, 64, w - 2 * pad);
        slip.stamp(bars, (Slip.WIDTH - bars.getWidth()) / 2, y);
        y += bars.getHeight() + 4;
        y = slip.drawText(fonts.regular(14f), number, x0, y, w, 1, true);
        if (request.from() != null) y = slip.drawText(fonts.italic(15f), "issued by " + request.from(), x0, y + 4, w, 1, true);

        // Tear-off stub.
        int tear = y + 22;
        y = tear + 20;
        y = slip.drawText(Slip.tracked(fonts.black(13f), 0.35f), "ADMIT ONE", x0, y, w, 1, true) + 4;
        y = slip.drawText(fonts.bold(22f), event, x0 + pad, y, w - 2 * pad, 1, true);
        y = slip.drawText(fonts.regular(15f), "ROW " + row + "  ·  SEAT " + seat + "  ·  No. " + number,
                x0, y + 2, w, 1, true);
        int bottom = y + 18;

        // Ticket outline with half-circle notches at the tear line, then the perforation.
        int notch = 14;
        Area shape = new Area(new RoundRectangle2D.Double(x0, top, w, bottom - top, 26, 26));
        shape.subtract(new Area(new Ellipse2D.Double(x0 - notch, tear - notch, notch * 2, notch * 2)));
        shape.subtract(new Area(new Ellipse2D.Double(x0 + w - notch, tear - notch, notch * 2, notch * 2)));
        g.setStroke(new BasicStroke(3f));
        g.draw(shape);
        g.setStroke(new BasicStroke(1f));
        for (int x = x0 + notch + 8; x < x0 + w - notch - 8; x += 12) g.fillRect(x, tear - 1, 6, 3);

        slip.y(bottom + 10);
        return slip.finish();
    }

    /** Labelled values side by side, e.g. ROW / SEAT / TICKET. Returns the y below them. */
    private static int fields(Slip slip, Fonts fonts, List<String[]> fields, int x, int y, int width, int maxLines) {
        if (fields.isEmpty()) return y;
        int colW = width / fields.size();
        int bottom = y;
        for (int i = 0; i < fields.size(); i++) {
            int cx = x + i * colW;
            int after = slip.drawText(Slip.tracked(fonts.bold(12f), 0.2f), fields.get(i)[0], cx, y, colW - 10, 1, false);
            after = slip.drawText(fonts.bold(21f), fields.get(i)[1], cx, after + 1, colW - 10, maxLines, false);
            bottom = Math.max(bottom, after);
        }
        return bottom;
    }

    private static BufferedImage loadDefaultLogo() {
        try (InputStream in = TicketCommand.class.getResourceAsStream("/images/ticket-logo.png")) {
            return in == null ? null : ImageIO.read(in);
        } catch (IOException e) {
            return null;
        }
    }
}
