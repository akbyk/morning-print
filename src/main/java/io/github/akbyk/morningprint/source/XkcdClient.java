package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Random;
import java.util.function.Function;

/** Comics for /xkcd, from xkcd's own JSON (no key). The latest one is fetched once a day. */
@Component
public class XkcdClient {

    public record Comic(int number, String title, String alt, LocalDate date, BufferedImage image) {}

    private record Latest(LocalDate day, Comic comic) {}

    private final Function<String, Web.Page> pages;
    private final Function<String, BufferedImage> images;
    private final Random random = new SecureRandom();
    private volatile Latest latest;

    public XkcdClient() {
        this(url -> Web.get(url, Web.BOT_UA), Web::image);
    }

    XkcdClient(Function<String, Web.Page> pages, Function<String, BufferedImage> images) {
        this.pages = pages;
        this.images = images;
    }

    /** @param which "" or "latest", "random", or a comic's number */
    public Comic find(String which, LocalDate today) {
        String w = which.strip().toLowerCase(java.util.Locale.ROOT).replaceFirst("^#", "");
        if (w.isEmpty() || w.equals("latest")) return latest(today);
        if (w.equals("random")) {
            int n = 1 + random.nextInt(latest(today).number());
            return byNumber(n == 404 ? 405 : n);  // there is no comic 404, as a joke
        }
        if (!w.matches("\\d{1,6}")) {
            throw new IllegalArgumentException("Send /xkcd for the latest comic, /xkcd 353 for a certain one, or /xkcd random.");
        }
        return byNumber(Integer.parseInt(w));
    }

    private Comic latest(LocalDate today) {
        Latest l = latest;
        if (l != null && l.day().equals(today)) return l.comic();
        String url = "https://xkcd.com/info.0.json";
        Web.Page p = pages.apply(url);
        if (p.status() != 200) throw new IllegalStateException("xkcd answered " + p.status());
        Comic c = parse(Web.parse(p.body(), url), images);
        if (c.image() != null) latest = new Latest(today, c);  // a failed picture gets another try
        return c;
    }

    private Comic byNumber(int n) {
        Latest l = latest;
        if (l != null && l.comic().number() == n) return l.comic();
        String url = "https://xkcd.com/" + n + "/info.0.json";
        Web.Page p = pages.apply(url);
        if (p.status() == 404) throw new IllegalArgumentException("There's no xkcd number " + n + ".");
        if (p.status() != 200) throw new IllegalStateException("xkcd answered " + p.status());
        return parse(Web.parse(p.body(), url), images);
    }

    static Comic parse(Json.Node c, Function<String, BufferedImage> images) {
        Long num = c.get("num").asLong(), y = c.get("year").asLong(), m = c.get("month").asLong(), d = c.get("day").asLong();
        if (num == null || y == null || m == null || d == null) throw new IllegalStateException("xkcd sent something unexpected");
        String img = c.get("img").text("");
        // "title" and not "safe_title", which drops accented letters ("Clichd Exchanges").
        // Interactive comics have no picture: their address ends in "/comics/".
        return new Comic(num.intValue(), Web.plain(c.get("title").text()), Web.plain(c.get("alt").text()),
                LocalDate.of(y.intValue(), m.intValue(), d.intValue()), img.endsWith("/") ? null : images.apply(img));
    }
}
