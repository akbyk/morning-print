package io.github.akbyk.morningprint.render;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.GradientPaint;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** Renders a sample note and photo to target/, so you can check the Telegram layouts without a phone. */
class NoteRendererTest {

    private final NoteRenderer renderer = new NoteRenderer(new Fonts());
    private final ZonedDateTime at = ZonedDateTime.of(2026, 12, 20, 13, 45, 0, 0, ZoneId.of("Europe/Istanbul"));

    @Test
    void rendersNoteAndDropsEmoji() throws Exception {
        BufferedImage img = renderer.renderText("Su iç! 💧 ve çamaşırları as", at);
        assertThat(img.getWidth()).isEqualTo(576);
        ImageIO.write(img, "png", new File("target/sample-note.png"));
        assertThat(NoteRenderer.printable("a 💧 b", new Fonts().regular(30f))).isEqualTo("a b");
    }

    @Test
    void rendersPhoto() throws Exception {
        BufferedImage photo = new BufferedImage(1200, 800, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = photo.createGraphics();
        g.setPaint(new GradientPaint(0, 0, Color.BLACK, 1200, 800, Color.WHITE));
        g.fillRect(0, 0, 1200, 800);
        g.dispose();

        BufferedImage img = renderer.renderPhoto(photo, "A gradient, dithered", at);
        assertThat(img.getWidth()).isEqualTo(576);
        ImageIO.write(img, "png", new File("target/sample-photo.png"));
    }
}
