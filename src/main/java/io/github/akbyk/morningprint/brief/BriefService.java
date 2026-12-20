package io.github.akbyk.morningprint.brief;

import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.CalendarEvent;
import io.github.akbyk.morningprint.model.DailyBrief;
import io.github.akbyk.morningprint.model.TodoTask;
import io.github.akbyk.morningprint.model.WeatherReport;
import io.github.akbyk.morningprint.render.BriefRenderer;
import io.github.akbyk.morningprint.render.EscPosEncoder;
import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.NoteRenderer;
import io.github.akbyk.morningprint.source.CalendarClient;
import io.github.akbyk.morningprint.source.TelegramFiles;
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
    private final TelegramFiles telegram;
    private final BriefRenderer renderer;
    private final NoteRenderer notes;

    public BriefService(BriefProperties props, WeatherClient weather, CalendarClient calendar, TodoistClient todoist,
                        TelegramFiles telegram) {
        this.props = props;
        this.weather = weather;
        this.calendar = calendar;
        this.todoist = todoist;
        this.telegram = telegram;
        Fonts fonts = new Fonts();
        this.renderer = new BriefRenderer(fonts, props.title(), props.weather().displayLabel());
        this.notes = new NoteRenderer(fonts);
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
        return encode(renderImage(date));
    }

    // ---------------------------------------------------------------- Telegram bot jobs

    /** Only the tasks, fetched fresh: whatever is still open in Todoist right now. */
    public DailyBrief buildTodo() {
        Map<String, String> errors = new LinkedHashMap<>();
        List<TodoTask> tasks = List.of();
        if (!todoist.isConfigured()) {
            errors.put("tasks", "No Todoist token configured");
        } else {
            try {
                tasks = todoist.fetch(today());
            } catch (RuntimeException e) {
                log.warn("tasks failed", e);
                String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                errors.put("tasks", "Todoist unavailable: " + (msg.length() > 90 ? msg.substring(0, 90) + "…" : msg));
            }
        }
        return new DailyBrief(today(), ZonedDateTime.now(props.zone()), null, List.of(), tasks, errors);
    }

    public BufferedImage renderTodoImage() {
        return renderer.renderTodo(buildTodo());
    }

    public byte[] todoEscPos() {
        return encode(renderTodoImage());
    }

    /** @param from a friend's name for the header, or null for your own notes */
    public BufferedImage renderNoteImage(String text, String from) {
        String t = text == null ? "" : text;
        if (t.length() > 3000) t = t.substring(0, 3000) + "…";
        return notes.renderText(t, ZonedDateTime.now(props.zone()), from);
    }

    public byte[] noteEscPos(String text, String from) {
        return encode(renderNoteImage(text, from));
    }

    public byte[] photoEscPos(String fileId, String caption, String from) {
        BufferedImage photo = telegram.downloadPhoto(fileId);
        return encode(notes.renderPhoto(photo, caption, ZonedDateTime.now(props.zone()), from));
    }

    private byte[] encode(BufferedImage image) {
        BriefProperties.Printer p = props.printer();
        return EscPosEncoder.encode(image, p.feedLines(), p.cut());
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
