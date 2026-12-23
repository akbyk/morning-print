package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.CommonsClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.Random;

/** /oldcomic [krazy|nemo]: a random newspaper strip from before 1931, from Wikimedia Commons. */
@Component
public class OldComicCommand extends SiteCommand {

    private final CommonsClient commons;
    private final Random random = new SecureRandom();

    public OldComicCommand(CommonsClient commons) {
        this.commons = commons;
    }

    @Override public String name() { return "oldcomic"; }
    @Override public String usage() { return "krazy|nemo"; }
    @Override public String description() { return "a random old Krazy Kat or Little Nemo strip"; }
    @Override public int order() { return 36; }
    @Override String site() { return "Wikimedia Commons"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        String which = request.args().isBlank() ? (random.nextBoolean() ? "krazy" : "nemo") : request.words()[0];
        if (!which.equals("krazy") && !which.equals("nemo")) throw new CommandException("Send /oldcomic krazy or /oldcomic nemo.");
        boolean nemo = which.equals("nemo");
        CommonsClient.Strip s = nemo ? commons.littleNemo() : commons.krazyKat();
        BufferedImage img = s.image();
        // A whole colour page of Nemo turns to mud on 576 dots, so print its last row, large.
        boolean cropped = nemo && img.getHeight() > img.getWidth();
        if (cropped) img = lastRow(img);
        if (img.getWidth() > img.getHeight() * 1.3) img = SlipBits.sideways(img);

        Slip slip = slip(nemo ? "LITTLE NEMO" : "KRAZY KAT", 6000, request, fonts);
        SlipBits.picture(slip, img, 4500, nemo ? 1.5f : 1.7f);
        slip.text(fonts.bold(22f), nemo ? "Little Nemo in Slumberland" : "Krazy Kat").space(2);
        slip.text(fonts.italic(18f), "by " + (nemo ? "Winsor McCay" : "George Herriman") + ", " + s.year()
                + (cropped ? " (the page's last panels)" : "")).space(8);
        SlipBits.credit(slip, fonts, "Public domain, from Wikimedia Commons: " + s.title());
        return slip.finish();
    }

    /** Cuts at the lightest line (the gap between two rows of panels) in the lower part of the page. */
    static BufferedImage lastRow(BufferedImage page) {
        int h = page.getHeight(), w = page.getWidth(), cut = h * 2 / 3;
        long best = -1;
        for (int y = h * 60 / 100; y < h * 80 / 100; y++) {
            long light = 0;
            for (int x = 0; x < w; x += 2) {
                int rgb = page.getRGB(x, y);
                light += ((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF);
            }
            if (light > best) {
                best = light;
                cut = y;
            }
        }
        return page.getSubimage(0, cut, w, h - cut);
    }
}
