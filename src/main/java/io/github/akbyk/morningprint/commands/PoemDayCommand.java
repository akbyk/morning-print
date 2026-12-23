package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.source.FeedClient;
import io.github.akbyk.morningprint.source.PoemClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** /poemday: the Poetry Foundation's poem of the day, laid out like /poem. */
@Component
public class PoemDayCommand extends FeedCommand {

    private static final String FEED = "https://www.poetryfoundation.org/rss/poemoftheday";
    private static final int MAX_LINES = 120;

    public PoemDayCommand(FeedClient feeds) { super(feeds); }

    @Override public String name() { return "poemday"; }
    @Override public String description() { return "the Poetry Foundation's poem of the day"; }
    @Override public int order() { return 37; }
    @Override String site() { return "the Poetry Foundation"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        FeedClient.Item p = hourly(FEED, request).stream().filter(i -> !lines(i.html()).isEmpty()).findFirst().orElseThrow();
        return PoemCommand.draw(poem(p.title(), p.html()), "Poem of the day, poetryfoundation.org", request, fonts);
    }

    /** The feed's titles read "Title by Poet". */
    static PoemClient.Poem poem(String title, String html) {
        int by = title.lastIndexOf(" by ");
        List<String> lines = lines(html);
        if (lines.size() > MAX_LINES) {
            lines = new ArrayList<>(lines.subList(0, MAX_LINES));
            lines.addAll(List.of("", "(It goes on at poetryfoundation.org)"));
        }
        return new PoemClient.Poem(by < 0 ? title : title.substring(0, by), by < 0 ? "Anonymous" : title.substring(by + 4), lines);
    }

    /** One entry per line of verse, "" between stanzas. The notes after the poem are left out. */
    static List<String> lines(String html) {
        List<String> out = new ArrayList<>();
        for (String stanza : FeedClient.paragraphs(html.replaceFirst("(?is)<h3>.*", ""))) {
            if (!out.isEmpty()) out.add("");
            out.addAll(List.of(stanza.split("\n")));
        }
        return out;
    }
}
