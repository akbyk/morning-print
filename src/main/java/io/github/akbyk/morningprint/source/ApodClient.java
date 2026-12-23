package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.text.BreakIterator;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.function.Function;

/**
 * NASA's Astronomy Picture of the Day for /apod, from science.nasa.gov (no key).
 * It replaced api.nasa.gov/planetary/apod, which NASA retired in December 2026.
 */
@Component
public class ApodClient {

    private static final String API = "https://science.nasa.gov/wp-json/wp/v2/apod-basic";
    private static final DateTimeFormatter YYMMDD = DateTimeFormatter.ofPattern("yyMMdd");
    private static final LocalDate FIRST = LocalDate.of(1995, 6, 16);
    /** NASA's day, not Istanbul's: at breakfast in Turkey the newest picture is still "yesterday's". */
    private static final ZoneId NASA = ZoneId.of("America/New_York");

    /**
     * @param image the picture, or a frame of the video; null if it couldn't be loaded
     * @param url   the video when there is one, otherwise the picture's page
     */
    public record Picture(String title, LocalDate date, String explanation, String credit,
                          boolean video, BufferedImage image, String url) {}

    private final Function<String, Web.Page> pages;
    private final Function<String, BufferedImage> images;
    private volatile Picture today;

    public ApodClient() {
        this(url -> Web.get(url, Web.BOT_UA), Web::image);
    }

    ApodClient(Function<String, Web.Page> pages, Function<String, BufferedImage> images) {
        this.pages = pages;
        this.images = images;
    }

    /** @param day "" for the newest picture, or a date like 2024-04-08 */
    public Picture find(String day, ZonedDateTime now) {
        LocalDate nasaToday = now.withZoneSameInstant(NASA).toLocalDate();
        String d = day.strip();
        LocalDate wanted = d.isEmpty() || d.equalsIgnoreCase("today") ? null : date(d, nasaToday);

        Picture cached = today;
        if (cached != null && cached.date().equals(wanted == null ? nasaToday : wanted)) return cached;

        String url = API + (wanted == null ? "?per_page=1" : "/" + wanted.format(YYMMDD));
        Web.Page p = pages.apply(url);
        if (p.status() == 404 && wanted != null) {
            throw new IllegalArgumentException("NASA has no picture for " + wanted + ". Try the day before.");
        }
        if (p.status() != 200) throw new IllegalStateException("NASA answered " + p.status());
        Json.Node root = Web.parse(p.body(), url);
        Picture picture = parse(wanted == null ? root.at(0) : root, images);
        if (picture.image() != null && picture.date().equals(nasaToday)) today = picture;
        return picture;
    }

    private static LocalDate date(String text, LocalDate nasaToday) {
        LocalDate date;
        try {
            date = LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Write the date like this: /apod 2024-04-08");
        }
        if (date.isBefore(FIRST)) throw new IllegalArgumentException("The first picture is from 1995-06-16. Try a later date.");
        if (date.isAfter(nasaToday)) throw new IllegalArgumentException("That picture isn't out yet. Send /apod for the newest one.");
        return date;
    }

    static Picture parse(Json.Node a, Function<String, BufferedImage> images) {
        String date = a.get("date").text();
        if (date == null) throw new IllegalStateException("NASA sent no picture");
        String page = a.get("permalink").text("https://science.nasa.gov/apod/");
        boolean video = "video".equals(a.get("media_type").text());
        return new Picture(
                Web.plain(a.get("title").text()).replaceFirst("^APOD: \\d{4} \\p{L}+ \\d{1,2} [–-] ", ""),
                LocalDate.parse(date),
                firstSentences(explanation(a.get("explanation").text()), 3, 480),
                Web.plain(a.get("credit").text()).replaceFirst("^[^:]{0,40}(?:Credit|Copyright)[^:]{0,30}:\\s*", ""),
                video, images.apply(printSize(a.get("hdurl").text())),
                video ? videoUrl(a.get("basic_html").text(), page) : page);
    }

    /** Asks NASA for the picture at twice the paper's width; originals can be 100+ megapixels. */
    static String printSize(String url) {
        if (url == null || url.endsWith("/news-thumbnail.png")) return null;  // their "no picture" placeholder
        return url.contains("/content/dam/")
                ? url.replace("/content/dam/", "/dynamicimage/assets/") + "?w=1152&fit=clip" : url;
    }

    private static String explanation(String html) {
        return Web.plain(html).replaceFirst("^Explanation:\\s*", "")
                .replaceFirst("\\s*Tomorrow['’]s (?:picture|image|video):.*$", "")
                .replaceAll(" +([.,;:!?)])", "$1");
    }

    /** The first few whole sentences, as many as fit in maxChars (always at least one). */
    static String firstSentences(String text, int count, int maxChars) {
        BreakIterator it = BreakIterator.getSentenceInstance(Locale.ENGLISH);
        it.setText(text);
        int end = 0;
        for (int i = 0; i < count; i++) {
            int next = it.next();
            if (next == BreakIterator.DONE || (end > 0 && next > maxChars)) break;
            end = next;
        }
        return text.substring(0, end).strip();
    }

    /** The player's address in NASA's page. YouTube's embed pages don't open on their own, so link the video. */
    private static String videoUrl(String html, String fallback) {
        String src = Web.first(html, "<(?:iframe|source|video|embed)[^>]*?\\ssrc=\"([^\"]+)\"");
        if (src == null) return fallback;
        src = Web.plain(src);
        String youtube = Web.first(src, "youtube(?:-nocookie)?\\.com/embed/([\\w-]{11})");
        if (youtube != null) return "https://youtu.be/" + youtube;
        if (src.startsWith("//")) return "https:" + src;
        return src.startsWith("http") ? src : fallback;
    }
}
