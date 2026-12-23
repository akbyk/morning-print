package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import io.github.akbyk.morningprint.source.Bookmarks;
import io.github.akbyk.morningprint.source.CommonsClient;
import io.github.akbyk.morningprint.source.FeedClient;
import io.github.akbyk.morningprint.source.LaunchClient;
import io.github.akbyk.morningprint.source.PepperClient;
import io.github.akbyk.morningprint.source.TelegramFiles;
import io.github.akbyk.morningprint.web.BriefController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Opens /command.png the way a browser does for every feed, comic and story command, with made-up
 * feeds so it works offline, and saves what comes back to target/command-*.png.
 */
class FeedCommandsPreviewTest {

    @TempDir Path dir;

    private static String rss(String items) {
        return "<rss version=\"2.0\" xmlns:media=\"http://search.yahoo.com/mrss/\"><channel><title>t</title><link>https://t</link><description>d</description>"
                + items + "</channel></rss>";
    }

    private static String item(String title, String link, String html) {
        return "<item><title>" + title + "</title><link>" + link + "</link><pubDate>Tue, 22 Dec 2026 11:20:00 +0000</pubDate><comments>https://news.ycombinator.com/item?id=1</comments>"
                + "<description><![CDATA[" + html + "]]></description></item>";
    }

    private final FeedClient feeds = new FeedClient() {
        @Override public String fetch(String url) {
            if (url.contains("qwantz")) return rss(item("a dinosaur", "https://qwantz.com/1", "<img src=\"http://www.qwantz.com/comics/c.png\" class=\"comic\" title=\"it&#39;s fine\">"));
            if (url.contains("smbc")) return rss(item("Saturday Morning Breakfast Cereal - Rex", "https://s/1", "<img src=\"https://s/tall.webp\"/><p>Hovertext:<br/>Hidden joke.</p>"));
            if (url.endsWith("/illustrations/feed/")) return rss(item("Saw", "/illustrations/saw/", "<img src=\"https://o/s.220x220.jpg\"/> A large saw"));
            if (url.endsWith("/illustrations/saw/")) return "{\"image\": \"https://o/wide.jpg\", \"isPartOf\": {\"@type\": \"Book\", \"name\": \"Saws &amp; Co.\", \"datePublished\": \"1878\"}}";
            if (url.equals("https://365tomorrows.com/feed/")) return rss(item("Thou Shalt Not", "https://365tomorrows.com/s/", "<p>Author: Majoki Not many [&#8230;]</p>"));
            if (url.startsWith("https://365tomorrows.com/")) return "<div class=\"entry-content\"> <p><strong>Author: Majoki</strong></p> <p>Not many folks expected it.</p><p>One.<br />Two.</p> </div> <div class=\"et_post_meta_wrapper\">";
            if (url.contains("FutilityCloset")) return rss(item("Misc", "https://f/1", "<ul><li>First.</li><li>Second.</li></ul>"));
            if (url.contains("publicdomain")) return rss(item("A Collection", "https://p/collection/x", "no") + item("Rilke in Spain", "https://p/essay/rilke", "<div><img src=\"https://p/wide.jpg\"/></div><p>In 1912 he travelled.</p>"));
            if (url.contains("poetryfoundation")) return rss(item("Stand by Me by Ada Poet", "https://p/1", "A line<br>\nanother<br>\n<br>\nlast line<br>\n<h3>Editor's Note</h3><p>no</p>"));
            if (url.contains("hnrss")) return rss(item("Starship Caught", "https://www.space.com/x", "<p>Points: 836</p>").repeat(7));
            if (url.contains("lowtech")) return rss(item("Low-tech Magazine: The Book", "https://l/0", "ad") + item("The Handcart", "https://l/1", "<p>The oldest vehicle.</p>"));
            if (url.contains("/tags/")) return url.contains("cats") ? rss("<item><title/><link>https://m/@bad/1</link><pubDate>Tue, 22 Dec 2026 11:20:00 +0000</pubDate><description>secret</description><media:content url=\"https://m/x.jpg\" medium=\"image\"><media:rating>adult</media:rating></media:content></item>"
                    + item("", "https://sunny.garden/@Jiji/1", "<p>Hello cats</p>")) : rss("");
            throw new IllegalStateException("unexpected " + url);
        }
        @Override public BufferedImage image(String url) {
            return url.contains("tall") ? picture(684, 3000) : picture(735, 500);
        }
    };

    private final CommonsClient commons = new CommonsClient() {
        @Override public Strip krazyKat() { return new Strip("Krazy Kat 1916-04-30", "1916", picture(960, 1125), "https://c"); }
        @Override public Strip littleNemo() { return new Strip("Little Nemo moon", "1905", picture(1280, 1770), "https://c"); }
    };
    private final PepperClient pepper = new PepperClient() {
        @Override public TreeMap<Integer, Episode> episodes(Object period) {
            TreeMap<Integer, Episode> t = new TreeMap<>();
            t.put(1, new Episode(1, "ep01_Potion-of-Flight", 3));
            t.put(2, new Episode(2, "ep02_Rainbow-Potions", 2));
            return t;
        }
        @Override public BufferedImage page(Episode e, int page) { return picture(1200, 1660); }
    };
    private final LaunchClient launches = new LaunchClient() {
        @Override public Launch next(Instant now) {
            return new Launch("Falcon 9 Block 5", "Starlink Group 12-3", "Internet satellites.", "SpaceX", "SLC-40", "Cape Canaveral",
                    now.plusSeconds(12_000), true, "Minute", "Go for Launch");
        }
    };

    private final BriefProperties props = new BriefProperties("T", null, null, null, null, null, null, null, null);

