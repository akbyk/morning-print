package io.github.akbyk.morningprint.game.source;

import io.github.akbyk.morningprint.game.GameProperties;
import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.engine.Model.DungeonEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The Dungeon calendar, read through the Google Calendar API with a service account (the ICS
 * feed doesn't carry event labels, and labels decide the monster type). Share the calendar with
 * the service account's email address, "See all event details" is enough.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class DungeonCalendar {

    private static final Logger log = LoggerFactory.getLogger(DungeonCalendar.class);
    private static final String API = "https://www.googleapis.com/calendar/v3";
    private static final String SCOPE = "https://www.googleapis.com/auth/calendar.readonly";

    private final GameProperties props;
    private final RestClient http = RestClient.create();
    private ServiceAccount account;
    private String token;
    private Instant tokenExpires = Instant.EPOCH;
    private boolean labelParamWorks = true;

    public DungeonCalendar(GameProperties props) {
        this.props = props;
    }

    public boolean isConfigured() {
        return props.calendar() != null && props.calendar().configured();
    }

    /** Events from now − 2 days to now + lookahead, deleted and cancelled ones included. */
    public List<DungeonEvent> events(Instant now) {
        String id = enc(props.calendar().id());
        Map<String, String> labels = Mappers.labels(get(API + "/calendars/" + id));
        int ahead = props.calendar().lookaheadDays() == null ? 400 : props.calendar().lookaheadDays();
        String min = now.minus(Duration.ofDays(2)).truncatedTo(ChronoUnit.SECONDS).toString();
        String max = now.plus(Duration.ofDays(ahead)).truncatedTo(ChronoUnit.SECONDS).toString();

        List<Json.Node> items = new ArrayList<>();
        String pageToken = null;
        for (int page = 0; page < 10; page++) {
            String url = API + "/calendars/" + id + "/events?singleEvents=true&showDeleted=true&maxResults=2500"
                    + "&timeMin=" + enc(min) + "&timeMax=" + enc(max)
                    + (pageToken == null ? "" : "&pageToken=" + enc(pageToken));
            Json.Node n = getEvents(url);
            items.addAll(n.get("items").list());
            pageToken = n.get("nextPageToken").text();
            if (pageToken == null) break;
        }
        return Mappers.events(items, labels);
    }

    /** Asks for labels explicitly; if Google rejects the parameter, goes on without it. */
    private Json.Node getEvents(String url) {
        if (labelParamWorks) {
            try {
                return get(url + "&eventLabelVersion=1");
            } catch (HttpClientErrorException.BadRequest e) {
                log.warn("Calendar API refused eventLabelVersion; reading events without it ({})", e.getMessage());
                labelParamWorks = false;
            }
        }
        return get(url);
    }

    private Json.Node get(String url) {
        String body = http.get()
                .uri(java.net.URI.create(url))
                .header("Authorization", "Bearer " + accessToken())
                .retrieve()
                .body(String.class);
        return Json.parse(body == null ? "{}" : body);
    }

    private synchronized String accessToken() {
        Instant now = Instant.now();
        if (token != null && now.isBefore(tokenExpires.minusSeconds(120))) return token;
        if (account == null) account = ServiceAccount.parse(props.calendar().serviceAccountJson());
        String form = "grant_type=" + enc("urn:ietf:params:oauth:grant-type:jwt-bearer")
                + "&assertion=" + enc(account.assertion(SCOPE, now));
        String body = http.post()
                .uri(java.net.URI.create(account.tokenUri()))
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form)
                .retrieve()
                .body(String.class);
        Json.Node n = Json.parse(body == null ? "{}" : body);
        token = n.get("access_token").text();
        Long seconds = n.get("expires_in").asLong();
        tokenExpires = now.plusSeconds(seconds == null ? 3000 : seconds);
        if (token == null) throw new IllegalStateException("Google didn't return an access token");
        return token;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
