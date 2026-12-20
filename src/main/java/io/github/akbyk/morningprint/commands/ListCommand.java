package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * /list milk, eggs, bread: a checklist to carry around.
 * A title goes before a colon: /list Groceries: milk, eggs, bread.
 * One item per line works too (handy when pasting a list into Telegram).
 */
@Component
public class ListCommand implements PrintCommand {

    private static final int MAX_ITEMS = 40;

    @Override public String name() { return "list"; }
    @Override public String usage() { return "<title:> item, item, ..."; }
    @Override public String description() { return "a checklist"; }
    @Override public int order() { return 75; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String text = request.args().strip();
        String title = null;
        int colon = text.indexOf(':');
        int firstBreak = firstOf(text, ',', '\n');
        if (colon > 0 && (firstBreak < 0 || colon < firstBreak) && !text.substring(0, colon).contains("//")) {
            title = text.substring(0, colon).strip();
            text = text.substring(colon + 1).strip();
        }
        String separator = text.contains("\n") ? "\\n" : ",";
        List<String> items = new ArrayList<>(Arrays.stream(text.split(separator))
                .map(s -> s.strip().replaceFirst("^[-*•]\\s*", ""))
                .filter(s -> !s.isEmpty()).toList());
        if (items.isEmpty()) {
            throw new CommandException("Send it like this: /list Groceries: milk, eggs, bread");
        }
        if (items.size() > MAX_ITEMS) items = items.subList(0, MAX_ITEMS);
        return draw(title, items, request, Fonts.shared());
    }

    private static int firstOf(String s, char a, char b) {
        int i = s.indexOf(a), j = s.indexOf(b);
        if (i < 0) return j;
        if (j < 0) return i;
        return Math.min(i, j);
    }

    static BufferedImage draw(String title, List<String> items, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 4000);
        slip.header("LIST", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "from " + request.from()).space(4);
        if (title != null && !title.isBlank()) slip.text(fonts.black(32f), title).space(8);

        // Big type for short lists, smaller as they grow.
        float size = items.size() <= 8 ? 26f : items.size() <= 16 ? 22f : 19f;
        int box = Math.round(size * 0.85f);
        Graphics2D g = slip.g();
        g.setFont(fonts.regular(size));
        FontMetrics fm = g.getFontMetrics();
        for (String item : items) {
            int top = slip.y();
            int boxTop = top + (fm.getAscent() - box) / 2 + 2;
            g.setStroke(new BasicStroke(2.5f));
            g.drawRect(Slip.MARGIN + 4, boxTop, box, box);
            int after = slip.drawText(fonts.regular(size), item, Slip.MARGIN + box + 18, top,
                    Slip.CONTENT - box - 18, 3, false);
            slip.y(after + 8);
        }
        return slip.space(2).finish();
    }
}
