package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.Locale;

/** /qr <link or text> [small|medium|big]: a QR code with the text printed under it. */
@Component
public class QrCommand implements PrintCommand {

    @Override public String name() { return "qr"; }
    @Override public String usage() { return "<link or text> small|medium|big"; }
    @Override public String description() { return "a QR code"; }
    @Override public int order() { return 40; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String args = request.args();
        int module = 8; // medium
        String label = "MEDIUM";
        int lastSpace = args.lastIndexOf(' ');
        String lastWord = (lastSpace < 0 ? args : args.substring(lastSpace + 1)).toLowerCase(Locale.ROOT);
        int size = switch (lastWord) {
            case "small", "s", "küçük", "kucuk" -> 4;
            case "medium", "m", "orta" -> 8;
            case "big", "large", "l", "b", "büyük", "buyuk" -> 14;
            default -> -1;
        };
        if (size > 0 && lastSpace > 0) {
            module = size;
            args = args.substring(0, lastSpace).strip();
            label = size == 4 ? "SMALL" : size == 8 ? "MEDIUM" : "BIG";
        }
        if (args.isBlank()) {
            throw new CommandException("Send it like this: /qr https://example.com big (sizes: small, medium, big)");
        }
        if (args.length() > 1200) {
            throw new CommandException("That's too long for a QR code (" + args.length() + " characters, keep it under 1200).");
        }
        return draw(args, module, label, request, Fonts.shared());
    }

    static BufferedImage draw(String content, int module, String label, CommandRequest request, Fonts fonts) {
        BufferedImage code;
        try {
            code = QrImages.qr(content, module, Slip.CONTENT - 20);
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        }
        Slip slip = new Slip(fonts, code.getHeight() + 800);
        slip.header("QR · " + label, request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "from " + request.from()).space(4);
        slip.space(6);
        slip.stamp(code, (Slip.WIDTH - code.getWidth()) / 2, slip.y());
        slip.space(code.getHeight() + 14);
        slip.y(slip.drawText(fonts.regular(18f), content, Slip.MARGIN, slip.y(), Slip.CONTENT, 4, true) + 6);
        return slip.finish();
    }
}
