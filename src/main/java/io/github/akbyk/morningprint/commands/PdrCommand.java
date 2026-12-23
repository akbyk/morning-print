package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.List;

/** /pdr: the newest essay from the Public Domain Review, with a QR code to read all of it. */
@Component
public class PdrCommand extends FeedCommand {

    private static final String FEED = "https://publicdomainreview.org/rss.xml";

    public PdrCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "pdr"; }
    @Override public String description() { return "the newest Public Domain Review essay"; }
    @Override public int order() { return 37; }
    @Override String site() { return "the Public Domain Review"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item e = hourly(FEED, request).stream().filter(i -> i.link().contains("/essay/")).findFirst().orElseThrow();
        BufferedImage img = picture(e);

        Slip slip = slip("PUBLIC DOMAIN REVIEW", 4000, request, fonts);
        title(slip, fonts, e.title());
        slip.text(fonts.regular(17f), day(e.published(), request)).space(8);
        if (img != null) SlipBits.picture(slip, img, 900, 1.3f);
        List<String> text = FeedClient.paragraphs(e.html());
        if (!text.isEmpty()) slip.text(fonts.regular(20f), text.getFirst(), 20).space(10);
        slip.dotted().space(4);
        SlipBits.qr(slip, fonts, e.link(), "Read the whole essay");
        SlipBits.credit(slip, fonts, "publicdomainreview.org");
        return slip.finish();
    }
}
