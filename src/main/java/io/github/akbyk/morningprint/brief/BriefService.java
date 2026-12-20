package io.github.akbyk.morningprint.brief;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.CalendarEvent;
import io.github.akbyk.morningprint.model.DailyBrief;
import io.github.akbyk.morningprint.model.TodoTask;
import io.github.akbyk.morningprint.model.WeatherReport;
import io.github.akbyk.morningprint.render.BriefRenderer;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.source.CalendarClient;
import io.github.akbyk.morningprint.source.TodoistClient;
import io.github.akbyk.morningprint.source.WeatherClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Gathers weather, calendar and tasks, and turns them into an image or printer bytes.
 * Each source fails independently: if Todoist is down you still get weather and calendar,
 * plus a short note on the paper saying what went wrong.
 */
@Service
public class BriefService {

    private static final Logger log = LoggerFactory.getLogger(BriefService.class);

    private final BriefProperties props;
    private final WeatherClient weather;
    private final CalendarClient calendar;
    private final TodoistClient todoist;
    private final BriefRenderer renderer;

    public BriefService(BriefProperties props, WeatherClient weather, CalendarClient calendar, TodoistClient todoist) {
        this.props = props;
        this.weather = weather;
        this.calendar = calendar;
        this.todoist = todoist;
        this.renderer = new BriefRenderer(new Fonts(), props.title(), props.weather().displayLabel());
    }

    public LocalDate today() {
        return LocalDate.now(props.zone());
    }

    public DailyBrief build(LocalDate date) {
        Map<String, String> errors = new LinkedHashMap<>();

        // The three sources are independent, so fetch them in parallel.
        CompletableFuture<WeatherReport> w = CompletableFuture.supplyAsync(() -> weather.fetch(date));
        CompletableFuture<List<CalendarEvent>> c = calendar.feeds().isEmpty()
                ? CompletableFuture.completedFuture(List.of())
                : CompletableFuture.supplyAsync(() -> calendar.fetch(date));
        CompletableFuture<List<TodoTask>> t = todoist.isConfigured()
                ? CompletableFuture.supplyAsync(() -> todoist.fetch(date))
                : CompletableFuture.completedFuture(List.of());

        WeatherReport weatherReport = join(w, null, "weather", "Weather unavailable", errors);
        List<CalendarEvent> events = join(c, List.of(), "calendar", "Calendar unavailable", errors);
        List<TodoTask> tasks = join(t, List.of(), "tasks", "Todoist unavailable", errors);

        if (calendar.feeds().isEmpty()) errors.put("calendar", "No calendar configured");
        if (!todoist.isConfigured()) errors.put("tasks", "No Todoist token configured");

        return new DailyBrief(date, ZonedDateTime.now(props.zone()), weatherReport, events, tasks, errors);
    }

    public BufferedImage renderImage(LocalDate date) {
        return renderer.render(build(date));
    }

    public byte[] renderEscPos(LocalDate date) {
        BriefProperties.Printer p = props.printer();
        return EscPosEncoder.encode(renderImage(date), p.feedLines(), p.cut());
    }

    private static <T> T join(CompletableFuture<T> f, T fallback, String key, String label, Map<String, String> errors) {
        try {
            return f.join();
        } catch (RuntimeException e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            log.warn("{} failed", key, cause);
            String msg = cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
            if (msg.length() > 90) msg = msg.substring(0, 90) + "…";
            errors.put(key, label + ": " + msg);
            return fallback;
        }
    }
}
