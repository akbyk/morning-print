package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Movie details for /movie. Neither Letterboxd nor IMDb has a free API, but their film pages
 * carry structured data (JSON-LD) for search engines, which is read here. If a site blocks the
 * request, or you send a title instead of a link, it falls back to Wikipedia (free, no key).
 */
@Component
public class MovieClient {

    private static final Logger log = LoggerFactory.getLogger(MovieClient.class);
    private static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final String WIKI_UA = "morning-print/1.0 (github.com/akbyk/morning-print)";
    private static final Pattern URL = Pattern.compile("https?://\\S+");
    private static final Pattern IMDB_ID = Pattern.compile("\\b(tt\\d{5,10})\\b");
    private static final Pattern LETTERBOXD_FILM = Pattern.compile("letterboxd\\.com/(?:[^/\\s]+/)?film/([^/?#\\s]+)");
    private static final Set<String> FILM_TYPES = Set.of("Movie", "TVSeries", "TVMiniSeries", "TVMovie", "TVEpisode", "CreativeWork");

    /**
     * @param rating  the site's average, or null
     * @param outOf   what the rating is out of (5 on Letterboxd, 10 on IMDb)
     * @param url     where the QR code on the slip points
     */
    public record Movie(String title, String year, String director, Integer minutes, List<String> genres,
                        Double rating, int outOf, String description, BufferedImage poster,
                        String url, String source) {}

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)   // boxd.it short links redirect
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** @param input a Letterboxd or IMDb link (boxd.it short links too), or a title */
    public Movie find(String input) {
        String in = input.strip();
        Matcher u = URL.matcher(in);
        if (!u.find()) return fromWikipedia(in, null, letterboxdSearch(in));
        String link = u.group();

        if (link.contains("imdb.com")) {
            Matcher id = IMDB_ID.matcher(link);
            if (!id.find()) throw new IllegalArgumentException("That IMDb link doesn't point to a film. Send one like imdb.com/title/tt0111161");
            String url = "https://www.imdb.com/title/" + id.group(1) + "/";
            try {
                Movie m = fromPage(url, "IMDb", 10);
                if (m != null) return m;
            } catch (RuntimeException e) {
                log.warn("IMDb page didn't work ({}), trying Wikipedia", e.toString());
            }
            return fromImdbId(id.group(1), url);
        }

        if (link.contains("letterboxd.com") || link.contains("boxd.it")) {
            String url = link;
            if (link.contains("boxd.it")) {
                try {
                    url = finalUrl(link);
                } catch (RuntimeException e) {
                    throw new IllegalArgumentException("I couldn't open that boxd.it link. Send the full letterboxd.com/film/... link instead.");
                }
            }
            Matcher slug = LETTERBOXD_FILM.matcher(url);
            if (!slug.find()) throw new IllegalArgumentException("That Letterboxd link isn't a film. Send one like letterboxd.com/film/past-lives/");
            String filmUrl = "https://letterboxd.com/film/" + slug.group(1) + "/";  // a review link becomes the film page
            try {
                Movie m = fromPage(filmUrl, "Letterboxd", 5);
                if (m != null) return m;
            } catch (RuntimeException e) {
                log.warn("Letterboxd page didn't work ({}), trying Wikipedia", e.toString());
            }
            String[] titleYear = titleFromSlug(slug.group(1));
            return fromWikipedia(titleYear[0], titleYear[1], filmUrl);
        }

        throw new IllegalArgumentException("Send a Letterboxd or IMDb link, or just the film's title.");
    }

    // ------------------------------------------------------------------ Letterboxd and IMDb pages

    private Movie fromPage(String url, String site, int outOf) {
        HttpResponse<String> r = get(url, BROWSER_UA);
        if (r.statusCode() != 200) {
            log.info("{} answered {} for {}", site, r.statusCode(), url);
            return null;
        }
        return parsePage(r.body(), url, site, outOf, this::downloadImage);
    }

    /** Reads a film page's JSON-LD (and a few meta tags). Null when the page has none, e.g. a block page. */
    static Movie parsePage(String html, String url, String site, int outOf,
                           java.util.function.Function<String, BufferedImage> images) {
        Json.Node film = filmJsonLd(html);
        if (film == null) return null;
        String title = BookClient.decodeEntities(film.get("name").text());
        if (title == null || title.isBlank()) return null;

        String year = firstYear(film.get("datePublished").text());
        if (year == null) year = firstYear(film.get("releasedEvent").at(0).get("startDate").text());

        Integer minutes = minutes(film.get("duration").text());
        if (minutes == null) {
            String m = first(html, "(\\d{2,3})(?:&nbsp;|\\s)+mins");  // Letterboxd's footer: "166&nbsp;mins"
            if (m != null) minutes = Integer.valueOf(m);
        }

        String rating = film.get("aggregateRating").get("ratingValue").text();
        String description = BookClient.decodeEntities(film.get("description").text());
        if (description == null || description.isBlank()) description = meta(html, "og:description");

        String image = film.get("image").text();
        if (image != null && image.contains("._V1_")) image = image.replaceFirst("\\._V1_.*$", "._V1_SX400.jpg"); // IMDb: a smaller poster

        return new Movie(title.strip(), year, people(film.get("director")), minutes, genres(film.get("genre")),
                rating == null ? null : Double.valueOf(rating), outOf, BookClient.clean(description),
                images.apply(image), url, site);
    }

    private static Json.Node filmJsonLd(String html) {
        Matcher m = Pattern.compile("<script[^>]*type=\"application/ld\\+json\"[^>]*>(.*?)</script>", Pattern.DOTALL).matcher(html);
        while (m.find()) {
            String json = m.group(1).replace("/* <![CDATA[ */", "").replace("/* ]]> */", "").strip();
            try {
                Json.Node root = Json.parse(json);
                List<Json.Node> candidates = new ArrayList<>(root.list());
                candidates.addAll(root.get("@graph").list());
                candidates.add(root);
                for (Json.Node n : candidates) {
                    if (FILM_TYPES.contains(n.get("@type").text("")) && n.get("name").text() != null) return n;
                }
            } catch (RuntimeException e) {
                log.debug("Skipping JSON-LD that didn't parse: {}", e.toString());
            }
        }
        return null;
    }

    /** "Denis Villeneuve" from one person or a list of them (at most two names). */
    private static String people(Json.Node n) {
        List<String> names = new ArrayList<>();
        List<Json.Node> list = n.list().isEmpty() ? List.of(n) : n.list();
        for (Json.Node p : list) {
            String name = BookClient.decodeEntities(p.get("name").text());
            if (name != null && !name.isBlank() && names.size() < 2) names.add(name.strip());
        }
        return names.isEmpty() ? null : String.join(", ", names);
    }

    private static List<String> genres(Json.Node n) {
        List<String> out = new ArrayList<>();
        if (n.list().isEmpty()) {
            if (n.text() != null) out.add(n.text());
        } else {
            for (Json.Node g : n.list()) if (g.text() != null && out.size() < 3) out.add(g.text());
        }
        return out;
    }

    /** "PT2H22M" (ISO 8601, IMDb) as 142. */
    static Integer minutes(String iso) {
        if (iso == null) return null;
        Matcher m = Pattern.compile("PT(?:(\\d+)H)?(?:(\\d+)M)?").matcher(iso);
        if (!m.find() || (m.group(1) == null && m.group(2) == null)) return null;
        int h = m.group(1) == null ? 0 : Integer.parseInt(m.group(1));
        int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        return h * 60 + min;
    }

    /** "past-lives" → ["past lives", null]; "dune-2021" → ["dune", "2021"]. */
    static String[] titleFromSlug(String slug) {
        String s = URLDecoder.decode(slug, StandardCharsets.UTF_8);
        String year = null;
        Matcher y = Pattern.compile("^(.*)-((?:19|20)\\d{2})$").matcher(s);
        if (y.matches()) {
            s = y.group(1);
            year = y.group(2);
        }
        return new String[]{s.replace('-', ' ').strip(), year};
    }

    // ------------------------------------------------------------------ Wikipedia

    /** IMDb blocked us: Wikidata knows which Wikipedia article has this IMDb id. */
    private Movie fromImdbId(String imdbId, String imdbUrl) {
        try {
            Json.Node search = getJson("https://www.wikidata.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch="
                    + enc("haswbstatement:P345=" + imdbId));
            String qid = search.get("query").get("search").at(0).get("title").text();
            if (qid != null) {
                Json.Node entity = getJson("https://www.wikidata.org/wiki/Special:EntityData/" + qid + ".json");
                String article = entity.get("entities").get(qid).get("sitelinks").get("enwiki").get("title").text();
                if (article != null) return fromWikipediaArticle(article, imdbUrl, 10);
            }
        } catch (RuntimeException e) {
            log.warn("Wikidata lookup for {} failed: {}", imdbId, e.toString());
        }
        throw new IllegalArgumentException("IMDb didn't let me read that page. Try /movie with the title instead.");
    }

    private Movie fromWikipedia(String title, String year, String qrUrl) {
        String q = title + (year == null ? "" : " " + year) + " hastemplate:\"Infobox film\"";
        Json.Node search = getJson("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch=" + enc(q));
        String article = search.get("query").get("search").at(0).get("title").text();
        if (article == null) {
            throw new IllegalArgumentException("I couldn't find a film called \"" + title + "\". Try adding the year, or send a Letterboxd link.");
        }
        return fromWikipediaArticle(article, qrUrl, 5);
    }

    private Movie fromWikipediaArticle(String article, String qrUrl, int outOf) {
        Json.Node s = getJson("https://en.wikipedia.org/api/rest_v1/page/summary/" + enc(article.replace(' ', '_')));
        String title = s.get("titles").get("normalized").text(s.get("title").text(article));
        title = title.replaceFirst("\\s*\\((?:\\d{4} )?(?:film|TV series|miniseries)\\)$", "");  // "Dune (2021 film)" → "Dune"
        String about = s.get("description").text();  // "2021 film by Denis Villeneuve"
        String director = about == null ? null : first(about, "(?:directed )?by (.+)$");
        String image = s.get("thumbnail").get("source").text();
        return new Movie(title, about == null ? null : firstYear(about), director, null, List.of(), null, outOf,
                BookClient.clean(s.get("extract").text()), downloadImage(image),
                qrUrl == null ? letterboxdSearch(title) : qrUrl, "Wikipedia");
    }

    private static String letterboxdSearch(String title) {
        return "https://letterboxd.com/search/films/" + enc(title).replace("+", "%20") + "/";
    }

    // ------------------------------------------------------------------ helpers

    private HttpResponse<String> get(String url, String userAgent) {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.8")
                .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
                .GET().build();
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Json.Node getJson(String url) {
        HttpResponse<String> r = get(url, WIKI_UA);
        if (r.statusCode() != 200) throw new IllegalStateException(url + " answered " + r.statusCode());
        return Json.parse(r.body());
    }

    /** Where a short link ends up after its redirects. */
    private String finalUrl(String url) {
        return get(url, BROWSER_UA).uri().toString();
    }

    private BufferedImage downloadImage(String url) {
        if (url == null || url.isBlank()) return null;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", url.contains("wikimedia") ? WIKI_UA : BROWSER_UA).GET().build();
            HttpResponse<byte[]> r = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            return r.statusCode() == 200 ? ImageIO.read(new ByteArrayInputStream(r.body())) : null;
        } catch (Exception e) {
            log.info("Couldn't load poster {}: {}", url, e.toString());
            return null;
        }
    }

    private static String meta(String html, String property) {
        String v = first(html, "<meta[^>]+property=\"" + Pattern.quote(property) + "\"[^>]+content=\"([^\"]*)\"");
        if (v == null) v = first(html, "<meta[^>]+content=\"([^\"]*)\"[^>]+property=\"" + Pattern.quote(property) + "\"");
        return v == null ? null : BookClient.decodeEntities(v);
    }

    private static String firstYear(String s) {
        return first(s, "\\b((?:18|19|20)\\d{2})\\b");
    }

    private static String first(String text, String regex) {
        if (text == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
