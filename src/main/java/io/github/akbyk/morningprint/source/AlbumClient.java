package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Albums for /album: a Spotify or Apple Music link, or "album name artist".
 *
 * Spotify: with SPOTIFY_CLIENT_ID / SPOTIFY_CLIENT_SECRET it asks the Web API; without keys (or if
 * the API refuses) it reads Spotify's public embed player, which carries the track list too.
 * Apple Music links and plain names use Apple's free iTunes lookup.
 */
@Component
public class AlbumClient {

    private static final Logger log = LoggerFactory.getLogger(AlbumClient.class);
    private static final Pattern SPOTIFY = Pattern.compile("album[/:]([A-Za-z0-9]{22})");
    private static final Pattern APPLE = Pattern.compile("music\\.apple\\.com/([a-z]{2})/album/(?:[^/?#\\s]+/)?(\\d+)");

    public record Track(String name, int durationMs) {}

    public record Album(String name, String artist, String year, String label, BufferedImage cover,
                        List<Track> tracks, String url, String source) {}

    private final SpotifyClient spotify;

    public AlbumClient(SpotifyClient spotify) {
        this.spotify = spotify;
    }

    public Album find(String input) {
        String in = input.strip();
        Matcher s = SPOTIFY.matcher(in);
        if (in.contains("spotify") && s.find()) return fromSpotify(s.group(1));

        Matcher a = APPLE.matcher(in);
        if (a.find()) {
            Album album = fromItunes(a.group(2), a.group(1), null);
            if (album == null) throw new IllegalArgumentException("Apple Music doesn't know that album.");
            return album;
        }
        if (Web.firstLink(in) != null) {
            throw new IllegalArgumentException("Send a Spotify or Apple Music album link, or the album's name and artist.");
        }

        Json.Node search = Web.json("https://itunes.apple.com/search?media=music&entity=album&limit=1&term=" + Web.enc(in));
        Long id = search.get("results").at(0).get("collectionId").asLong();
        Album album = id == null ? null
                : fromItunes(id.toString(), "us", "https://open.spotify.com/search/" + Web.enc(in).replace("+", "%20"));
        if (album == null) throw new IllegalArgumentException("I couldn't find an album called \"" + in + "\". Try adding the artist.");
        return album;
    }

    // ------------------------------------------------------------------ Spotify

    private Album fromSpotify(String id) {
        String url = "https://open.spotify.com/album/" + id;
        if (spotify.configured()) {
            try {
                return parseSpotifyApi(Web.json("https://api.spotify.com/v1/albums/" + id,
                        Map.of("Authorization", "Bearer " + spotify.token())), url, Web::image);
            } catch (RuntimeException e) {
                log.warn("Spotify API refused album {} ({}), reading the embed player", id, e.toString());
            }
        }
        Web.Page embed = Web.get("https://open.spotify.com/embed/album/" + id, Web.BROWSER_UA);
        Album a = embed.status() == 200 ? parseSpotifyEmbed(embed.body(), url, Web::image) : null;
        if (a == null) throw new IllegalArgumentException("Spotify doesn't share that album. Is the link right?");
        return a;
    }

    static Album parseSpotifyApi(Json.Node a, String url, Function<String, BufferedImage> images) {
        List<String> artists = new ArrayList<>();
        for (Json.Node x : a.get("artists").list()) if (x.get("name").text() != null) artists.add(x.get("name").text());
        List<Track> tracks = new ArrayList<>();
        for (Json.Node t : a.get("tracks").get("items").list()) {
            Long ms = t.get("duration_ms").asLong();
            tracks.add(new Track(t.get("name").text(""), ms == null ? 0 : ms.intValue()));
        }
        return new Album(a.get("name").text(), String.join(", ", artists), Web.first(a.get("release_date").text(), "^(\\d{4})"),
                a.get("label").text(), images.apply(a.get("images").at(0).get("url").text()), tracks, url, "Spotify");
    }

    /** The embed player page carries the album as JSON in its __NEXT_DATA__ script. */
    static Album parseSpotifyEmbed(String html, String url, Function<String, BufferedImage> images) {
        String json = Web.first(html, "<script id=\"__NEXT_DATA__\"[^>]*>(.*?)</script>");
        if (json == null) return null;
        Json.Node e;
        try {
            e = Json.parse(json).get("props").get("pageProps").get("state").get("data").get("entity");
        } catch (RuntimeException ex) {
            return null;
        }
        String name = e.any("name", "title").text();
        if (name == null) return null;
        List<Track> tracks = new ArrayList<>();
        for (Json.Node t : e.get("trackList").list()) {
            Long ms = t.get("duration").asLong();
            tracks.add(new Track(t.get("title").text(""), ms == null ? 0 : ms.intValue()));
        }
        String cover = null;
        long best = -1;
        for (Json.Node src : e.get("visualIdentity").get("image").list()) {
            Long w = src.get("maxWidth").asLong();
            if (src.get("url").text() != null && (w == null ? 0 : w) > best) {
                best = w == null ? 0 : w;
                cover = src.get("url").text();
            }
        }
        for (Json.Node src : e.get("coverArt").get("sources").list()) {
            Long w = src.get("width").asLong();
            if (src.get("url").text() != null && (w == null ? 0 : w) > best) {
                best = w == null ? 0 : w;
                cover = src.get("url").text();
            }
        }
        return new Album(name, e.get("subtitle").text(), Web.first(e.get("releaseDate").get("isoString").text(), "^(\\d{4})"),
                null, images.apply(cover), tracks, url, "Spotify");
    }

    // ------------------------------------------------------------------ Apple / iTunes

    private Album fromItunes(String id, String country, String qrUrl) {
        Json.Node r = Web.json("https://itunes.apple.com/lookup?entity=song&limit=200&id=" + id + "&country=" + country);
        return parseItunes(r, qrUrl, Web::image);
    }

    static Album parseItunes(Json.Node root, String qrUrl, Function<String, BufferedImage> images) {
        Json.Node album = null;
        List<Json.Node> songs = new ArrayList<>();
        for (Json.Node n : root.get("results").list()) {
            if ("collection".equals(n.get("wrapperType").text())) album = n;
            else if ("track".equals(n.get("wrapperType").text())) songs.add(n);
        }
        if (album == null) return null;
        songs.sort(Comparator.comparingLong((Json.Node n) -> n.get("discNumber").asLong() == null ? 1 : n.get("discNumber").asLong())
                .thenComparingLong(n -> n.get("trackNumber").asLong() == null ? 0 : n.get("trackNumber").asLong()));
        List<Track> tracks = new ArrayList<>();
        for (Json.Node t : songs) {
            Long ms = t.get("trackTimeMillis").asLong();
            tracks.add(new Track(t.get("trackName").text(""), ms == null ? 0 : ms.intValue()));
        }
        String art = album.get("artworkUrl100").text();
        if (art != null) art = art.replace("100x100bb", "600x600bb");
        String url = qrUrl != null ? qrUrl : album.get("collectionViewUrl").text();
        return new Album(album.get("collectionName").text(), album.get("artistName").text(),
                Web.first(album.get("releaseDate").text(), "^(\\d{4})"), null, images.apply(art), tracks, url, "Apple Music");
    }
}
