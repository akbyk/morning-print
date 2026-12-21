package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.QrImages;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.MovieClient;
import org.springframework.stereotype.Component;

import java.awt.BasicStroke;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * /movie <Letterboxd or IMDb link, or title>: poster, title, director, year, runtime, rating and
 * plot, plus empty "watched / my rating" lines to fill in by hand and a QR code to the film.
 */
@Component
public class MovieCommand implements PrintCommand {

    private final MovieClient movies;

    public MovieCommand(MovieClient movies) {
        this.movies = movies;
    }

    @Override public String name() { return "movie"; }
    @Override public String usage() { return "<Letterboxd or IMDb link, or title>"; }
    @Override public String description() { return "a film card with poster, plot and a spot for your rating"; }
    @Override public int order() { return 51; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /movie https://letterboxd.com/film/past-lives/ or /movie past lives");
        }
        MovieClient.Movie movie;
        try {
            movie = movies.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach the film sites just now. Try again in a minute.");
        }
        return draw(movie, request, Fonts.shared());
    }

    static BufferedImage draw(MovieClient.Movie m, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3200);
        slip.header("NOW SHOWING", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "recommended by " + request.from()).space(6);

        int top = slip.y();
        int posterW = 200;
        int posterH = 0;
        if (m.poster() != null) posterH = slip.photo(m.poster(), Slip.MARGIN, top, posterW, 320);
        int textX = m.poster() != null ? Slip.MARGIN + posterW + 16 : Slip.MARGIN;
        int textW = Slip.MARGIN + Slip.CONTENT - textX;

        int y = slip.drawText(fonts.bold(30f), m.title(), textX, top - 4, textW, 4, false);
        if (m.director() != null) y = slip.drawText(fonts.italic(22f), "dir. " + m.director(), textX, y + 4, textW, 2, false);
        List<String> facts = new ArrayList<>();
        if (m.year() != null) facts.add(m.year());
        if (m.minutes() != null && m.minutes() > 0) facts.add(runtime(m.minutes()));
        if (!facts.isEmpty()) y = slip.drawText(fonts.regular(18f), String.join("  ·  ", facts), textX, y + 8, textW, 1, false);
        if (!m.genres().isEmpty()) y = slip.drawText(fonts.regular(16f), String.join(", ", m.genres()), textX, y + 4, textW, 2, false);
        if (m.rating() != null) {
            String r = m.outOf() == 10 ? String.format(Locale.ROOT, "IMDb %.1f / 10", m.rating())
                                       : String.format(Locale.ROOT, "Rated %.1f / 5", m.rating());
            y = slip.drawText(fonts.bold(20f), r, textX, y + 6, textW, 1, false);
            y = BookCommand.stars(slip, m.outOf() == 10 ? m.rating() / 2 : m.rating(), textX, y + 6);
        }
        slip.y(Math.max(top + posterH, y) + 16);

        if (m.description() != null) {
            slip.dotted();
            slip.text(fonts.regular(19f), m.description(), 12).space(6);
        }

        // To fill in with a pen after watching.
        slip.dotted().space(4);
        writeLine(slip, fonts, "Watched");
        writeLine(slip, fonts, "With");
        int rowTop = slip.y();
        int labelEnd = slip.drawText(fonts.bold(18f), "My rating", Slip.MARGIN, rowTop, 140, 1, false);
        BookCommand.stars(slip, 0, Slip.MARGIN + 150, rowTop - 2);
        slip.y(Math.max(labelEnd, rowTop + 22) + 12);

        BufferedImage qr = QrImages.qr(m.url(), 4, 200);
        slip.stamp(qr, (Slip.WIDTH - qr.getWidth()) / 2, slip.y());
        String scan = m.url().contains("imdb.com") ? "Scan to open on IMDb" : "Scan to log it on Letterboxd";
        slip.space(qr.getHeight() + 6).centered(fonts.italic(15f), scan).space(4);
        slip.text(fonts.italic(14f), "via " + m.source()).space(4);
        return slip.finish();
    }

    /** "Label ______________" across the slip. */
    private static void writeLine(Slip slip, Fonts fonts, String label) {
        int rowTop = slip.y();
        int after = slip.drawText(fonts.bold(18f), label, Slip.MARGIN, rowTop, 140, 1, false);
        var g = slip.g();
        g.setStroke(new BasicStroke(1.5f));
        int lineY = after - 4;
        g.drawLine(Slip.MARGIN + 150, lineY, Slip.MARGIN + Slip.CONTENT, lineY);
        slip.y(after + 14);
    }

    static String runtime(int minutes) {
        return minutes >= 60 ? (minutes / 60) + " h " + (minutes % 60) + " min" : minutes + " min";
    }
}
