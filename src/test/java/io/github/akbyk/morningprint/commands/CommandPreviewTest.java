package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import io.github.akbyk.morningprint.source.ApodClient;
import io.github.akbyk.morningprint.source.PoemClient;
import io.github.akbyk.morningprint.source.TelegramFiles;
import io.github.akbyk.morningprint.source.XkcdClient;
import io.github.akbyk.morningprint.web.BriefController;
import org.junit.jupiter.api.Test;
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
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Opens /command.png the way a browser does for /xkcd, /poem and /apod, with made-up content so it
 * works offline, and saves what comes back to target/command-*.png.
 */
class CommandPreviewTest {

    private final XkcdClient xkcd = new XkcdClient() {
        @Override public Comic find(String which, LocalDate today) {
            int w = which.equals("tall") ? 400 : which.equals("endless") ? 300 : 740;
            int h = which.equals("tall") ? 600 : which.equals("endless") ? 9000 : 250;
            return new Comic(3340, "Landing Rockets", "It's just that it's not on the licensing exam, so we never had to learn it.",
                    LocalDate.of(2026, 12, 21), which.equals("1663") ? null : picture(w, h, Color.WHITE, Color.WHITE));
        }
    };
    private final PoemClient poems = new PoemClient() {
        @Override public Poem random() {
            return new Poem("On My Wedding-Day", "George Gordon, Lord Byron", List.of("Here's a happy New Year! but with reason",
                    "I beg you'll permit me to say—", "", "Wish me many returns of the Season,", "But as few as you please of the Day."));
        }
    };
    private final ApodClient apod = new ApodClient() {
        @Override public Picture find(String day, ZonedDateTime now) {
            boolean video = day.equals("2026-12-22");
            return new Picture("The Great Barred Spiral Galaxy", LocalDate.of(2026, 12, 21), "Have you heard of island universes? This is one.",
                    "NASA", video, picture(1152, 860, Color.BLACK, Color.LIGHT_GRAY), "https://youtu.be/_3pqiS2mtrI");
        }
    };

    private final BriefProperties props = new BriefProperties("T", null, null, null, null, null, null, null, null);
    private final CommandService service = new CommandService(
            List.of(new XkcdCommand(xkcd), new PoemCommand(poems), new ApodCommand(apod)), props, new TelegramFiles(props));
    private final MockMvc browser = MockMvcBuilders.standaloneSetup(new BriefController(null, null, props, service)).build();

    private static BufferedImage picture(int w, int h, Color from, Color to) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setPaint(new GradientPaint(0, 0, from, w, h, to));
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.drawRect(5, 5, w - 11, h - 11);
        g.fillOval(20, 20, 60, 60);
        g.drawString("THIS WAY UP", 100, 50);
        g.dispose();
        return img;
    }

    private BufferedImage preview(String name, String args, String file) throws Exception {
        byte[] png = browser.perform(get("/command.png").param("name", name).param("args", args))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.IMAGE_PNG))
                .andReturn().getResponse().getContentAsByteArray();
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target", "command-" + file + ".png"), png);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(png));
        assertThat(img.getWidth()).isEqualTo(576);
        // The ESP32 saves each job in about 1.3 MB of flash, shared with waiting game slips.
        assertThat(EscPosEncoder.encode(img, 0, true).length).isLessThan(500_000);
        return img;
    }

    @Test
    void xkcdPreview() throws Exception {
        assertThat(preview("xkcd", "", "xkcd").getHeight()).isGreaterThan(740 * 576 / 250);  // sideways, so it's long
        assertThat(preview("xkcd", "tall", "xkcd-tall").getHeight()).isBetween(864, 1300);
        for (String bad : List.of("endless", "1663")) {
            String message = browser.perform(get("/command.png").param("name", "xkcd").param("args", bad))
                    .andExpect(status().isUnprocessableContent()).andReturn().getResponse().getContentAsString();
            assertThat(message).contains("https://xkcd.com/3340");
        }
    }

    @Test
    void poemPreview() throws Exception {
        assertThat(preview("poem", "", "poem").getHeight()).isBetween(300, 900);
    }

    @Test
    void apodPreview() throws Exception {
        int picture = preview("apod", "", "apod").getHeight();
        assertThat(preview("apod", "2026-12-22", "apod-video").getHeight()).isGreaterThan(picture + 100);  // the QR code
    }

    @Test
    void helpListsThem() {
        assertThat(service.help(true)).contains("/xkcd", "/poem", "/apod");
    }
}
