package io.github.akbyk.morningprint.render;

import io.github.akbyk.morningprint.model.CalendarEvent;
import io.github.akbyk.morningprint.model.DailyBrief;
import io.github.akbyk.morningprint.model.TodoTask;
import io.github.akbyk.morningprint.model.WeatherReport;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.TextAttribute;
import java.awt.image.BufferedImage;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Lays out a {@link DailyBrief} as a narrow black-and-white "newspaper" image, 576 px wide,
 * which is the full 72 mm print width of an 80 mm printer at 203 dpi.
 *
 * The output is a 1-bit image, so what you see in /preview.png is exactly what gets printed.
 */
public class BriefRenderer {

    public static final int WIDTH = 576;
    private static final int MARGIN = 12;
    private static final int CONTENT = WIDTH - 2 * MARGIN;

    private static final DateTimeFormatter DATELINE =
            DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter HM = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final Fonts fonts;
    private final String title;
    private final String placeLabel;

    public BriefRenderer(Fonts fonts, String title, String placeLabel) {
        this.fonts = fonts;
        this.title = title;
        this.placeLabel = placeLabel;
    }

    public BufferedImage render(DailyBrief brief) {
        // Draw on a tall canvas, then crop to the height actually used.
        BufferedImage canvas = new BufferedImage(WIDTH, 6000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        g.setColor(Color.BLACK);

        int y = 4;
        y = masthead(g, brief, y);
        y = weather(g, brief, y);
        y = schedule(g, brief, y);
        y = tasks(g, brief, y);
        y = footer(g, brief, y);
        g.dispose();

        return toOneBit(canvas, Math.min(y, canvas.getHeight()));
    }

    /** Just the to-do list, for printing a fresh copy during the day. */
    public BufferedImage renderTodo(DailyBrief brief) {
        BufferedImage canvas = new BufferedImage(WIDTH, 5000, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());
        g.setColor(Color.BLACK);

        int y = 6;
        g.setFont(tracked(fonts.bold(16f), 0.08f));
        FontMetrics fm = g.getFontMetrics();
        int base = y + fm.getAscent();
        g.drawString(brief.date().format(DATELINE).toUpperCase(Locale.ENGLISH), MARGIN, base);
        String time = brief.generatedAt().toLocalTime().format(HM);
        g.drawString(time, MARGIN + CONTENT - fm.stringWidth(time), base);
        y = base + fm.getDescent() + 8;
        y = tasks(g, brief, y);
        y = footer(g, brief, y);
        g.dispose();
        return toOneBit(canvas, Math.min(y, canvas.getHeight()));
    }

    // ---------------------------------------------------------------- sections

    private int masthead(Graphics2D g, DailyBrief b, int y) {
        g.fillRect(MARGIN, y, CONTENT, 5);
        y += 8;
        g.fillRect(MARGIN, y, CONTENT, 1);
        y += 6;

        Font f = fitToWidth(g, fonts.masthead(72f), title, CONTENT);
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int baseline = y + fm.getAscent() - 6;
        g.drawString(title, MARGIN + (CONTENT - fm.stringWidth(title)) / 2, baseline);
        y = baseline + fm.getDescent() - 2;

        g.fillRect(MARGIN, y, CONTENT, 1);
        y += 5;
        Font small = tracked(fonts.bold(16f), 0.08f);
        g.setFont(small);
        fm = g.getFontMetrics();
        int lineBase = y + fm.getAscent();
        String left = b.date().format(DATELINE).toUpperCase(Locale.ENGLISH);
        String right = "NO. " + b.date().getDayOfYear();
        g.drawString(left, MARGIN, lineBase);
        g.drawString(right, MARGIN + CONTENT - fm.stringWidth(right), lineBase);
        y = lineBase + fm.getDescent() + 4;
        if (placeLabel != null && !placeLabel.isBlank()) {
            g.setFont(fonts.italic(16f));
            fm = g.getFontMetrics();
            lineBase = y + fm.getAscent() - 2;
            g.drawString(placeLabel, MARGIN, lineBase);
            y = lineBase + fm.getDescent() + 4;
        }
        g.fillRect(MARGIN, y, CONTENT, 1);
        y += 3;
        g.fillRect(MARGIN, y, CONTENT, 3);
        return y + 14;
    }

    private int weather(Graphics2D g, DailyBrief b, int y) {
        WeatherReport w = b.weather();
        y = sectionHeader(g, "WEATHER", null, y);
        if (w == null) {
            return errorLine(g, b.errors(), "weather", "Weather unavailable.", y) + 14;
        }

        int top = y;
        WeatherIcons.draw(g, WeatherCodes.icon(w.currentCode()), w.currentIsDay(), MARGIN, top, 112);

        g.setFont(fonts.black(96f));
        FontMetrics fm = g.getFontMetrics();
        String temp = Math.round(w.currentTemp()) + "°";
        int tempX = MARGIN + 124;
        int tempBase = top + 92;
        g.drawString(temp, tempX, tempBase);
        int rightX = Math.max(tempX + fm.stringWidth(temp) + 16, MARGIN + 316);
        int rightW = MARGIN + CONTENT - rightX;

        int ry = top + 4;
        ry = paragraph(g, fonts.bold(24f), WeatherCodes.describe(w.dayCode()), rightX, ry, rightW, 0);
        ry = paragraph(g, fonts.regular(21f),
                "High " + Math.round(w.maxTemp()) + "°  Low " + Math.round(w.minTemp()) + "°", rightX, ry + 2, rightW, 0);
        ry = paragraph(g, fonts.regular(18f), "Feels like " + Math.round(w.feelsLike()) + "° now", rightX, ry + 2, rightW, 0);
        y = Math.max(top + 116, ry) + 6;

        List<String> details = new ArrayList<>();
        if (w.precipChance() != null) {
            String rain = "Rain " + w.precipChance() + "%";
            if (w.precipSum() != null && w.precipSum() >= 0.1) {
                rain += String.format(Locale.ROOT, " (%.1f mm)", w.precipSum());
            }
            details.add(rain);
        }
        if (w.windMax() != null) details.add("Wind up to " + Math.round(w.windMax()) + " km/h");
        if (!details.isEmpty()) {
            y = paragraph(g, fonts.regular(19f), String.join("  ·  ", details), MARGIN, y, CONTENT, 0);
        }
        if (w.sunrise() != null && w.sunset() != null) {
            y = paragraph(g, fonts.regular(19f),
                    "Sunrise " + w.sunrise().format(HM) + "  ·  Sunset " + w.sunset().format(HM), MARGIN, y + 2, CONTENT, 0);
        }

        if (w.hourly() != null && !w.hourly().isEmpty()) {
            y += 10;
            dotted(g, y);
            y += 10;
            int n = w.hourly().size();
            int colW = CONTENT / n;
            int iconSize = 46;
            int bottom = y;
            for (int i = 0; i < n; i++) {
                WeatherReport.HourlyPoint p = w.hourly().get(i);
                int cx = MARGIN + colW * i + colW / 2;
                int cy = y;
                cy = centered(g, fonts.bold(17f), p.time().format(HM), cx, cy);
                WeatherIcons.draw(g, WeatherCodes.icon(p.code()), p.isDay(), cx - iconSize / 2, cy + 2, iconSize);
                cy += iconSize + 4;
                cy = centered(g, fonts.bold(22f), Math.round(p.temp()) + "°", cx, cy);
                if (p.precipChance() != null && p.precipChance() > 0) {
                    cy = centered(g, fonts.regular(15f), p.precipChance() + "%", cx, cy);
                }
                bottom = Math.max(bottom, cy);
            }
            y = bottom;
        }
        return y + 18;
    }

    private int schedule(Graphics2D g, DailyBrief b, int y) {
        List<CalendarEvent> events = b.events();
        String count = events.size() == 1 ? "1 EVENT" : events.size() + " EVENTS";
        y = sectionHeader(g, "TODAY", events.isEmpty() ? null : count, y);
        if (b.errors().containsKey("calendar")) {
            y = errorLine(g, b.errors(), "calendar", null, y);
        }
        if (events.isEmpty()) {
            if (!b.errors().containsKey("calendar")) {
                y = paragraph(g, fonts.italic(21f), "Nothing on the calendar.", MARGIN, y, CONTENT, 0);
            }
            return y + 18;
        }

        int timeW = 96;
        int textX = MARGIN + timeW + 6;
        int textW = MARGIN + CONTENT - textX;
        for (int i = 0; i < events.size(); i++) {
            CalendarEvent e = events.get(i);
            if (i > 0) {
                dotted(g, y);
                y += 10;
            }
            int left = y;
            if (e.allDay()) {
                left = paragraph(g, tracked(fonts.bold(16f), 0.06f), "ALL DAY", MARGIN, left + 4, timeW, 0);
            } else {
                boolean startedEarlier = e.start().toLocalDate().isBefore(b.date());
                String start = startedEarlier ? "…" : e.start().toLocalTime().format(HM);
                left = paragraph(g, fonts.bold(24f), start, MARGIN, left, timeW, 0);
                if (e.end() != null && e.end().isAfter(e.start())) {
                    String end = e.end().toLocalDate().isAfter(b.date())
                            ? "→ " + e.end().format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))
                            : "–" + e.end().toLocalTime().format(HM);
                    left = paragraph(g, fonts.regular(17f), end, MARGIN, left, timeW, 0);
                }
            }
            int right = paragraph(g, fonts.regular(23f), e.title(), textX, y, textW, 3);
            if (e.location() != null && !e.location().isBlank()) {
                right = paragraph(g, fonts.italic(17f), e.location(), textX, right, textW, 2);
            }
            y = Math.max(left, right) + 8;
        }
        return y + 12;
    }

    private int tasks(Graphics2D g, DailyBrief b, int y) {
        List<TodoTask> tasks = b.tasks();
        long overdue = tasks.stream().filter(TodoTask::overdue).count();
        String count = tasks.isEmpty() ? null
                : tasks.size() + (overdue > 0 ? "  ·  " + overdue + " OVERDUE" : "");
        y = sectionHeader(g, "TO DO", count, y);
        if (b.errors().containsKey("tasks")) {
            y = errorLine(g, b.errors(), "tasks", null, y);
        }
        if (tasks.isEmpty()) {
            if (!b.errors().containsKey("tasks")) {
                y = paragraph(g, fonts.italic(21f), "No tasks due today.", MARGIN, y, CONTENT, 0);
            }
            return y + 18;
        }

        int box = 20;
        int textX = MARGIN + box + 16;
        int textW = MARGIN + CONTENT - textX;
        for (TodoTask t : tasks) {
            Font f = t.priority() == 1 ? fonts.bold(23f) : fonts.regular(23f);
            g.setFont(f);
            FontMetrics fm = g.getFontMetrics();
            int capTop = y + fm.getAscent() - fm.getAscent() * 72 / 100;
            g.setStroke(new BasicStroke(2.5f));
            g.drawRect(MARGIN + 3, capTop, box, box);

            int ty = paragraph(g, f, t.content(), textX, y, textW, 3);
            List<String> meta = new ArrayList<>();
            if (t.overdue() && t.dueDate() != null) meta.add("OVERDUE since " + t.dueDate().format(SHORT_DATE));
            if (t.dueTime() != null) meta.add(t.dueTime().format(HM));
            if (t.priority() < 4) meta.add("p" + t.priority());
            if (t.project() != null && !t.project().isBlank()) meta.add("#" + t.project());
            if (!meta.isEmpty()) {
                Font metaFont = t.overdue() ? fonts.bold(16f) : fonts.regular(16f);
                ty = paragraph(g, metaFont, String.join("  ·  ", meta), textX, ty, textW, 1);
            }
            y = ty + 10;
        }
        return y + 8;
    }

    private int footer(Graphics2D g, DailyBrief b, int y) {
        g.fillRect(MARGIN, y, CONTENT, 3);
        y += 6;
        g.fillRect(MARGIN, y, CONTENT, 1);
        y += 8;
        String printed = "Printed " + b.generatedAt().toLocalTime().withNano(0).format(HM);
        y = centered(g, fonts.italic(15f), printed, MARGIN + CONTENT / 2, y);
        return y + 10;
    }

    // ---------------------------------------------------------------- helpers

    /** A black bar with white letter-spaced text; optional right-aligned note. */
    private int sectionHeader(Graphics2D g, String label, String note, int y) {
        int h = 32;
        g.setColor(Color.BLACK);
        g.fillRect(MARGIN, y, CONTENT, h);
        g.setColor(Color.WHITE);
        g.setFont(tracked(fonts.black(19f), 0.18f));
        FontMetrics fm = g.getFontMetrics();
        int base = y + (h + fm.getAscent() - fm.getDescent()) / 2;
        g.drawString(label, MARGIN + 10, base);
        if (note != null) {
            g.setFont(tracked(fonts.bold(15f), 0.08f));
            fm = g.getFontMetrics();
            g.drawString(note, MARGIN + CONTENT - 10 - fm.stringWidth(note), base);
        }
        g.setColor(Color.BLACK);
        return y + h + 10;
    }

    private int errorLine(Graphics2D g, Map<String, String> errors, String key, String fallback, int y) {
        String msg = errors.getOrDefault(key, fallback);
        if (msg == null) return y;
        return paragraph(g, fonts.italic(17f), "(" + msg + ")", MARGIN, y, CONTENT, 3) + 4;
    }

    /**
     * Draws word-wrapped text with its top at {@code y} and returns the y below the last line.
     *
     * @param maxLines 0 for unlimited; otherwise extra text is cut with an ellipsis
     */
    private int paragraph(Graphics2D g, Font f, String text, int x, int y, int width, int maxLines) {
        if (text == null || text.isBlank()) return y;
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        List<String> lines = wrap(text.strip(), fm, width);
        if (maxLines > 0 && lines.size() > maxLines) {
            lines = new ArrayList<>(lines.subList(0, maxLines));
            String last = lines.get(maxLines - 1);
            while (!last.isEmpty() && fm.stringWidth(last + "…") > width) {
                last = last.substring(0, last.length() - 1);
            }
            lines.set(maxLines - 1, last.stripTrailing() + "…");
        }
        int lineH = fm.getAscent() + fm.getDescent();
        for (String line : lines) {
            g.drawString(line, x, y + fm.getAscent());
            y += lineH;
        }
        return y;
    }

    private int centered(Graphics2D g, Font f, String text, int cx, int y) {
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, cx - fm.stringWidth(text) / 2, y + fm.getAscent());
        return y + fm.getAscent() + fm.getDescent();
    }

    static List<String> wrap(String text, FontMetrics fm, int width) {
        List<String> lines = new ArrayList<>();
        for (String hardLine : text.split("\\R")) {
            StringBuilder line = new StringBuilder();
            for (String word : hardLine.split("\\s+")) {
                if (word.isEmpty()) continue;
                String candidate = line.isEmpty() ? word : line + " " + word;
                if (fm.stringWidth(candidate) <= width) {
                    line.setLength(0);
                    line.append(candidate);
                    continue;
                }
                if (!line.isEmpty()) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                // A single word wider than the line (long URLs etc.): break it by characters.
                while (fm.stringWidth(word) > width) {
                    int cut = 1;
                    while (cut < word.length() && fm.stringWidth(word.substring(0, cut + 1)) <= width) cut++;
                    lines.add(word.substring(0, cut));
                    word = word.substring(cut);
                }
                line.append(word);
            }
            if (!line.isEmpty()) lines.add(line.toString());
        }
        return lines;
    }

    private void dotted(Graphics2D g, int y) {
        for (int x = MARGIN; x < MARGIN + CONTENT; x += 6) {
            g.fillRect(x, y, 3, 2);
        }
    }

    private Font fitToWidth(Graphics2D g, Font f, String text, int width) {
        Font current = f;
        while (current.getSize2D() > 20f && g.getFontMetrics(current).stringWidth(text) > width) {
            current = current.deriveFont(current.getSize2D() - 2f);
        }
        return current;
    }

    private static Font tracked(Font f, float tracking) {
        return f.deriveFont(Map.of(TextAttribute.TRACKING, tracking));
    }

    /** Thresholds the antialiased drawing to pure black and white, like the printer will. */
    private static BufferedImage toOneBit(BufferedImage src, int height) {
        BufferedImage out = new BufferedImage(WIDTH, height, BufferedImage.TYPE_BYTE_BINARY);
        int black = Color.BLACK.getRGB();
        int white = Color.WHITE.getRGB();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < WIDTH; x++) {
                int rgb = src.getRGB(x, y);
                int lum = (((rgb >> 16) & 0xFF) * 299 + ((rgb >> 8) & 0xFF) * 587 + (rgb & 0xFF) * 114) / 1000;
                out.setRGB(x, y, lum < 150 ? black : white);
            }
        }
        return out;
    }
}
