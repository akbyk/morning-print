package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.FeedClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** /lowtech: the opening of a random Low-tech Magazine article. */
@Component
public class LowtechCommand extends FeedCommand {

    private static final String FEED = "https://solar.lowtechmagazine.com/posts/index.xml";
    private final Random random = new SecureRandom();

    public LowtechCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "lowtech"; }
    @Override public String description() { return "the opening of a random Low-tech Magazine article"; }
    @Override public int order() { return 37; }
    @Override String site() { return "Low-tech Magazine (its solar-powered server goes offline when it's cloudy)"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        // Announcements about their own books aren't articles.
        List<FeedClient.Item> articles = daily(FEED, request).stream()
                .filter(i -> !i.title().matches("(?i).*low-tech magazine.*")).toList();
        FeedClient.Item a = articles.get(random.nextInt(articles.size()));
        BufferedImage img = picture(a);

        Slip slip = slip("LOW-TECH MAGAZINE", 5000, request, fonts);
        title(slip, fonts, a.title());
        slip.text(fonts.regular(17f), day(a.published(), request)).space(8);
        if (img != null) SlipBits.picture(slip, img, 900, 1f);  // already dithered, so no extra contrast
        SlipBits.paragraphs(slip, fonts.regular(20f), opening(FeedClient.paragraphs(a.html())));
        slip.dotted().space(4);
        SlipBits.qr(slip, fonts, a.link(), "Read on (if the sun is out)");
        SlipBits.credit(slip, fonts, "solar.lowtechmagazine.com");
        return slip.finish();
    }

    /** Whole paragraphs from the start, about 1,000 characters of them. */
    static List<String> opening(List<String> paragraphs) {
        List<String> out = new ArrayList<>();
        int length = 0;
        for (String p : paragraphs) {
            if (!out.isEmpty() && length + p.length() > 1000) break;
            out.add(p);
            length += p.length();
        }
        return out;
    }
}
