package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

/** /dino: today's Dinosaur Comics, turned sideways so all six panels print long and readable. */
@Component
public class DinoCommand extends FeedCommand {

    private static final String FEED = "https://www.qwantz.com/rssfeed.php";

    public DinoCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "dino"; }
    @Override public String description() { return "today's Dinosaur Comics"; }
    @Override public int order() { return 36; }
    @Override String site() { return "qwantz.com"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item c = daily(FEED, request).stream().filter(i -> comic(i) != null).findFirst().orElseThrow();
        BufferedImage img = needed(feeds.image(comic(c)));

        Slip slip = slip("DINOSAUR COMICS", RIBBON + 1000, request, fonts);
        title(slip, fonts, c.title());
        slip.text(fonts.regular(17f), day(c.published(), request)).space(8);
        SlipBits.picture(slip, img.getWidth() > img.getHeight() ? SlipBits.sideways(img) : img, RIBBON, 1.5f);
        String hover = FeedClient.first(c.html(), "class=\"comic\" title=\"([^\"]*)\"");
        if (hover != null) slip.text(fonts.italic(20f), FeedClient.plain(hover), 20).space(8);
        SlipBits.credit(slip, fonts, "Dinosaur Comics by Ryan North, qwantz.com");
        return slip.finish();
    }

    private static String comic(FeedClient.Item i) {
        return i.images().stream().filter(u -> u.contains("/comics/")).findFirst()
                .map(u -> u.replaceFirst("^http:", "https:")).orElse(null);
    }
}
