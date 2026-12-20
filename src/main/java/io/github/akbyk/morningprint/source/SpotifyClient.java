package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.config.BriefProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Playlist details for /playlist.
 *
 * With SPOTIFY_CLIENT_ID / SPOTIFY_CLIENT_SECRET set, it asks the Web API for the name, owner and
 * tracks. Spotify has narrowed what apps may read several times since 2024, so whatever the API
 * refuses, it falls back to Spotify's public embed info (title and cover), which needs no keys.
 * The printout always gets a QR code to the playlist either way.
 */
@Component
public class SpotifyClient {

    private static final Logger log = LoggerFactory.getLogger(SpotifyClient.class);
    private static final Pattern ID = Pattern.compile("playlist[/:]([A-Za-z0-9]{22})");

    public record Track(String name, String artists, int durationMs) {}

    public record Playlist(String name, String owner, String description, BufferedImage cover,
                           List<Track> tracks, Integer totalTracks, String url, String note) {}

    private final BriefProperties props;
    private final RestClient http = RestClient.create();
    private volatile String token;
    private volatile Instant tokenExpires = Instant.EPOCH;

    public SpotifyClient(BriefProperties props) {
        this.props = props;
    }

    public Playlist find(String input) {
        Matcher m = ID.matcher(input);
        if (!m.find()) {
            throw new IllegalArgumentException("Send a Spotify playlist link, like /playlist https://open.spotify.com/playlist/...");
        }
        String id = m.group(1);
        String url = "https://open.spotify.com/playlist/" + id;

        if (configured()) {
            try {
                return fromApi(id, url);
            } catch (RuntimeException e) {
                log.warn("Spotify API refused playlist {} ({}), using the public embed info", id, e.toString());
            }
        }
        return fromOEmbed(url, configured()
                ? "Spotify didn't share the track list for this one."
                : "Add Spotify keys on the server to print the track list.");
    }

    private boolean configured() {
        BriefProperties.Spotify s = props.spotify();
        return s != null && s.clientId() != null && !s.clientId().isBlank()
                && s.clientSecret() != null && !s.clientSecret().isBlank();
    }

    // ------------------------------------------------------------------ Web API

    private Playlist fromApi(String id, String url) {
        String bearer = "Bearer " + token();
        PlaylistJson p = http.get().uri(URI.create("https://api.spotify.com/v1/playlists/" + id))
                .header("Authorization", bearer).retrieve().body(PlaylistJson.class);
        if (p == null || p.name() == null) throw new IllegalStateException("empty playlist response");

        List<Track> tracks = new ArrayList<>();
        Integer total = null;
        String note = null;
        try {
            // Since the 2026 changes the tracks live under "items" (formerly "tracks").
            Page page = http.get().uri(URI.create("https://api.spotify.com/v1/playlists/" + id + "/items?limit=50"))
                    .header("Authorization", bearer).retrieve().body(Page.class);
            if (page != null && page.items() != null) {
                total = page.total();
                for (ItemJson it : page.items()) {
                    TrackJson t = it.item() != null ? it.item() : it.track();
                    if (t == null || t.name() == null) continue;
                    String artists = t.artists() == null ? "" : t.artists().stream()
                            .map(ArtistJson::name).collect(Collectors.joining(", "));
                    tracks.add(new Track(t.name(), artists, t.durationMs() == null ? 0 : t.durationMs()));
                }
            }
        } catch (RuntimeException e) {
            log.info("Spotify didn't share the items of {}: {}", id, e.toString());
            note = "Spotify didn't share the track list for this one.";
        }
        String image = p.images() == null || p.images().isEmpty() ? null : p.images().getFirst().url();
        return new Playlist(p.name(), p.owner() == null ? null : p.owner().displayName(),
                BookClient.clean(p.description()), download(image), tracks, total, url, note);
    }

    private synchronized String token() {
        if (token != null && Instant.now().isBefore(tokenExpires)) return token;
        BriefProperties.Spotify s = props.spotify();
        String basic = Base64.getEncoder().encodeToString(
                (s.clientId().trim() + ":" + s.clientSecret().trim()).getBytes(StandardCharsets.UTF_8));
        TokenJson t = http.post().uri(URI.create("https://accounts.spotify.com/api/token"))
                .header("Authorization", "Basic " + basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=client_credentials")
                .retrieve().body(TokenJson.class);
        if (t == null || t.accessToken() == null) throw new IllegalStateException("no Spotify token");
        token = t.accessToken();
        tokenExpires = Instant.now().plusSeconds(Math.max(60, (t.expiresIn() == null ? 3600 : t.expiresIn()) - 60));
        return token;
    }

    // ------------------------------------------------------------------ public embed info

    private Playlist fromOEmbed(String url, String note) {
        OEmbed o = http.get()
                .uri(URI.create("https://open.spotify.com/oembed?url=" + URLEncoder.encode(url, StandardCharsets.UTF_8)))
                .retrieve().body(OEmbed.class);
        if (o == null || o.title() == null) {
            throw new IllegalArgumentException("Spotify doesn't know that playlist. Is it public?");
        }
        return new Playlist(o.title(), null, null, download(o.thumbnail()), List.of(), null, url, note);
    }

    private BufferedImage download(String url) {
        if (url == null) return null;
        try {
            byte[] bytes = http.get().uri(URI.create(url)).retrieve().body(byte[].class);
            return bytes == null ? null : ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            log.info("Couldn't load playlist cover: {}", e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------ JSON

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TokenJson(@JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") Integer expiresIn) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlaylistJson(String name, String description, OwnerJson owner, List<ImageJson> images) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OwnerJson(@JsonProperty("display_name") String displayName) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ImageJson(String url) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Page(List<ItemJson> items, Integer total) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ItemJson(TrackJson item, TrackJson track) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TrackJson(String name, List<ArtistJson> artists, @JsonProperty("duration_ms") Integer durationMs) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ArtistJson(String name) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OEmbed(String title, @JsonProperty("thumbnail_url") String thumbnail) {}
}
