package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.List;

/** /hn: the five best Hacker News stories right now, each with its points and a small QR code. */
@Component
public class HnCommand extends FeedCommand {

    private static final String FEED = "https://hnrss.org/best";
    private static final int STORIES = 5;

    public HnCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "hn"; }
    @Override public String description() { return "the top five Hacker News stories, with QR codes"; }
    @Override public int order() { return 39; }
    @Override String site() { return "Hacker News"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        List<FeedClient.Item> stories = hourly(FEED, request);
        Slip slip = slip("HACKER NEWS", 2500, request, fonts);
        int n = 0;
        for (FeedClient.Item s : stories.subList(0, Math.min(STORIES, stories.size()))) {
            // The discussion page: a short address makes a small code, and it links to the article too.
            BufferedImage qr = QrImages.qr(s.comments() == null ? s.link() : s.comments(), 3, 110);
            int top = slip.y(), textW = Slip.CONTENT - 110 - 16;
            slip.stamp(qr, Slip.WIDTH - Slip.MARGIN - qr.getWidth(), top + 2);
            slip.drawText(fonts.black(26f), String.valueOf(++n), Slip.MARGIN, top - 3, 30, 1, false);
            int y = slip.drawText(fonts.bold(21f), s.title(), Slip.MARGIN + 30, top, textW - 30, 4, false);
            String points = FeedClient.first(s.html(), "Points: (\\d+)");
            y = slip.drawText(fonts.regular(16f), (points == null ? "" : points + " points  ·  ") + FeedClient.host(s.link()),
                    Slip.MARGIN + 30, y + 3, textW - 30, 1, false);
            slip.y(Math.max(y, top + qr.getHeight()) + 18);
        }
        SlipBits.credit(slip, fonts, "news.ycombinator.com, via hnrss.org");
        return slip.finish();
    }
}
