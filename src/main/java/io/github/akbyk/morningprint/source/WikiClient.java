package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Wikipedia summaries for /wiki: a link, a topic, or "random". Starting with "tr" uses Turkish
 * Wikipedia ("/wiki tr kapadokya", "/wiki tr random").
 */
@Component
public class WikiClient {

    private static final Pattern LINK = Pattern.compile("https?://([a-z\\-]{2,12})\\.(?:m\\.)?wikipedia\\.org/wiki/([^?#\\s]+)");

    public record Article(String title, String description, String extract, BufferedImage image,
                          String url, boolean random) {}

    public Article find(String input) {
        String in = input.strip();
        Matcher link = LINK.matcher(in);
        if (link.find()) {
            return summary(link.group(1), URLDecoder.decode(link.group(2), StandardCharsets.UTF_8), false);
        }
        if (Web.firstLink(in) != null) throw new IllegalArgumentException("Send a Wikipedia link, or just the topic.");

        String lang = "en";
        Matcher prefix = Pattern.compile("^(tr|en)\\s+(.+)$", Pattern.CASE_INSENSITIVE).matcher(in);
        if (prefix.matches()) {
            lang = prefix.group(1).toLowerCase(java.util.Locale.ROOT);
            in = prefix.group(2).strip();
        }
        if (in.equalsIgnoreCase("random")) {
            return parse(Web.json("https://" + lang + ".wikipedia.org/api/rest_v1/page/random/summary"), true, Web::image);
        }
        Json.Node search = Web.json("https://" + lang + ".wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch="
                + Web.enc(in));
        String title = search.get("query").get("search").at(0).get("title").text();
        if (title == null) throw new IllegalArgumentException("Wikipedia has nothing on \"" + in + "\". Try other words.");
        return summary(lang, title, false);
    }

    private Article summary(String lang, String title, boolean random) {
        return parse(Web.json("https://" + lang + ".wikipedia.org/api/rest_v1/page/summary/"
                + Web.enc(title.replace(' ', '_')).replace("+", "%20")), random, Web::image);
    }

    static Article parse(Json.Node s, boolean random, Function<String, BufferedImage> images) {
        String title = s.get("titles").get("normalized").text(s.get("title").text());
        if ("disambiguation".equals(s.get("type").text())) {
            throw new IllegalArgumentException("\"" + title + "\" could mean several things. Be more specific, "
                    + "like /wiki " + title + " (band), or send the Wikipedia link.");
        }
        BufferedImage image = null;
        String thumb = s.get("thumbnail").get("source").text();
        if (thumb != null) {
            Long fullWidth = s.get("originalimage").get("width").asLong();
            // Wikimedia only serves certain widths (600 gets a 400 error), and never more than the original's.
            int width = fullWidth == null ? 0 : fullWidth >= 960 ? 960 : fullWidth >= 500 ? 500 : 0;
            if (width > 0) image = images.apply(thumb.replaceFirst("/\\d+px-", "/" + width + "px-"));
            if (image == null) image = images.apply(thumb);
        }
        String extract = BookClient.clean(s.get("extract").text());
        return new Article(title, s.get("description").text(), extract, image,
                s.get("content_urls").get("desktop").get("page").text(), random);
    }
}
