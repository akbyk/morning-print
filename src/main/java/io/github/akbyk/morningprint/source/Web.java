package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Small shared web helpers for the link-to-card commands (/recipe, /album, /game, /wiki). */
final class Web {

    static final String BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    /** Wikipedia and Wikidata ask API users to say who they are. */
    static final String BOT_UA = "morning-print/1.0 (github.com/akbyk/morning-print)";
    static final Pattern URL = Pattern.compile("https?://\\S+");

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** @param url the address after redirects */
    record Page(int status, String body, String url) {}

    private Web() {}

    static Page get(String url, String userAgent) {
        return get(url, userAgent, Map.of());
    }

    static Page get(String url, String userAgent, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("User-Agent", userAgent)
                .header("Accept-Language", "en-US,en;q=0.8")
                .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8");
        headers.forEach(b::header);
        try {
            HttpResponse<String> r = HTTP.send(b.GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Page(r.statusCode(), r.body(), r.uri().toString());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    static Json.Node json(String url) {
        return json(url, Map.of());
    }

    static Json.Node json(String url, Map<String, String> headers) {
        Page p = get(url, BOT_UA, headers);
        if (p.status() != 200) throw new IllegalStateException(url + " answered " + p.status());
        return Json.parse(p.body());
    }

    /** The picture at url, or null if it can't be loaded (a missing picture never stops a print). */
    static BufferedImage image(String url) {
        if (url == null || url.isBlank()) return null;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                    .header("User-Agent", url.contains("wiki") ? BOT_UA : BROWSER_UA).GET().build();
            HttpResponse<byte[]> r = HTTP.send(req, HttpResponse.BodyHandlers.ofByteArray());
            return r.statusCode() == 200 ? ImageIO.read(new ByteArrayInputStream(r.body())) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Every object in the page's JSON-LD blocks, flattened: top-level lists, "@graph" entries and
     * "mainEntity" are all included, since sites nest their data in all of these ways.
     */
    static List<Json.Node> jsonLd(String html) {
        List<Json.Node> out = new ArrayList<>();
        Matcher m = Pattern.compile("<script[^>]*type=\"application/ld\\+json\"[^>]*>(.*?)</script>",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(html);
        while (m.find()) {
            // Some sites leave raw line breaks inside strings, which strict JSON forbids.
            String json = m.group(1).replace("/* <![CDATA[ */", "").replace("/* ]]> */", "")
                    .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').strip();
            Json.Node root;
            try {
                root = Json.parse(json);
            } catch (RuntimeException e) {
                continue;
            }
            List<Json.Node> level = root.list().isEmpty() ? List.of(root) : root.list();
            for (Json.Node n : level) {
                out.add(n);
                out.addAll(n.get("@graph").list());
                if (!n.get("mainEntity").isNull()) out.add(n.get("mainEntity"));
            }
        }
        return out;
    }

    /** True when the node's "@type" is the given type, or a list that contains it. */
    static boolean isType(Json.Node n, String type) {
        Json.Node t = n.get("@type");
        if (type.equals(t.text())) return true;
        for (Json.Node x : t.list()) if (type.equals(x.text())) return true;
        return false;
    }

    /** ISO 8601 durations ("PT1H30M", "P0DT2H", "PT90M") in minutes; null if absent or zero. */
    static Integer isoMinutes(String iso) {
        if (iso == null) return null;
        Matcher m = Pattern.compile("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?").matcher(iso.strip());
        if (!m.find()) return null;
        int total = 0;
        if (m.group(1) != null) total += Integer.parseInt(m.group(1)) * 1440;
        if (m.group(2) != null) total += Integer.parseInt(m.group(2)) * 60;
        if (m.group(3) != null) total += Integer.parseInt(m.group(3));
        return total > 0 ? total : null;
    }

    static String first(String text, String regex) {
        if (text == null) return null;
        Matcher m = Pattern.compile(regex, Pattern.DOTALL).matcher(text);
        return m.find() ? m.group(1) : null;
    }

    static String firstLink(String input) {
        Matcher m = URL.matcher(input);
        return m.find() ? m.group() : null;
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    /** "www.bbcgoodfood.com" → "bbcgoodfood.com". */
    static String host(String url) {
        try {
            String h = URI.create(url).getHost();
            return h == null ? url : h.replaceFirst("^www\\.", "");
        } catch (RuntimeException e) {
            return url;
        }
    }
}
