package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Parsing and once-a-day caching behind /xkcd, /poem and /apod, on trimmed-down real responses. */
class DailyClientsTest {

    private static final BufferedImage PIXEL = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
    private final List<String> asked = new ArrayList<>();

    private static String comic(int n) {
        return "{\"month\":\"5\",\"num\":" + n + ",\"year\":\"2007\",\"day\":\"9\",\"safe_title\":\"Clichd Exchanges\","
                + "\"title\":\"Clich&eacute;d Exchanges\",\"alt\":\"n<0.97 &amp; fire\",\"img\":\"https://imgs.xkcd.com/comics/c.png\"}";
    }

    private Web.Page xkcd(String url) {
        asked.add(url);
        if (url.contains("/404/") || url.contains("/9999/")) return new Web.Page(404, "<html>", url);
        String n = Web.first(url, "xkcd\\.com/(\\d+)/");
        return new Web.Page(200, comic(n == null ? 3340 : Integer.parseInt(n)), url);
    }

    @Test
    void xkcdLatestIsFetchedOncePerDay() {
        XkcdClient x = new XkcdClient(this::xkcd, u -> PIXEL);
        LocalDate day = LocalDate.of(2026, 12, 23);
        XkcdClient.Comic c = x.find("", day);
        assertThat(c.number()).isEqualTo(3340);
        assertThat(c.title()).isEqualTo("Clichéd Exchanges");
        assertThat(c.alt()).isEqualTo("n<0.97 & fire");
        assertThat(c.date()).isEqualTo(LocalDate.of(2007, 5, 9));
        x.find("latest", day);
        x.find("3340", day);
        assertThat(asked).hasSize(1);
        x.find("", day.plusDays(1));
        assertThat(asked).hasSize(2);

        assertThat(x.find("#353", day).number()).isEqualTo(353);
        assertThat(x.find("random", day.plusDays(1)).number()).isBetween(1, 3340);
        assertThatThrownBy(() -> x.find("9999", day)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("no xkcd");
        assertThatThrownBy(() -> x.find("banana", day)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void xkcdWithoutAPictureIsNotCached() {
        XkcdClient x = new XkcdClient(this::xkcd, u -> null);
        LocalDate day = LocalDate.of(2026, 12, 23);
        x.find("", day);
        x.find("", day);
        assertThat(asked).hasSize(2);
        assertThat(XkcdClient.parse(Json.parse(comic(1663).replace("c.png", "")), u -> PIXEL).image()).isNull();
    }

    @Test
    void poemKeepsStanzasAndTidiesPlainTextMarks() {
        PoemClient.Poem p = PoemClient.parse(Json.parse("""
                [{"title":"On My Wedding-Day","author":"Lord Byron","lines":["","Wish me _many_ returns","  permit me to say--","","","The end.",""],"linecount":"3"}]"""));
        assertThat(p.title()).isEqualTo("On My Wedding-Day");
        assertThat(p.lines()).containsExactly("Wish me many returns", "permit me to say—", "", "The end.");
        assertThatThrownBy(() -> PoemClient.parse(Json.parse("{\"status\":404,\"reason\":\"Not found\"}")))
                .isInstanceOf(IllegalStateException.class);
    }

    private static final String VIDEO = """
            {"date":"2026-12-22","title":"Stars Dance &#8211; with Gaia","permalink":"https://science.nasa.gov/image-article/x/",
             "media_type":"video","explanation":"<strong>Explanation:</strong> How do <a href=\\"u\\">stars</a> move ? One. Two. Three.<br><br><strong>Tomorrow's picture:</strong> a bubble",
             "credit":"<b> Image Credit &amp; <a href=\\"u\\">Copyright</a>: </b> <a href=\\"u\\">ESA</a>",
             "hdurl":"https://assets.science.nasa.gov/content/dam/science/cds/apod/frame.png",
             "basic_html":"<iframe width=\\"960\\" src=\\"//www.youtube.com/embed/_3pqiS2mtrI?rel=0\\">"}""";

    @Test
    void apodVideo() {
        ApodClient.Picture p = ApodClient.parse(Json.parse(VIDEO), u -> { asked.add(u); return PIXEL; });
        assertThat(p.title()).isEqualTo("Stars Dance – with Gaia");
        assertThat(p.explanation()).isEqualTo("How do stars move? One. Two.");
        assertThat(p.credit()).isEqualTo("ESA");
        assertThat(p.video()).isTrue();
        assertThat(p.url()).isEqualTo("https://youtu.be/_3pqiS2mtrI");
        assertThat(asked).containsExactly("https://assets.science.nasa.gov/dynamicimage/assets/science/cds/apod/frame.png?w=1152&fit=clip");

        String mp4 = VIDEO.replaceAll("<iframe.*>\"", "<video controls><source src=\\\\\"https://a/v.mp4\\\\\">\"");
        assertThat(ApodClient.parse(Json.parse(mp4), u -> null).url()).isEqualTo("https://a/v.mp4");
        assertThat(ApodClient.printSize("https://a/content/dam/misc/news-thumbnail.png")).isNull();
    }

    @Test
    void apodIsCachedForNasasDay() {
        ApodClient a = new ApodClient(u -> {
            asked.add(u);
            return u.endsWith("/950617") ? new Web.Page(404, "{}", u)
                    : new Web.Page(200, u.contains("?") ? "[" + VIDEO + "]" : VIDEO.replace("2026-12-22", "2024-04-08"), u);
        }, u -> PIXEL);
        ZonedDateTime breakfast = ZonedDateTime.parse("2026-12-23T07:00+03:00[Europe/Istanbul]");  // still the 22nd at NASA
        a.find("", breakfast);
        a.find("", breakfast);
        a.find("2026-12-22", breakfast);
        assertThat(asked).hasSize(1);
        assertThat(a.find("2024-04-08", breakfast).date()).isEqualTo(LocalDate.of(2024, 4, 8));
        assertThat(asked.getLast()).endsWith("/apod-basic/240408");
        a.find("", breakfast);
        assertThat(asked).hasSize(2);
        a.find("", breakfast.plusHours(12));  // the 23rd at NASA: look for a new one
        assertThat(asked).hasSize(3);

        assertThatThrownBy(() -> a.find("08.04.2024", breakfast)).hasMessageContaining("like this");
        assertThatThrownBy(() -> a.find("2027-01-01", breakfast)).hasMessageContaining("isn't out yet");
        assertThatThrownBy(() -> a.find("1990-01-01", breakfast)).hasMessageContaining("1995");
        assertThatThrownBy(() -> a.find("1995-06-17", breakfast)).hasMessageContaining("no picture");
    }

    @Test
    void bigPicturesAreThinnedOutAndBadJsonIsTheSitesFault() throws Exception {
        ByteArrayOutputStream big = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4000, 2400, BufferedImage.TYPE_BYTE_GRAY), "png", big);
        assertThat(Web.decode(big.toByteArray()).getWidth()).isEqualTo(2000);
        assertThat(Web.decode("not a picture".getBytes())).isNull();
        assertThatThrownBy(() -> Web.parse("<html>", "u")).isInstanceOf(IllegalStateException.class);
    }
}
