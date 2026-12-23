package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.Bookmarks;
import io.github.akbyk.morningprint.source.PepperClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.TreeMap;

/**
 * /pepper [next | episode page]: Pepper&amp;Carrot, one page at a time. It remembers where you are
 * (and where each friend is); naming a page jumps there.
 */
@Component
public class PepperCommand extends SiteCommand {

    private final PepperClient pepper;
    private final Bookmarks bookmarks;

    public PepperCommand(PepperClient pepper, Bookmarks bookmarks) {
        this.pepper = pepper;
        this.bookmarks = bookmarks;
    }

    @Override public String name() { return "pepper"; }
    @Override public String usage() { return "next|<episode> <page>"; }
    @Override public String description() { return "the next page of the webcomic Pepper&Carrot"; }
    @Override public int order() { return 36; }
    @Override String site() { return "peppercarrot.com"; }

    @Override
    BufferedImage print(CommandRequest request, Fonts fonts) {
        TreeMap<Integer, PepperClient.Episode> episodes = pepper.episodes(request.now().toLocalDate());
        String bookmark = "pepper" + (request.from() == null ? "" : ":" + request.from());
        int[] at = request.args().isBlank() || request.args().equalsIgnoreCase("next")
                ? next(episodes, bookmarks.get(bookmark).orElse(null)) : asked(episodes, request.args());

        PepperClient.Episode e = episodes.get(at[0]);
        BufferedImage img = pepper.page(e, at[1]);
        if (img == null) throw new IllegalStateException("page " + at[0] + "/" + at[1] + " didn't load");

        Slip slip = slip("PEPPER&CARROT", RIBBON + 600, request, fonts);
        slip.text(fonts.bold(24f), "Episode " + e.number() + ": " + e.title(), 2);
        slip.text(fonts.regular(17f), "Page " + at[1] + " of " + e.pages()).space(8);
        SlipBits.picture(slip, SlipBits.lighten(img), RIBBON, 1.15f);
        SlipBits.credit(slip, fonts, "Pepper&Carrot by David Revoy, CC BY 4.0, peppercarrot.com");
        BufferedImage out = slip.finish();
        bookmarks.put(bookmark, at[0] + " " + at[1]);  // last, so a failed page isn't skipped
        return out;
    }

    /** The page after the bookmark, passing over each episode's closing page of credits. */
    static int[] next(TreeMap<Integer, PepperClient.Episode> episodes, String bookmark) {
        if (bookmark == null) return new int[]{episodes.firstKey(), 1};
        String[] at = bookmark.split(" ");
        int episode = Integer.parseInt(at[0]), page = Integer.parseInt(at[1]) + 1;
        PepperClient.Episode current = episodes.get(episode);
        if (current != null && page < current.pages()) return new int[]{episode, page};
        Integer following = episodes.higherKey(episode);
        if (following == null) {
            throw new CommandException("You've read all of Pepper&Carrot so far! Start over with /pepper 1 1.");
        }
        return new int[]{following, 1};
    }

    static int[] asked(TreeMap<Integer, PepperClient.Episode> episodes, String args) {
        if (!args.strip().matches("\\d{1,3}(\\s+\\d{1,3})?")) {
            throw new CommandException("Send /pepper for the next page, or /pepper 3 2 for episode 3, page 2.");
        }
        String[] w = args.strip().split("\\s+");
        int episode = Integer.parseInt(w[0]), page = w.length > 1 ? Integer.parseInt(w[1]) : 1;
        PepperClient.Episode e = episodes.get(episode);
        if (e == null) throw new CommandException("There's no episode " + episode + " (they go up to " + episodes.lastKey() + ").");
        if (page < 1 || page > e.pages()) throw new CommandException("Episode " + episode + " has pages 1 to " + e.pages() + ".");
        return new int[]{episode, page};
    }
}
