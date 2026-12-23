package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.SteamClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * /game <Steam link or name>: header art, facts, and a "started / finished / verdict" block.
 * (Named GameCardCommand so it doesn't get mixed up with the Proving Grounds game.)
 */
@Component
public class GameCardCommand implements PrintCommand {

    private final SteamClient steam;

    public GameCardCommand(SteamClient steam) {
        this.steam = steam;
    }

    @Override public String name() { return "game"; }
    @Override public String usage() { return "<Steam link or game name>"; }
    @Override public String description() { return "a game card with a spot for your verdict"; }
    @Override public int order() { return 53; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /game https://store.steampowered.com/app/1145360/Hades/ or /game hades");
        }
        SteamClient.SteamGame game;
        try {
            game = steam.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach Steam just now. Try again in a minute.");
        }
        return draw(game, request, Fonts.shared());
    }

    static BufferedImage draw(SteamClient.SteamGame g, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 3200);
        slip.header("NEW QUEST", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "recommended by " + request.from()).space(6);

        if (g.header() != null) {
            int h = slip.photo(g.header(), Slip.MARGIN, slip.y(), Slip.CONTENT, 280);
            slip.space(h + 12);
        }
        slip.text(fonts.bold(32f), g.name(), 3).space(2);
        if (g.developer() != null) slip.text(fonts.italic(19f), "by " + g.developer(), 2).space(4);

        List<String> facts = new ArrayList<>();
        if (g.released() != null) facts.add(g.released());
        if (!g.genres().isEmpty()) facts.add(String.join(", ", g.genres()));
        if (!facts.isEmpty()) slip.text(fonts.regular(18f), String.join("  ·  ", facts), 2).space(2);
        List<String> more = new ArrayList<>();
        if (g.metacritic() != null) more.add("Metacritic " + g.metacritic());
        if (g.price() != null) more.add(g.price());
        if (!more.isEmpty()) slip.text(fonts.bold(18f), String.join("  ·  ", more), 1).space(4);

        if (g.description() != null) {
            slip.space(4).dotted();
            slip.text(fonts.regular(19f), g.description(), 10).space(6);
        }

        slip.dotted().space(4);
        SlipBits.writeLine(slip, fonts, "Started");
        SlipBits.writeLine(slip, fonts, "Finished");
        SlipBits.writeLine(slip, fonts, "Hours");
        SlipBits.ratingRow(slip, fonts, "Verdict");
        SlipBits.qr(slip, fonts, g.url(), "Scan for the Steam page");
        return slip.finish();
    }
}
