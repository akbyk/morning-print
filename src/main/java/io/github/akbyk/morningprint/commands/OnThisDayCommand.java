package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.OnThisDayClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * /onthisday: three moments from history and one birthday, kept short on purpose.
 * /onthisday tr uses Turkish Wikipedia (falls back to English if that fails).
 */
@Component
public class OnThisDayCommand implements PrintCommand {

    private static final int EVENTS = 3;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM", Locale.ENGLISH);

    private final OnThisDayClient wiki;
    private final Random random = new SecureRandom();

    public OnThisDayCommand(OnThisDayClient wiki) {
        this.wiki = wiki;
    }

    @Override public String name() { return "onthisday"; }
    @Override public String usage() { return "(add \"tr\" for Turkish)"; }
    @Override public String description() { return "three moments from history, one birthday"; }
    @Override public int order() { return 35; }

    @Override
    public BufferedImage render(CommandRequest request) {
        LocalDate date = request.now().toLocalDate();
        boolean turkish = request.words().length > 0 && request.words()[0].equals("tr");
        OnThisDayClient.Feed feed;
        try {
            feed = wiki.fetch(date, turkish ? "tr" : "en");
        } catch (RuntimeException e) {
            if (!turkish) throw new CommandException("Wikipedia didn't answer just now. Try again in a minute.");
            try {
                feed = wiki.fetch(date, "en");
            } catch (RuntimeException e2) {
                throw new CommandException("Wikipedia didn't answer just now. Try again in a minute.");
            }
        }
        List<OnThisDayClient.Item> pool = usable(feed.selected());
        if (pool.size() < EVENTS) pool = usable(feed.events());
        if (pool.isEmpty()) throw new CommandException("Wikipedia has nothing for today, oddly. Try tomorrow!");

        // A spread of centuries reads better than three events from the same decade.
        List<OnThisDayClient.Item> sorted = new ArrayList<>(pool);
        sorted.sort(Comparator.comparingInt(OnThisDayClient.Item::year));
        List<OnThisDayClient.Item> picked = new ArrayList<>();
        int n = Math.min(EVENTS, sorted.size());
        for (int i = 0; i < n; i++) {
            int from = i * sorted.size() / n, to = (i + 1) * sorted.size() / n;
            picked.add(sorted.get(from + random.nextInt(Math.max(1, to - from))));
        }
        List<OnThisDayClient.Item> births = usable(feed.births());
        OnThisDayClient.Item born = births.isEmpty() ? null : births.get(random.nextInt(Math.min(births.size(), 25)));
        return draw(date, picked, born, request, Fonts.shared());
    }

    private static List<OnThisDayClient.Item> usable(List<OnThisDayClient.Item> items) {
        if (items == null) return new ArrayList<>();
        List<OnThisDayClient.Item> out = new ArrayList<>();
        for (OnThisDayClient.Item i : items) {
            if (i.year() != null && i.text() != null && !i.text().isBlank()) out.add(i);
        }
        Collections.shuffle(out);
        return out;
    }

    static BufferedImage draw(LocalDate date, List<OnThisDayClient.Item> events, OnThisDayClient.Item born,
                              CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 1400);
        slip.header("ON THIS DAY", date.format(DAY).toUpperCase(Locale.ENGLISH));
        if (request.from() != null) slip.text(fonts.italic(18f), "from " + request.from()).space(4);

        int yearW = 78;
        for (OnThisDayClient.Item e : events) {
            int top = slip.y();
            slip.drawText(fonts.black(22f), String.valueOf(e.year()), Slip.MARGIN, top, yearW, 1, false);
            int after = slip.drawText(fonts.regular(19f), e.text(), Slip.MARGIN + yearW, top + 2,
                    Slip.CONTENT - yearW, 3, false);
            slip.y(after + 10);
        }
        if (born != null) {
            slip.dotted();
            int top = slip.y();
            slip.drawText(Slip.tracked(fonts.bold(14f), 0.12f), "BORN", Slip.MARGIN, top + 4, yearW, 1, false);
            int after = slip.drawText(fonts.italic(18f), born.text() + " (" + born.year() + ")",
                    Slip.MARGIN + yearW, top + 2, Slip.CONTENT - yearW, 2, false);
            slip.y(after + 6);
        }
        slip.text(fonts.italic(13f), "from Wikipedia").space(2);
        return slip.finish();
    }
}
