package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;
import io.github.akbyk.morningprint.source.RecipeClient;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/** /recipe <link>: photo, ingredients as a checklist, numbered steps. For the kitchen wall. */
@Component
public class RecipeCommand implements PrintCommand {

    private static final int MAX_INGREDIENTS = 40;
    private static final int MAX_STEPS = 30;
    private final RecipeClient recipes;

    public RecipeCommand(RecipeClient recipes) {
        this.recipes = recipes;
    }

    @Override public String name() { return "recipe"; }
    @Override public String usage() { return "<recipe link>"; }
    @Override public String description() { return "a recipe card: ingredient checklist and steps"; }
    @Override public int order() { return 54; }

    @Override
    public BufferedImage render(CommandRequest request) {
        if (request.args().isBlank()) {
            throw new CommandException("Send it like this: /recipe https://www.bbcgoodfood.com/recipes/...");
        }
        RecipeClient.Recipe r;
        try {
            r = recipes.find(request.args());
        } catch (IllegalArgumentException e) {
            throw new CommandException(e.getMessage());
        } catch (RuntimeException e) {
            throw new CommandException("I couldn't reach that recipe site just now. Try again in a minute.");
        }
        return draw(r, request, Fonts.shared());
    }

    static BufferedImage draw(RecipeClient.Recipe r, CommandRequest request, Fonts fonts) {
        Slip slip = new Slip(fonts, 9000);
        slip.header("RECIPE", request.now());
        if (request.from() != null) slip.text(fonts.italic(18f), "shared by " + request.from()).space(6);

        if (r.photo() != null) {
            int h = slip.photo(r.photo(), Slip.MARGIN, slip.y(), Slip.CONTENT, 280);
            slip.space(h + 12);
        }
        slip.text(fonts.bold(32f), r.title(), 4).space(2);
        slip.text(fonts.italic(17f), (r.author() != null ? "by " + r.author() + "  ·  " : "") + r.site(), 2).space(4);

        List<String> facts = new ArrayList<>();
        if (r.yield() != null) facts.add(r.yield());
        if (r.prepMinutes() != null) facts.add("prep " + SlipBits.runtime(r.prepMinutes()));
        if (r.cookMinutes() != null) facts.add("cook " + SlipBits.runtime(r.cookMinutes()));
        if (r.prepMinutes() == null && r.cookMinutes() == null && r.totalMinutes() != null) {
            facts.add("ready in " + SlipBits.runtime(r.totalMinutes()));
        }
        if (!facts.isEmpty()) slip.text(fonts.regular(18f), String.join("  ·  ", facts), 2).space(4);
        slip.space(6);

        if (!r.ingredients().isEmpty()) {
            slip.dotted();
            SlipBits.label(slip, fonts, "INGREDIENTS");
            List<String> shown = r.ingredients().subList(0, Math.min(MAX_INGREDIENTS, r.ingredients().size()));
            for (String i : shown) SlipBits.checkItem(slip, fonts.regular(19f), i, null);
            if (r.ingredients().size() > shown.size()) {
                slip.text(fonts.italic(16f), "+ " + (r.ingredients().size() - shown.size()) + " more on the site").space(4);
            }
            slip.space(6);
        }

        if (!r.method().isEmpty()) {
            slip.dotted();
            SlipBits.label(slip, fonts, "METHOD");
            int n = 0;
            outer:
            for (RecipeClient.Section section : r.method()) {
                if (section.name() != null) slip.text(fonts.bold(19f), section.name(), 2).space(4);
                for (String step : section.steps()) {
                    if (++n > MAX_STEPS) {
                        slip.text(fonts.italic(16f), "The rest is on the site.").space(4);
                        break outer;
                    }
                    int top = slip.y();
                    slip.drawText(fonts.bold(19f), n + ".", Slip.MARGIN, top, 34, 1, false);
                    int after = slip.drawText(fonts.regular(19f), step, Slip.MARGIN + 34, top, Slip.CONTENT - 34, 12, false);
                    slip.y(after + 8);
                }
            }
            slip.space(4);
        }

        slip.dotted().space(4);
        SlipBits.qr(slip, fonts, r.url(), "Scan for the full recipe");
        return slip.finish();
    }
}
