package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

/** /closet: the newest curiosity from Futility Closet. */
@Component
public class ClosetCommand extends FeedCommand {

    private static final String FEED = "https://feeds.feedburner.com/FutilityCloset";

    public ClosetCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "closet"; }
    @Override public String description() { return "the newest curiosity from Futility Closet"; }
    @Override public int order() { return 37; }
    @Override String site() { return "Futility Closet"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item p = hourly(FEED, request).getFirst();
        BufferedImage img = picture(p);

        Slip slip = slip("FUTILITY CLOSET", 9000, request, fonts);
        title(slip, fonts, p.title());
        slip.space(4);
        if (img != null && img.getWidth() >= 200) SlipBits.picture(slip, img, 900, 1.3f);
        SlipBits.paragraphs(slip, fonts.regular(20f), FeedClient.paragraphs(p.html()).stream()
                .filter(t -> !t.contains("appeared first on")).limit(40).toList());
        SlipBits.credit(slip, fonts, "futilitycloset.com");
        return slip.finish();
    }
}
