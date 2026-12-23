package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.List;

/**
 * /tomorrow: today's flash story from 365 Tomorrows. The licence (CC BY-NC-ND) asks for the text
 * unchanged, so it's printed whole or not at all.
 */
@Component
public class TomorrowCommand extends FeedCommand {

    private static final String FEED = "https://365tomorrows.com/feed/";

    public TomorrowCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "tomorrow"; }
    @Override public String description() { return "today's science fiction flash story"; }
    @Override public int order() { return 37; }
    @Override String site() { return "365tomorrows.com"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item s = hourly(FEED, request).getFirst();
        List<String> story = story(feeds.fetch(s.link()));  // the feed only carries the beginning
        String author = s.author();
        if (story.getFirst().startsWith("Author:")) {
            author = story.getFirst().substring(7).strip();
            story = story.subList(1, story.size());
        }
        if (story.isEmpty() || String.join("", story).length() > 9000) throw new IllegalStateException("that isn't a flash story");

        Slip slip = slip("365 TOMORROWS", 12000, request, fonts);
        title(slip, fonts, s.title());
        slip.text(fonts.italic(20f), "by " + author).space(10);
        SlipBits.paragraphs(slip, fonts.regular(20f), story);
        slip.space(4);
        SlipBits.credit(slip, fonts, s.link().replaceFirst("^https?://", ""));
        SlipBits.credit(slip, fonts, "By " + author + ", 365tomorrows.com, CC BY-NC-ND 3.0");
        return slip.finish();
    }

    static List<String> story(String page) {
        String body = FeedClient.first(page, "<div class=\"entry-content\">(.*?)</div>\\s*<div class=\"et_post_meta_wrapper\"");
        if (body == null) throw new IllegalStateException("365tomorrows.com changed its pages");
        return FeedClient.paragraphs(body);
    }
}
