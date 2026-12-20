package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.BookClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /book <goodreads link or title>: cover, title, author and description. */
@Component
public class BookCommand implements PrintCommand {

    private final BookClient books;

    public BookCommand(BookClient books) {
        this.books = books;
    }

    @Override public String name() { return "book"; }
    @Override public String usage() { return "<Goodreads link or title>"; }
    @Override public String description() { return "a book card with cover and description"; }
    @Override public int order() { return 50; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /book https://www.goodreads.com/book/show/... or /book the hobbit");
        }
        BookClient.Book book;
        try {
            book = books.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach the book sites just now. Try again in a minute.");
        }
        return draw(book, request, Fonts.shared());
    }

    static BufferedImage draw(BookClient.Book book, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3000);
        slip.header("BOOK", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "recommended by " + request.from()).space(6);

        int top = slip.y();
        int coverW = 200;
        int coverH = 0;
        if (book.cover() != null) coverH = slip.photo(book.cover(), Slip.MARGIN, top, coverW, 320);
        int textX = book.cover() != null ? Slip.MARGIN + coverW + 16 : Slip.MARGIN;
        int textW = Slip.MARGIN + Slip.CONTENT - textX;

        int y = slip.drawText(fonts.bold(30f), book.title(), textX, top - 4, textW, 5, false);
        if (book.author() != null) y = slip.drawText(fonts.italic(22f), "by " + book.author(), textX, y + 4, textW, 2, false);
        List<String> facts = new ArrayList<>();
        if (book.year() != null) facts.add(book.year());
        if (book.pages() != null) facts.add(book.pages() + " pages");
        if (!facts.isEmpty()) y = slip.drawText(fonts.regular(18f), String.join("  ·  ", facts), textX, y + 8, textW, 1, false);
        if (book.rating() != null) {
            y = slip.drawText(fonts.bold(20f), String.format(Locale.ROOT, "Rated %.2f / 5", book.rating()), textX, y + 6, textW, 1, false);
            y = stars(slip, book.rating(), textX, y + 6);
        }
        slip.y(Math.max(top + coverH, y) + 16);

        if (book.description() != null) {
            slip.dotted();
            slip.text(fonts.regular(19f), book.description(), 24).space(6);
        }
        slip.text(fonts.italic(14f), "via " + book.source()).space(4);
        return slip.finish();
    }

    /** Five little stars drawn as shapes (the font has no star glyph), filled to the nearest half. */
    private static int stars(Slip slip, double rating, int x, int y) {
        var g = slip.g();
        int size = 22, gap = 4;
        double rounded = Math.round(rating * 2) / 2.0;
        for (int i = 0; i < 5; i++) {
            java.awt.Polygon p = star(x + i * (size + gap) + size / 2, y + size / 2, size / 2, size / 4.6);
            double fill = Math.max(0, Math.min(1, rounded - i));
            if (fill >= 1) {
                g.fill(p);
            } else if (fill > 0) {
                var clip = g.getClip();
                g.clipRect(x + i * (size + gap), y, size / 2, size);
                g.fill(p);
                g.setClip(clip);
            }
            g.setStroke(new java.awt.BasicStroke(1.5f));
            g.draw(p);
        }
        return y + size;
    }

    private static java.awt.Polygon star(int cx, int cy, double outer, double inner) {
        java.awt.Polygon p = new java.awt.Polygon();
        for (int k = 0; k < 10; k++) {
            double r = k % 2 == 0 ? outer : inner;
            double a = -Math.PI / 2 + k * Math.PI / 5;
            p.addPoint((int) Math.round(cx + Math.cos(a) * r), (int) Math.round(cy + Math.sin(a) * r));
        }
        return p;
    }
}
