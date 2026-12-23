package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Old newspaper comics from Wikimedia Commons for /oldcomic. Commons limits how often one address
 * may ask, so each category's list of files is kept until the server restarts.
 */
@Component
public class CommonsClient {

    private static final String API = "https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2";
    /** In the US, anything published before 1931 is in the public domain. */
    private static final int LAST_FREE_YEAR = 1930;
    private static final int MIN_WIDTH = 700;

    /** @param page the file's page on Commons */
    public record Strip(String title, String year, BufferedImage image, String page) {}

    private final Map<String, List<String>> files = new ConcurrentHashMap<>();
    private final Random random = new SecureRandom();
    private final Function<String, Json.Node> json;
    private final Function<String, BufferedImage> images;

    public CommonsClient() {
        this(Web::json, Web::image);
    }

    CommonsClient(Function<String, Json.Node> json, Function<String, BufferedImage> images) {
        this.json = json;
        this.images = images;
    }

    public Strip krazyKat() {
        return pick("Krazy Kat comics", null);
    }

    /** Nemo's files are sorted by year, 1905 to 1911; many have no date of their own. */
    public Strip littleNemo() {
        int year = 1905 + random.nextInt(7);
        return pick("Little Nemo in Slumberland, " + year, String.valueOf(year));
    }

    private Strip pick(String category, String categoryYear) {
        List<String> titles = new ArrayList<>(files.computeIfAbsent(category, this::list));
        Collections.shuffle(titles, random);
        // Ask about a handful at once: some are too small, too new, or not a strip at all.
        titles = titles.subList(0, Math.min(20, titles.size()));
        if (titles.isEmpty()) throw new IllegalStateException("nothing in " + category);
        Json.Node pages = json.apply(API + "&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiurlwidth=1280"
                + "&iiextmetadatafilter=DateTimeOriginal%7CLicenseShortName&titles=" + Web.enc(String.join("|", titles)))
                .get("query").get("pages");
        for (Json.Node p : pages.list()) {
            Json.Node info = p.get("imageinfo").at(0);
            String year = freeYear(info, categoryYear);
            if (year == null) continue;
            BufferedImage image = images.apply(info.get("thumburl").text(info.get("url").text()));
            if (image == null) throw new IllegalStateException("Commons didn't send the picture");
            return new Strip(p.get("title").text("").replaceFirst("^File:", "").replaceFirst("\\.\\w+$", ""),
                    year, image, info.get("descriptionurl").text());
        }
        throw new IllegalStateException("no usable strip in this handful");
    }

    private List<String> list(String category) {
        List<String> out = new ArrayList<>();
        for (Json.Node m : json.apply(API + "&list=categorymembers&cmtype=file&cmlimit=500&cmtitle="
                + Web.enc("Category:" + category)).get("query").get("categorymembers").list()) {
            String t = m.get("title").text("");
            if (wholeStrip(t)) out.add(t);
        }
        if (out.isEmpty()) throw new IllegalStateException("Commons listed nothing in " + category);
        return List.copyOf(out);
    }

    /**
     * No cut-outs, videos or scanned books. Nemo's full pages in English are all named
     * "Little Nemo 1907-01-06.jpg"; other names there are single panels and foreign editions.
     */
    static boolean wholeStrip(String title) {
        if (title.contains("Nemo")) return title.matches("(?i)File:Little Nemo \\d{4}-\\d{2}-\\d{2}\\.(jpe?g|png)");
        return title.matches("(?i).*\\.(jpe?g|png|gif)") && !title.matches("(?i).*(nemo|detail|panel|crop|half|circle|mural).*");
    }

    /** The strip's year if it's big enough and certainly in the public domain, otherwise null. */
    static String freeYear(Json.Node info, String categoryYear) {
        Long width = info.get("width").asLong();
        if (width == null || width < MIN_WIDTH) return null;
        Json.Node meta = info.get("extmetadata");
        if (!meta.get("LicenseShortName").get("value").text("").toLowerCase(java.util.Locale.ROOT).startsWith("public domain")) return null;
        String date = Web.plain(meta.get("DateTimeOriginal").get("value").text());
        String year = Web.first(date, "((?:18|19|20)\\d{2})");
        if (year == null) year = categoryYear;
        return year == null || Integer.parseInt(year) > LAST_FREE_YEAR ? null : year;
    }
}
