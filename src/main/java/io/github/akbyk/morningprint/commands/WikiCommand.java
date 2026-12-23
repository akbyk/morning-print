package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.WikiClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;

/** /wiki <topic, link or "random">: an encyclopedia card. "tr" first for Turkish Wikipedia. */
@Component
public class WikiCommand implements PrintCommand {

    private final WikiClient wiki;

    public WikiCommand(WikiClient wiki) {
        this.wiki = wiki;
    }

    @Override public String name() { return "wiki"; }
    @Override public String usage() { return "<topic, Wikipedia link or random> (add tr for Turkish)"; }
    @Override public String description() { return "an encyclopedia card about anything"; }
    @Override public int order() { return 55; }

    @Override
    public BufferedImage render(CommandRequest request) {
        String args = request.args().isBlank() ? "random" : request.args();
        WikiClient.Article a;
        try {
            a = wiki.find(args);
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach Wikipedia just now. Try again in a minute.");
        }
        return draw(a, request, Fonts.shared());
    }

    static BufferedImage draw(WikiClient.Article a, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3600);
        slip.header(a.random() ? "RANDOM ARTICLE" : "ENCYCLOPEDIA", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "sent by " + request.from()).space(6);

        if (a.image() != null) {
            int h = slip.photo(a.image(), Slip.MARGIN, slip.y(), Slip.CONTENT, 320);
            slip.space(h + 12);
        }
        slip.text(fonts.bold(34f), a.title(), 3).space(2);
        if (a.description() != null) slip.text(fonts.italic(19f), a.description(), 2).space(4);
        if (a.extract() != null) {
            slip.space(4).dotted();
            slip.text(fonts.regular(19f), a.extract(), 30).space(6);
        }
        slip.dotted().space(4);
        SlipBits.qr(slip, fonts, a.url(), "Read the whole article");
        return slip.finish();
    }
}
