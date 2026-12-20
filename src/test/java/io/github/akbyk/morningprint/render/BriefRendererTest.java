package io.github.akbyk.morningprint.render;

import io.github.akbyk.morningprint.model.CalendarEvent;
import io.github.akbyk.morningprint.model.DailyBrief;
import io.github.akbyk.morningprint.model.TodoTask;
import io.github.akbyk.morningprint.model.WeatherReport;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Renders a sample brief to target/sample-brief.png, so you can tweak the layout
 * without the printer or any API keys: run `mvn test -Dtest=BriefRendererTest` and open the PNG.
 */
class BriefRendererTest {

    @Test
    void rendersSampleBriefAndEncodesIt() throws Exception {
        LocalDate d = LocalDate.of(2026, 12, 19);
        var hourly = List.of(
                new WeatherReport.HourlyPoint(LocalTime.of(9, 0), 3, 3, 10, true),
                new WeatherReport.HourlyPoint(LocalTime.of(12, 0), 7, 61, 60, true),
                new WeatherReport.HourlyPoint(LocalTime.of(15, 0), 8, 80, 70, true),
                new WeatherReport.HourlyPoint(LocalTime.of(18, 0), 5, 2, 20, false),
                new WeatherReport.HourlyPoint(LocalTime.of(21, 0), 2, 0, 0, false));
        var weather = new WeatherReport("Konuralp, Düzce", 2.4, -1.2, 2, true, 8.6, 0.8, 61, 70, 3.4, 18.0,
                LocalTime.of(8, 9), LocalTime.of(16, 52), hourly);
        var events = List.of(
                new CalendarEvent("Genç Tema fidan dikimi", d.atStartOfDay(), d.plusDays(1).atStartOfDay(), true, null, "Personal"),
                new CalendarEvent("Bitirme projesi danışman görüşmesi", d.atTime(10, 0), d.atTime(11, 0), false,
                        "Mühendislik Fakültesi, B-204", "School"),
                new CalendarEvent("Ebru course", d.atTime(14, 30), d.atTime(16, 30), false, "Kültür Merkezi", "Personal"));
        var tasks = List.of(
                new TodoTask("Finish library module ER diagram", "School", 1, d.minusDays(2), null, true),
                new TodoTask("Apply to OBSS junior developer role", "Career", 2, d, LocalTime.of(12, 0), false),
                new TodoTask("Buy thermal paper rolls", "Daily Quests", 4, d, null, false));
        var brief = new DailyBrief(d, ZonedDateTime.of(d, LocalTime.of(7, 0), ZoneId.of("Europe/Istanbul")),
                weather, events, tasks, Map.of());

        BufferedImage img = new BriefRenderer(new Fonts(), "MEOW TIMES", "Konuralp, Düzce").render(brief);
        assertThat(img.getWidth()).isEqualTo(576);

        File out = new File("target/sample-brief.png");
        out.getParentFile().mkdirs();
        ImageIO.write(img, "png", out);

        byte[] bytes = EscPosEncoder.encode(img, 3, true);
        assertThat(bytes[0]).isEqualTo((byte) 0x1B);
        assertThat(bytes[1]).isEqualTo((byte) '@');
        // ends with GS V 66 0 (feed + partial cut)
        assertThat(bytes[bytes.length - 4]).isEqualTo((byte) 0x1D);
        assertThat(bytes[bytes.length - 3]).isEqualTo((byte) 'V');
    }
}
