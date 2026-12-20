package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wikipedia's "On this day" feed (Wikimedia REST API, no key). Wikimedia asks for a User-Agent
 * that identifies the app. Results are cached per day and language, so it's one call a day.
 */
@Component
public class OnThisDayClient {

    private static final String USER_AGENT = "morning-print/1.0 (github.com/akbyk/morning-print)";

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String text, Integer year) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Feed(List<Item> selected, List<Item> events, List<Item> births) {}

    private final RestClient http = RestClient.create();
    private final Map<String, Feed> cache = new ConcurrentHashMap<>();

    /** @param lang a Wikipedia language code, e.g. "en" or "tr" */
    public Feed fetch(LocalDate date, String lang) {
        String key = lang + "/" + date;
        Feed cached = cache.get(key);
        if (cached != null) return cached;
        String url = String.format("https://%s.wikipedia.org/api/rest_v1/feed/onthisday/all/%02d/%02d",
                lang, date.getMonthValue(), date.getDayOfMonth());
        Feed feed = http.get().uri(URI.create(url)).header("User-Agent", USER_AGENT).retrieve().body(Feed.class);
        if (feed == null) throw new IllegalStateException("Wikipedia sent nothing back");
        if (cache.size() > 20) cache.clear();
        cache.put(key, feed);
        return feed;
    }
}
