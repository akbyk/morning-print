package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/** /hashtag <tag>: the newest Mastodon post with that hashtag. Posts marked sensitive are skipped. */
@Component
public class HashtagCommand extends FeedCommand {

    private static final String SERVER = "https://mastodon.social";

    public HashtagCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "hashtag"; }
    @Override public String usage() { return "<tag>"; }
    @Override public String description() { return "the newest Mastodon post with a hashtag"; }
    @Override public int order() { return 39; }
    @Override String site() { return "Mastodon"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        String tag = request.args().replaceFirst("^#", "");
        if (!tag.matches("[\\p{L}\\p{N}\\p{M}_]{1,60}")) throw new CommandException("Send one hashtag, like this: /hashtag caturday");
        List<FeedClient.Item> posts;
        try {
            // "Newest" should mean it: ask again after a minute.
            posts = feeds.items(SERVER + "/tags/" + java.net.URLEncoder.encode(tag, StandardCharsets.UTF_8) + ".rss",
                    request.now().toLocalDateTime().truncatedTo(ChronoUnit.MINUTES));
        } catch (FeedClient.Missing e) {
            posts = List.of();
        }
        for (FeedClient.Item p : posts) {
            if (p.sensitive()) continue;
            List<String> text = FeedClient.paragraphs(p.html());
            BufferedImage img = picture(p);
            if (text.isEmpty() && img == null) continue;

            Slip slip = slip("#" + tag, 6000, request, fonts);
            String[] who = author(p.link());
            slip.text(fonts.bold(24f), who[0], 1);
            slip.text(fonts.regular(16f), who[1] + "  ·  " + p.published().atZone(request.now().getZone())
                    .format(DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)), 1).space(10);
            SlipBits.paragraphs(slip, fonts.regular(22f), text.subList(0, Math.min(20, text.size())));
            if (img != null) SlipBits.picture(slip, img, 1100, 1.2f);
            SlipBits.credit(slip, fonts, p.link().replaceFirst("^https?://", ""));
            return slip.finish();
        }
        throw new CommandException("No printable posts with #" + tag + " right now. Try another one.");
    }

    /** "https://sunny.garden/@Jiji/1178" → "@Jiji", "sunny.garden". Some servers write addresses differently. */
    static String[] author(String link) {
        String name = FeedClient.first(link, "/(?:@|users/)([^/@]+)");
        return new String[]{name == null ? FeedClient.host(link) : "@" + name, FeedClient.host(link)};
    }
}
