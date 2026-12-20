package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * /habit read: a month of big boxes to paint in, one per day, like a box painting.
 * /habit read, water, stretch: one row of boxes per habit (up to 6).
 * Add "next" at the end for next month.
 */
@Component
public class HabitCommand implements PrintCommand {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final int MAX_HABITS = 6;

    @Override public String name() { return "habit"; }
    @Override public String usage() { return "<habit> or <habit, habit, ...> (add \"next\" for next month)"; }
    @Override public String description() { return "a month of boxes to paint in"; }
    @Override public int order() { return 70; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String args = request.args().strip();
        YearMonth month = YearMonth.from(request.now());
        if (args.toLowerCase(Locale.ROOT).matches(".*\\b(next|sonraki)$")) {
            month = month.plusMonths(1);
            args = args.replaceFirst("(?i)\\s*\\b(next|sonraki)$", "").strip();
        }
        if (args.isBlank()) {
            throw new CommandException("Tell me the habit: /habit read 20 pages, or several: /habit read, water, stretch");
        }
        List<String> habits = new ArrayList<>(Arrays.stream(args.split("[,\\n]"))
                .map(String::strip).filter(s -> !s.isEmpty()).toList());
        if (habits.size() > MAX_HABITS) {
            throw new CommandException("That's a lot of habits! Up to " + MAX_HABITS + " fit on one slip.");
        }
        LocalDate today = request.now().toLocalDate();
        return habits.size() == 1
                ? single(habits.getFirst(), month, today, request, Fonts.shared())
                : multi(habits, month, today, request, Fonts.shared());
    }

    /** One habit: the month as a calendar of big boxes. */
    static BufferedImage single(String habit, YearMonth month, LocalDate today, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 1600);
        slip.header("HABIT", month.format(MONTH).toUpperCase(Locale.ENGLISH));
        if (request.from() != null) slip.text(fonts.italic(18f), "a nudge from " + request.from()).space(4);
        slip.centered(fonts.black(36f), habit).space(4);
        slip.centered(fonts.italic(17f), "Paint a box every day you do it.").space(10);

        int cell = Slip.CONTENT / 7;
        int left = (Slip.WIDTH - cell * 7) / 2;
        Graphics2D g = slip.g();
        g.setFont(Slip.tracked(fonts.bold(14f), 0.1f));
        FontMetrics fm = g.getFontMetrics();
        String[] names = {"MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"};
        int top = slip.y();
        for (int i = 0; i < 7; i++) {
            g.drawString(names[i], left + i * cell + (cell - fm.stringWidth(names[i])) / 2, top + fm.getAscent());
        }
        top += fm.getAscent() + fm.getDescent() + 6;

        int offset = month.atDay(1).getDayOfWeek().getValue() - DayOfWeek.MONDAY.getValue();
        int days = month.lengthOfMonth();
        int rows = (offset + days + 6) / 7;
        g.setFont(fonts.regular(13f));
        fm = g.getFontMetrics();
        int pad = 4;
        for (int d = 1; d <= days; d++) {
            int idx = offset + d - 1;
            int x = left + (idx % 7) * cell + pad / 2, y = top + (idx / 7) * cell + pad / 2;
            int size = cell - pad;
            boolean isToday = month.atDay(d).equals(today);
            g.setStroke(new BasicStroke(isToday ? 4f : 2f));
            g.drawRect(x, y, size, size);
            g.drawString(String.valueOf(d), x + 5, y + fm.getAscent() + 3);
        }
        slip.y(top + rows * cell + 14);
        slip.text(fonts.regular(18f), "Days painted:  ______  /  " + days).space(6);
        return slip.finish();
    }

    /** Several habits: a row of small boxes per habit, the month split over two blocks. */
    static BufferedImage multi(List<String> habits, YearMonth month, LocalDate today, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 2000);
        slip.header("HABITS", month.format(MONTH).toUpperCase(Locale.ENGLISH));
        if (request.from() != null) slip.text(fonts.italic(18f), "a nudge from " + request.from()).space(4);
        slip.text(fonts.italic(17f), "Paint a box every day you do it.").space(10);

        int days = month.lengthOfMonth();
        int[][] blocks = {{1, 16}, {17, days}};
        int nameW = 150;
        int cell = (Slip.CONTENT - nameW) / 16;
        Graphics2D g = slip.g();
        for (int[] block : blocks) {
            int top = slip.y();
            g.setFont(fonts.bold(12f));
            FontMetrics fm = g.getFontMetrics();
            for (int d = block[0]; d <= block[1]; d++) {
                String s = String.valueOf(d);
                int x = Slip.MARGIN + nameW + (d - block[0]) * cell;
                g.drawString(s, x + (cell - fm.stringWidth(s)) / 2, top + fm.getAscent());
            }
            top += fm.getAscent() + fm.getDescent() + 4;
            for (int h = 0; h < habits.size(); h++) {
                int rowTop = top + h * (cell + 6);
                slip.drawText(fonts.bold(17f), habits.get(h), Slip.MARGIN, rowTop + (cell - 22) / 2, nameW - 8, 1, false);
                for (int d = block[0]; d <= block[1]; d++) {
                    int x = Slip.MARGIN + nameW + (d - block[0]) * cell;
                    boolean isToday = month.atDay(d).equals(today);
                    g.setStroke(new BasicStroke(isToday ? 3.5f : 1.8f));
                    g.drawRect(x + 2, rowTop, cell - 4, cell);
                }
            }
            slip.y(top + habits.size() * (cell + 6) + 14);
        }
        return slip.finish();
    }
}
