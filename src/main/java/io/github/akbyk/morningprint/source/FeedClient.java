package io.github.akbyk.morningprint.source;

import com.rometools.rome.feed.synd.SyndContent;
import com.rometools.rome.feed.synd.SyndEnclosure;
import com.rometools.rome.feed.synd.SyndEntry;
import com.rometools.rome.io.FeedException;
import com.rometools.rome.io.SyndFeedInput;
import org.jdom2.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.StringReader;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads RSS and Atom for every feed command (/smbc, /hn, /pdr...). Parsed feeds are kept in memory,
 * and when a site is down the last copy is used (Low-tech Magazine's solar server sleeps too).
 */
@Component
public class FeedClient {

    private static final Logger log = LoggerFactory.getLogger(FeedClient.class);
    private static final int MAX_FEEDS = 16;
    private static final Pattern IMG = Pattern.compile("<img[^>]*?\\ssrc=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    /**
     * @param html      the fullest text the feed carries
     * @param images    picture addresses: attached ones first, then those inside the text
     * @param comments  the discussion page, or null
     * @param sensitive marked as adult or behind a content warning (Mastodon)
     */
    public record Item(String title, String link, String author, Instant published, String html,
                       List<String> images, String comments, boolean sensitive) {}

    /** The site has no such page or feed. */
    public static final class Missing extends IllegalStateException {
        Missing(String url) { super(url + " doesn't exist"); }
    }

    private record Cached(String period, List<Item> items) {}

    private final Map<String, Cached> cache = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Cached> e) { return size() > MAX_FEEDS; }
    });

    /**
     * The feed's items, newest first as the site lists them.
     *
     * @param period fetched again only when this changes: pass the date to fetch once a day, the hour for hourly
     */
    public List<Item> items(String url, Object period) {
        String now = String.valueOf(period);
        Cached c = cache.get(url);
        if (c != null && c.period().equals(now)) return c.items();
        try {
            List<Item> items = parse(fetch(url), url);
            if (items.isEmpty()) return items;
            cache.put(url, new Cached(now, items));
            return items;
        } catch (Missing e) {
            throw e;
        } catch (RuntimeException e) {
            if (c == null) throw e;
            log.warn("{} failed ({}), using the copy from {}", url, e.toString(), c.period());
            return c.items();
        }
    }

    /** A web page's or feed's text. */
    public String fetch(String url) {
        Web.Page p = Web.get(url, Web.BOT_UA);
        if (p.status() == 404 || p.status() == 410) throw new Missing(url);
        if (p.status() != 200) throw new IllegalStateException(url + " answered " + p.status());
        return p.body();
    }

    /** The picture at url, or null if it can't be loaded. */
    public BufferedImage image(String url) {
        return Web.image(url);
    }

    static List<Item> parse(String xml, String feedUrl) {
        List<Item> out = new ArrayList<>();
        try {
            // Rome refuses DOCTYPEs by default, which keeps XML tricks out.
            for (SyndEntry e : new SyndFeedInput().build(new StringReader(xml.replaceFirst("^[\\s\\uFEFF]+", ""))).getEntries()) {
                out.add(item(e, feedUrl));
            }
        } catch (FeedException | IllegalArgumentException e) {
            throw new IllegalStateException(feedUrl + " isn't a readable feed", e);
        }
        return out;
    }

    private static Item item(SyndEntry e, String feedUrl) {
        String html = e.getDescription() == null || e.getDescription().getValue() == null ? "" : e.getDescription().getValue();
        for (SyndContent c : e.getContents()) {
            if (c.getValue() != null && c.getValue().length() > html.length()) html = c.getValue();
        }
        List<String> images = new ArrayList<>();
        for (SyndEnclosure x : e.getEnclosures()) {
            if (x.getUrl() != null && x.getType() != null && x.getType().startsWith("image/")) images.add(x.getUrl());
        }
        boolean sensitive = html.matches("(?is)\\s*<p>\\s*<strong>\\s*Content warning.*");
        for (Element m : e.getForeignMarkup()) {  // <media:content>, which Mastodon attaches photos with
            if (!m.getName().equals("content") || !"http://search.yahoo.com/mrss/".equals(m.getNamespaceURI())) continue;
            if ("image".equals(m.getAttributeValue("medium")) && m.getAttributeValue("url") != null) images.add(m.getAttributeValue("url"));
            if ("adult".equals(m.getChildTextTrim("rating", m.getNamespace()))) sensitive = true;
        }
        Matcher img = IMG.matcher(html);
        while (img.find()) images.add(Web.plain(img.group(1)));
        images.replaceAll(u -> absolute(feedUrl, u));

        return new Item(Web.plain(e.getTitle()), absolute(feedUrl, e.getLink()), Web.plain(e.getAuthor()),
                e.getPublishedDate() == null ? null : e.getPublishedDate().toInstant(), html,
                List.copyOf(images), e.getComments(), sensitive);
    }

    private static String absolute(String base, String url) {
        try {
            return url == null ? "" : URI.create(base).resolve(url.strip().replace(" ", "%20")).toString();
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    // ------------------------------------------------------------------ text helpers for the commands

    /** HTML to one line of plain text. */
    public static String plain(String html) {
        return Web.plain(html);
    }

    /** HTML to paragraphs of plain text. Line breaks inside a paragraph stay; pictures, captions and footnote marks go. */
    public static List<String> paragraphs(String html) {
        String t = html.replaceAll("(?is)<(script|style|figure|figcaption|sup|iframe)\\b.*?</\\1>", "")
                .replaceAll("\\s+", " ")
                .replaceAll("(?i)<br\\s*/?>\\s*(?:<br\\s*/?>\\s*)+", "\u0001")
                .replaceAll("(?i)<br\\s*/?>", "\u0002")
                .replaceAll("(?i)<li\\b[^>]*>", "\u0001• ")
                .replaceAll("(?i)</?(?:p|div|h[1-6]|ul|ol|li|blockquote|hr|table|tr|section|article)\\b[^>]*>", "\u0001");
        List<String> out = new ArrayList<>();
        for (String block : t.split("\u0001")) {
            List<String> lines = new ArrayList<>();
            for (String line : block.split("\u0002")) {
                String p = Web.plain(line);
                if (!p.isEmpty()) lines.add(p);
            }
            if (!lines.isEmpty()) out.add(String.join("\n", lines));
        }
        return out;
    }

    /** The first capture group of the pattern (dots match line breaks), or null. */
    public static String first(String text, String regex) {
        return Web.first(text, regex);
    }

    /** "https://www.bbc.com/x" → "bbc.com". */
    public static String host(String url) {
        return Web.host(url);
    }
}
