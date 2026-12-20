package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Book details for /book. Goodreads has no API anymore, but its book pages carry structured
 * data (JSON-LD and Open Graph tags) for search engines, which is read here. If Goodreads blocks
 * the request, or you send a title instead of a link, it uses Open Library (free, no key).
 */
@Component
public class BookClient {

    private static final Logger log = LoggerFactory.getLogger(BookClient.class);
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final String OPEN_LIBRARY_UA = "morning-print/1.0 (github.com/akbyk/morning-print)";

    public record Book(String title, String author, String year, Integer pages, Double rating,
                       String description, BufferedImage cover, String source) {}

    private final RestClient http = RestClient.create();

    /** @param input a Goodreads link or a title (optionally with the author) */
    public Book find(String input) {
        String in = input.strip();
        if (in.contains("goodreads.com")) {
            try {
                Book b = fromGoodreads(in);
                if (b != null) return b;
            } catch (RuntimeException e) {
                log.warn("Goodreads page didn't work ({}), trying Open Library", e.toString());
            }
            String title = titleFromGoodreadsUrl(in);
            if (title.isBlank()) {
                throw new IllegalArgumentException("Goodreads didn't let me read that page. Try /book with the title instead.");
            }
            return fromOpenLibrary(title);
        }
        if (in.startsWith("http")) {
            throw new IllegalArgumentException("Send a Goodreads link, or just the book's title.");
        }
        return fromOpenLibrary(in);
    }

    // ------------------------------------------------------------------ Goodreads

    private Book fromGoodreads(String url) {
        String html = http.get()
                .uri(URI.create(url.split("\\s+")[0]))
                .header("User-Agent", BROWSER_UA)
                .header("Accept-Language", "en")
                .retrieve()
                .body(String.class);
        if (html == null) return null;

        String jsonLd = first(html, "<script type=\"application/ld\\+json\">(.*?)</script>");
        String title = jsonLd == null ? null : unescapeJson(first(jsonLd, "\"name\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\""));
        if (title == null) title = meta(html, "og:title");
        if (title == null || title.isBlank()) return null; // probably a block or captcha page

        String author = jsonLd == null ? null
                : unescapeJson(first(jsonLd, "\"author\"\\s*:\\s*\\[?\\s*\\{[^}]*?\"name\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\""));
        String rating = jsonLd == null ? null : first(jsonLd, "\"ratingValue\"\\s*:\\s*\"?([0-9.]+)");
        String pages = jsonLd == null ? null : first(jsonLd, "\"numberOfPages\"\\s*:\\s*\"?(\\d+)");
        String image = jsonLd == null ? null : unescapeJson(first(jsonLd, "\"image\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\""));
        if (image == null) image = meta(html, "og:image");
        String year = first(html, "First published[^<]*?(\\d{4})");
        String description = meta(html, "og:description");

        return new Book(clean(title), clean(author), year,
                pages == null ? null : Integer.valueOf(pages),
                rating == null ? null : Double.valueOf(rating),
                clean(description), downloadImage(image), "Goodreads");
    }

    /** "/book/show/5907.The_Hobbit" or "/book/show/5907-the-hobbit" becomes "The Hobbit". */
    static String titleFromGoodreadsUrl(String url) {
        String slug = first(url, "/book/show/([^?#/\\s]+)");
        if (slug == null) return "";
        slug = URLDecoder.decode(slug, StandardCharsets.UTF_8);
        return slug.replaceFirst("^\\d+[.\\-]?", "").replace('_', ' ').replace('-', ' ').strip();
    }

    private static String meta(String html, String property) {
        String v = first(html, "<meta[^>]+property=\"" + Pattern.quote(property) + "\"[^>]+content=\"([^\"]*)\"");
        if (v == null) v = first(html, "<meta[^>]+content=\"([^\"]*)\"[^>]+property=\"" + Pattern.quote(property) + "\"");
        return v == null ? null : decodeEntities(v);
    }

    // ------------------------------------------------------------------ Open Library

    private Book fromOpenLibrary(String query) {
        String url = "https://openlibrary.org/search.json?limit=1"
                + "&fields=key,title,author_name,first_publish_year,cover_i,number_of_pages_median"
                + "&q=" + URLEncoder.encode(query, StandardCharsets.UTF_8);
        Search s = http.get().uri(URI.create(url)).header("User-Agent", OPEN_LIBRARY_UA).retrieve().body(Search.class);
        if (s == null || s.docs() == null || s.docs().isEmpty()) {
            throw new IllegalArgumentException("I couldn't find \"" + query + "\". Try the title with the author's name.");
        }
        Doc d = s.docs().getFirst();

        String description = null;
        if (d.key() != null) {
            try {
                Work w = http.get().uri(URI.create("https://openlibrary.org" + d.key() + ".json"))
                        .header("User-Agent", OPEN_LIBRARY_UA).retrieve().body(Work.class);
                if (w != null && w.description() instanceof String text) description = text;
                else if (w != null && w.description() instanceof Map<?, ?> m && m.get("value") != null) description = m.get("value").toString();
            } catch (RuntimeException e) {
                log.info("No Open Library description for {}: {}", d.key(), e.toString());
            }
        }
        BufferedImage cover = d.coverId() == null ? null
                : downloadImage("https://covers.openlibrary.org/b/id/" + d.coverId() + "-L.jpg?default=false");
        return new Book(d.title(), d.authors() == null || d.authors().isEmpty() ? null : d.authors().getFirst(),
                d.year() == null ? null : d.year().toString(), d.pages(), null, clean(description), cover, "Open Library");
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Search(List<Doc> docs) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Doc(String key, String title,
                      @JsonProperty("author_name") List<String> authors,
                      @JsonProperty("first_publish_year") Integer year,
                      @JsonProperty("cover_i") Long coverId,
                      @JsonProperty("number_of_pages_median") Integer pages) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Work(Object description) {}

    // ------------------------------------------------------------------ helpers

    private BufferedImage downloadImage(String url) {
        if (url == null || url.isBlank()) return null;
        try {
            byte[] bytes = http.get().uri(URI.create(url)).header("User-Agent", BROWSER_UA).retrieve().body(byte[].class);
            return bytes == null ? null : ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            log.info("Couldn't load cover {}: {}", url, e.toString());
            return null;
        }
    }

    private static String first(String text, String regex) {
        if (text == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    /** Removes HTML tags and Open Library's markdown-ish link syntax, and tidies whitespace. */
    static String clean(String s) {
        if (s == null) return null;
        String t = s.replaceAll("(?i)<br\\s*/?>", "\n").replaceAll("<[^>]+>", "");
        t = decodeEntities(t);
        t = t.replaceAll("\\[([^\\]]+)]\\([^)]*\\)", "$1");  // [text](link) -> text
        t = t.replaceAll("[ \\t]+", " ").replaceAll("\\n{3,}", "\n\n").strip();
        return t.isEmpty() ? null : t;
    }

    static String decodeEntities(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            int cp = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
            m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
        }
        m.appendTail(sb);
        return sb.toString().replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<")
                .replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&");
    }

    static String unescapeJson(String s) {
        if (s == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                sb.append(c);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'n' -> sb.append('\n');
                case 't' -> sb.append('\t');
                case 'r' -> { }
                case 'u' -> {
                    if (i + 4 < s.length()) {
                        sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                        i += 4;
                    }
                }
                default -> sb.append(n); // \" \\ \/
            }
        }
        return decodeEntities(sb.toString());
    }
}