    private MockMvc browser() {
        CommandService service = new CommandService(List.of(new DinoCommand(feeds), new SmbcCommand(feeds), new EngravingCommand(feeds),
                new TomorrowCommand(feeds), new ClosetCommand(feeds), new PdrCommand(feeds), new PoemDayCommand(feeds), new HnCommand(feeds),
                new LowtechCommand(feeds), new HashtagCommand(feeds), new OldComicCommand(commons), new LaunchCommand(launches),
                new PepperCommand(pepper, new Bookmarks(null, dir.resolve("b.properties"))), new FableCommand(), new StoryCommand()),
                props, new TelegramFiles(props));
        return MockMvcBuilders.standaloneSetup(new BriefController(null, null, props, service)).build();
    }

    private static BufferedImage picture(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setPaint(new GradientPaint(0, 0, Color.WHITE, w, h, Color.GRAY));
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.fillOval(20, 20, 60, 60);
        g.dispose();
        return img;
    }

    @ParameterizedTest
    @CsvSource({"dino,'',800", "smbc,'',2500", "engraving,'',400", "tomorrow,'',250", "closet,'',180", "pdr,'',600", "poemday,'',300",
            "hn,'',500", "lowtech,'',300", "hashtag,cats,120", "hashtag,#cats,120", "oldcomic,krazy,700", "oldcomic,nemo,900",
            "pepper,1 2,800", "launch,'',400", "fable,'',300", "story,'',300"})
    void preview(String name, String args, int atLeast) throws Exception {
        byte[] png = browser().perform(get("/command.png").param("name", name).param("args", args))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target", "command-" + name + (name.equals("oldcomic") ? "-" + args : "") + ".png"), png);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(img.getWidth()).isEqualTo(576);
        assertThat(img.getHeight()).isGreaterThan(atLeast);
        assertThat(EscPosEncoder.encode(img, 0, true).length).isLessThan(700_000);  // has to fit the ESP32's storage
    }

    private void refused(String name, String args, String why) throws Exception {
        assertThat(browser().perform(get("/command.png").param("name", name).param("args", args))
                .andExpect(status().isUnprocessableContent()).andReturn().getResponse().getContentAsString()).contains(why);
    }

    @Test
    void explainsWhatToFix() throws Exception {
        refused("hashtag", "", "like this");
        refused("hashtag", "a/../b", "like this");
        refused("hashtag", "nothinghere", "No printable posts");
        refused("oldcomic", "garfield", "krazy");
        refused("pepper", "7 1", "no episode 7");
        refused("pepper", "1 9", "pages 1 to 3");
    }

    @Test
    void pepperGoesInOrderAndSkipsTheCredits() throws Exception {
        TreeMap<Integer, PepperClient.Episode> eps = pepper.episodes("x");
        assertThat(PepperCommand.next(eps, null)).containsExactly(1, 1);
        assertThat(PepperCommand.next(eps, "1 1")).containsExactly(1, 2);
        assertThat(PepperCommand.next(eps, "1 2")).containsExactly(2, 1);  // page 3 is the credits
        assertThatThrownBy(() -> PepperCommand.next(eps, "2 1")).hasMessageContaining("read all");

        Bookmarks b = new Bookmarks(null, dir.resolve("b.properties"));
        for (String at : List.of("1 1", "1 2", "2 1")) {
            preview("pepper", "", 800);
            assertThat(b.get("pepper")).contains(at);
        }
        refused("pepper", "next", "read all");
    }

    @Test
    void helpIsGroupedAndHidesPrivateCommandsFromFriends() {
        PrintCommand mine = new PrintCommand() {
            @Override public String name() { return "todo"; }
            @Override public String description() { return "my tasks"; }
            @Override public boolean ownerOnly() { return true; }
            @Override public int order() { return 2; }
            @Override public BufferedImage render(CommandRequest request) { return null; }
        };
        CommandService service = new CommandService(List.of(new HnCommand(feeds), new SmbcCommand(feeds), mine, new DinoCommand(feeds)),
                props, new TelegramFiles(props));
        assertThat(service.help(false)).containsSubsequence("JUST FOR YOU", "/todo", "COMICS", "/dino", "/smbc", "NEWS", "/hn", "/help")
                .containsOnlyOnce("COMICS");
        assertThat(service.help(true)).contains("/dino", "/help").doesNotContain("todo", "JUST FOR YOU");
    }

    @Test
    void textDetails() {
        assertThat(PoemDayCommand.poem("Stand by Me by Ada Poet", "a<br>b<br><br>c<h3>Editor's Note</h3>x"))
                .isEqualTo(new io.github.akbyk.morningprint.source.PoemClient.Poem("Stand by Me", "Ada Poet", List.of("a", "b", "", "c")));
        assertThat(LaunchCommand.countdown(Duration.ofMinutes(200))).isEqualTo("in 3 h 20 min");
        assertThat(LaunchCommand.countdown(Duration.ofHours(52))).isEqualTo("in 2 days 4 h");
        assertThat(HashtagCommand.author("https://sunny.garden/@Jiji/1")).containsExactly("@Jiji", "sunny.garden");
    }

    @Test
    void bundledTalesAreComplete() {
        for (String file : List.of("fables", "stories")) {
            List<Tale> tales = Tale.load("/text/" + file + ".json");
            assertThat(tales).hasSizeGreaterThan(80).allSatisfy(t -> {
                assertThat(t.title()).isNotBlank();
                assertThat(t.text()).hasSizeGreaterThan(80).doesNotContain("Illustration", "Gutenberg");
                assertThat(t.moral()).isNotBlank();
            });
        }
    }
}
