package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.TreeMap;

/** Pages of David Revoy's webcomic Pepper&amp;Carrot for /pepper. */
@Component
public class PepperClient {

    private static final String SOURCES = "https://www.peppercarrot.com/0_sources/";

    /** @param pages how many there are, the last one being the credits */
    public record Episode(int number, String folder, int pages) {
        /** "ep39_The-Tavern" → "The Tavern". */
        public String title() { return folder.replaceFirst("^ep\\d+_", "").replace('-', ' '); }
    }

    private Object fetchedFor;
    private TreeMap<Integer, Episode> episodes;

    /** All English episodes by number, fetched once per period (pass the date). */
    public synchronized TreeMap<Integer, Episode> episodes(Object period) {
        if (episodes == null || !period.equals(fetchedFor)) {
            try {
                episodes = parse(Web.json(SOURCES + "episodes.json"));
                fetchedFor = period;
            } catch (RuntimeException e) {
                if (episodes == null) throw e;
            }
        }
        return episodes;
    }

    static TreeMap<Integer, Episode> parse(Json.Node root) {
        TreeMap<Integer, Episode> out = new TreeMap<>();
        for (Json.Node n : root.list()) {
            String folder = n.get("name").text("");
            String number = Web.first(folder, "^ep(\\d+)_");
            Long pages = n.get("total_pages").asLong();
            boolean english = n.get("translated_languages").list().stream().anyMatch(l -> "en".equals(l.text()));
            if (number != null && pages != null && english) {
                int ep = Integer.parseInt(number);
                out.put(ep, new Episode(ep, folder, pages.intValue()));
            }
        }
        if (out.isEmpty()) throw new IllegalStateException("peppercarrot.com sent no episodes");
        return out;
    }

    /** The page's picture (1200 px wide), or null if it can't be loaded. */
    public BufferedImage page(Episode e, int page) {
        return Web.image(url(e, page));
    }

    static String url(Episode e, int page) {
        return String.format("%s%s/low-res/en_Pepper-and-Carrot_by-David-Revoy_E%02dP%02d.jpg", SOURCES, e.folder(), e.number(), page);
    }
}
