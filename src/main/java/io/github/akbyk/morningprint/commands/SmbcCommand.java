package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

/** /smbc: today's Saturday Morning Breakfast Cereal. Tall strips print as a long ribbon. */
@Component
public class SmbcCommand extends FeedCommand {

    private static final String FEED = "https://www.smbc-comics.com/comic/rss";

    public SmbcCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "smbc"; }
    @Override public String description() { return "today's SMBC comic, long if it needs to be"; }
    @Override public int order() { return 36; }
    @Override String site() { return "smbc-comics.com"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item c = hourly(FEED, request).stream().filter(i -> !i.images().isEmpty()).findFirst().orElseThrow();
        BufferedImage img = needed(picture(c));

        Slip slip = slip("SMBC", RIBBON + 1000, request, fonts);
        title(slip, fonts, c.title().replaceFirst("^Saturday Morning Breakfast Cereal - ", ""));
        slip.text(fonts.regular(17f), day(c.published(), request)).space(8);
        SlipBits.picture(slip, img, RIBBON, 1.5f);
        String hover = FeedClient.first(c.html(), "Hovertext:(.*?)</p>");
        if (hover != null) slip.text(fonts.italic(20f), FeedClient.plain(hover), 20).space(8);
        SlipBits.credit(slip, fonts, "SMBC by Zach Weinersmith, smbc-comics.com");
        return slip.finish();
    }
}
