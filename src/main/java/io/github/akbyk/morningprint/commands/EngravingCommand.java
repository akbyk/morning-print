package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.List;
import java.util.Random;

/** /engraving: one of the latest Victorian engravings from oldbookillustrations.com, picked at random. */
@Component
public class EngravingCommand extends FeedCommand {

    private static final String FEED = "https://www.oldbookillustrations.com/illustrations/feed/";
    private final Random random = new SecureRandom();

    public EngravingCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "engraving"; }
    @Override public String description() { return "a random engraving from a Victorian book"; }
    @Override public int order() { return 38; }
    @Override String site() { return "Old Book Illustrations"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        List<FeedClient.Item> all = daily(FEED, request);
        FeedClient.Item e = all.get(random.nextInt(all.size()));

        // The feed only carries a 220 px thumbnail; the page's structured data has the real picture.
        String page = feeds.fetch(e.link());
        String url = FeedClient.first(page, "\"image\":\\s*\"(https?:[^\"]+)\"");
        BufferedImage img = url == null ? null : feeds.image(url.replace("\\/", "/"));
        if (img == null) img = needed(picture(e));

        Slip slip = slip("ENGRAVING", 5000, request, fonts);
        SlipBits.picture(slip, img, 2400, 1.4f);
        title(slip, fonts, e.title());
        String caption = FeedClient.plain(e.html());
        if (!caption.isEmpty()) slip.text(fonts.italic(19f), caption, 8).space(6);
        String book = FeedClient.first(page, "\"@type\":\\s*\"Book\",\\s*\"name\":\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
        String year = FeedClient.first(page, "\"datePublished\":\\s*\"(\\d{4})");
        if (book != null) {
            slip.text(fonts.regular(16f), "From " + FeedClient.plain(book.replace("\\/", "/").replace("\\\"", "\""))
                    + (year == null ? "" : ", " + year), 3).space(6);
        }
        SlipBits.credit(slip, fonts, "oldbookillustrations.com");
        return slip.finish();
    }
}
