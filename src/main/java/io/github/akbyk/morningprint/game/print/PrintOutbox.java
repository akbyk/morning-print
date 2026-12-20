package io.github.akbyk.morningprint.game.print;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.engine.Outcome;
import io.github.akbyk.morningprint.game.store.GameStore;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * The print path: slips are rendered when they happen and wait in the print_job table; every wake
 * publishes whatever is outside quiet hours as one MQTT message, back to back with a dashed line
 * between slips and a single cut at the end.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class PrintOutbox {

    private static final Logger log = LoggerFactory.getLogger(PrintOutbox.class);

    private final GameStore store;
    private final GameSlips slips;
    private final QuietHours quiet;
    private final MqttPublisher mqtt;
    private final BriefProperties brief;

    public PrintOutbox(GameStore store, GameSlips slips, QuietHours quiet, MqttPublisher mqtt, BriefProperties brief) {
        this.store = store;
        this.slips = slips;
        this.quiet = quiet;
        this.mqtt = mqtt;
        this.brief = brief;
    }

    /** Renders a slip and queues it. Returns the PNG, e.g. to show it in Telegram too. */
    public byte[] enqueue(Outcome.Print p, Instant now) {
        byte[] png = png(slips.compose(p).render());
        store.enqueuePrint(p.type(), p.data(), png, now, quiet.releaseAfter(now));
        return png;
    }

    /**
     * Prints a slip straight away, quiet hours or not (for things you ask for yourself, like
     * /sheet at night). If the broker can't be reached, the slip is queued like any other.
     *
     * @return true if it went to the broker now, false if it was queued instead
     */
    public boolean printNow(Outcome.Print p, Instant now) {
        BufferedImage img = slips.compose(p).render();
        if (mqtt.isConfigured()) {
            int feed = brief.printer() == null ? 0 : brief.printer().feedLines();
            try {
                mqtt.publish(p.type() + "-" + now.toEpochMilli(), EscPosEncoder.encode(img, feed, true));
                return true;
            } catch (Exception e) {
                log.warn("Couldn't publish the {} slip right away, queuing it: {}", p.type(), e.getMessage());
            }
        }
        store.enqueuePrint(p.type(), p.data(), png(img), now, quiet.releaseAfter(now));
        return false;
    }

    public byte[] preview(Outcome.Print p) {
        return png(slips.compose(p).render());
    }

    /**
     * Sends every job that may print now. Call inside a transaction: the rows stay locked until
     * it commits, so two wakes never send the same job.
     *
     * @return how many slips went out
     */
    public int publishDue(Instant now) {
        if (!mqtt.isConfigured() || quiet.isQuiet(now)) return 0;
        List<GameStore.PrintJob> jobs = store.releasablePrints(now);
        if (jobs.isEmpty()) return 0;
        List<BufferedImage> images = new ArrayList<>();
        for (GameStore.PrintJob j : jobs) images.add(read(j.image()));
        int feed = brief.printer() == null ? 0 : brief.printer().feedLines();
        byte[] escPos = EscPosEncoder.encode(stack(images), feed, true);
        String id = "pg" + jobs.getFirst().id() + "-" + jobs.getLast().id();
        try {
            mqtt.publish(id, escPos);
        } catch (Exception e) {
            log.warn("Couldn't publish {} print job(s) to MQTT, they'll go out on the next wake: {}", jobs.size(), e.getMessage());
            return 0;
        }
        store.markPublished(jobs.stream().map(GameStore.PrintJob::id).toList(), now);
        log.info("Published {} slip(s) as {}", jobs.size(), id);
        return jobs.size();
    }

    /** Slips one after another with a dashed line between them, as one image (so one cut). */
    public static BufferedImage stack(List<BufferedImage> images) {
        int gap = 36;
        int h = 0;
        for (BufferedImage i : images) h += i.getHeight();
        h += gap * (images.size() - 1);
        BufferedImage out = new BufferedImage(TextSlip.WIDTH, Math.max(1, h), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.setColor(Color.BLACK);
        int y = 0;
        for (int k = 0; k < images.size(); k++) {
            if (k > 0) {
                for (int x = 0; x < TextSlip.WIDTH; x += 16) g.fillRect(x, y + gap / 2 - 1, 8, 3);
                y += gap;
            }
            g.drawImage(images.get(k), 0, y, null);
            y += images.get(k).getHeight();
        }
        g.dispose();
        return out;
    }

    static byte[] png(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(img, "png", out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static BufferedImage read(byte[] png) {
        try {
            return ImageIO.read(new ByteArrayInputStream(png));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
