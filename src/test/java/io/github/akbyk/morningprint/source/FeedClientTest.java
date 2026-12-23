package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The shared feed reader, and the clients behind /oldcomic, /launch and /pepper. */
class FeedClientTest {

    private static final String RSS = """
            <?xml version="1.0"?><rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
            <channel><title>T</title><link>https://x.org</link><description>d</description>
            <item><title>One &amp;amp; only</title><link>/a/</link><pubDate>Tue, 22 Dec 2026 11:20:00 -0500</pubDate>
              <description>short</description><content:encoded><![CDATA[<p>Long <b>text</b><br>line two</p><img src="/pic.png">]]></content:encoded>
              <media:content url="https://x.org/photo.jpg" type="image/jpeg" medium="image"><media:rating scheme="urn:simple">nonadult</media:rating></media:content></item>
            <item><title>Two</title><link>https://x.org/b</link><pubDate>2026-07-19 9:16 am GMT + 2</pubDate><description>x</description>
              <media:content url="https://x.org/p.jpg" medium="image"><media:rating scheme="urn:simple">adult</media:rating></media:content></item>
            <item><title>Three</title><link>https://x.org/c</link><description>&lt;p&gt;&lt;strong&gt;Content warning:&lt;/strong&gt; spiders&lt;/p&gt;</description></item>
            </channel></rss>""";

    @Test
    void readsWhatTheCommandsNeed() {
        List<FeedClient.Item> items = FeedClient.parse("\uFEFF\n" + RSS, "https://x.org/feed/");
        FeedClient.Item one = items.getFirst();
        assertThat(one.title()).isEqualTo("One & only");
        assertThat(one.link()).isEqualTo("https://x.org/a/");
        assertThat(one.published()).isEqualTo(Instant.parse("2026-12-22T16:20:00Z"));
        assertThat(one.images()).containsExactly("https://x.org/photo.jpg", "https://x.org/pic.png");
        assertThat(FeedClient.paragraphs(one.html())).containsExactly("Long text\nline two");
        assertThat(items).extracting(FeedClient.Item::sensitive).containsExactly(false, true, true);
        assertThat(items.get(1).published()).isNull();  // a date nobody can read isn't an error

        String atom = """
                <feed xmlns="http://www.w3.org/2005/Atom"><title>A</title><id>i</id><updated>2026-12-22T00:00:00Z</updated>
                <entry><title>E</title><id>e</id><link href="https://a.org/e"/><updated>2026-12-22T00:00:00Z</updated><content type="html">&lt;p&gt;hi&lt;/p&gt;</content></entry></feed>""";
        assertThat(FeedClient.parse(atom, "https://a.org").getFirst().html()).isEqualTo("<p>hi</p>");
        assertThatThrownBy(() -> FeedClient.parse("<html><body>Starting up", "u")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> FeedClient.parse("<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>" + RSS.substring(21), "u"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cachesPerFeedAndServesTheOldCopyWhenASiteIsDown() {
        List<String> asked = new ArrayList<>();
        boolean[] down = {false};
        FeedClient f = new FeedClient() {
            @Override public String fetch(String url) {
                asked.add(url);
                if (down[0]) throw new IllegalStateException("cloudy");
                return RSS;
            }
        };
        f.items("https://a", "monday");
        f.items("https://a", "monday");
        f.items("https://b", "monday");
        assertThat(asked).containsExactly("https://a", "https://b");
        down[0] = true;
        assertThat(f.items("https://a", "tuesday")).hasSize(3);
        assertThat(asked).hasSize(3);
        assertThatThrownBy(() -> f.items("https://new", "tuesday")).hasMessage("cloudy");
    }

    @Test
    void paragraphsFromMessyHtml() {
        assertThat(FeedClient.paragraphs("<figure><img src='x'><figcaption>no</figcaption></figure>\n<p>A<sup>1</sup> b.</p><ul>\n<li>one</li>\n<li>two</li></ul>c<br>\n<br>\nd"))
                .containsExactly("A b.", "• one", "• two", "c", "d");
    }

    @Test
    void readsWebp() throws Exception {
        // A 1x1 lossless WebP: SMBC's comics come in this format, which Java can't read by itself.
        BufferedImage img = Web.decode(Base64.getDecoder().decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA=="));
        assertThat(img).isNotNull();
        assertThat(img.getWidth()).isEqualTo(1);
    }

    @Test
    void oldComicsAreBigAndFree() {
        assertThat(List.of("File:Little Nemo 1907-01-06.jpg", "File:Krazy Kat 1922-01-21.jpg")).allMatch(CommonsClient::wholeStrip);
        assertThat(List.of("File:Little Nemo 1906-01-07 (non-US).jpeg", "File:Little Nemo 1906-02-11 last panel.jpg", "File:Krazy Kat.ogv"))
                .noneMatch(CommonsClient::wholeStrip);
        String info = "{\"width\":%d,\"extmetadata\":{\"DateTimeOriginal\":{\"value\":\"%s\"},\"LicenseShortName\":{\"value\":\"%s\"}}}";
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(1200, "1916-04-30", "Public domain")), null)).isEqualTo("1916");
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(1200, "", "Public domain")), "1908")).isEqualTo("1908");
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(1200, "", "Public domain")), null)).isNull();
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(1200, "1937-03-14", "Public domain")), null)).isNull();
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(1200, "1916", "CC BY-SA 4.0")), null)).isNull();
        assertThat(CommonsClient.freeYear(Json.parse(info.formatted(420, "1916", "Public domain")), null)).isNull();
    }

    @Test
    void launchesAreKeptForAnHourAndPastOnesSkipped() {
        String l = "{\"name\":\"R | M\",\"net\":\"%s\",\"net_precision\":{\"name\":\"%s\",\"abbrev\":\"%s\"},\"status\":{\"name\":\"Go\"},"
                + "\"rocket\":{\"configuration\":{\"full_name\":\"Falcon 9\"}},\"mission\":null,\"pad\":{\"name\":\"SLC-40\",\"location\":{\"name\":\"Florida\"}}}";
        int[] calls = {0};
        boolean[] down = {false};
        LaunchClient c = new LaunchClient(u -> {
            calls[0]++;
            if (down[0]) throw new IllegalStateException("429");
            return Json.parse("{\"results\":[" + l.formatted("2026-12-22T21:00:00Z", "Day", "DAY") + "," + l.formatted("2026-12-24T03:15:00Z", "Minute", "MIN") + "]}");
        });
        Instant now = Instant.parse("2026-12-23T00:00:00Z");
        LaunchClient.Launch next = c.next(now);
        assertThat(next.at()).isEqualTo(Instant.parse("2026-12-24T03:15:00Z"));
        assertThat(next.exact()).isTrue();
        assertThat(next.mission()).isEqualTo("M");
        c.next(now.plusSeconds(3500));
        assertThat(calls[0]).isEqualTo(1);
        down[0] = true;
        assertThat(c.next(now.plusSeconds(3700)).rocket()).isEqualTo("Falcon 9");
        assertThat(calls[0]).isEqualTo(2);
    }

    @Test
    void pepperEpisodesAndBookmarks(@TempDir Path dir) {
        var eps = PepperClient.parse(Json.parse("""
                [{"name":"ep01_Potion-of-Flight","total_pages":4,"translated_languages":["en","tr"]},
                 {"name":"ep02_Only-French","total_pages":4,"translated_languages":["fr"]}]"""));
        assertThat(eps).containsOnlyKeys(1);
        assertThat(eps.get(1).title()).isEqualTo("Potion of Flight");
        assertThat(PepperClient.url(eps.get(1), 3)).endsWith("/ep01_Potion-of-Flight/low-res/en_Pepper-and-Carrot_by-David-Revoy_E01P03.jpg");

        Path file = dir.resolve("sub").resolve("b.properties");
        assertThat(new Bookmarks(null, file).get("pepper")).isEmpty();
        new Bookmarks(null, file).put("pepper:Deniz İ", "1 2");
        assertThat(new Bookmarks(null, file).get("pepper:Deniz İ")).contains("1 2");
    }
}
