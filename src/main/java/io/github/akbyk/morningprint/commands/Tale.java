package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.render.Fonts;
import io.github.akbyk.morningprint.render.Slip;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** A short text with a moral, from a bundled JSON file: what /fable and /story print. */
record Tale(String title, String text, String moral) {

    static List<Tale> load(String resource) {
        try (InputStream in = Tale.class.getResourceAsStream(resource)) {
            if (in == null) throw new IllegalStateException(resource + " is missing");
            List<Tale> out = new ArrayList<>();
            for (Json.Node n : Json.parse(new String(in.readAllBytes(), StandardCharsets.UTF_8)).list()) {
                out.add(new Tale(n.get("title").text(), n.get("text").text(), n.get("moral").text()));
            }
            if (out.isEmpty()) throw new IllegalStateException(resource + " is empty");
            return List.copyOf(out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    BufferedImage draw(String label, String credit, CommandRequest request, Fonts fonts) {
        Slip slip = SiteCommand.slip(label, 5000, request, fonts);
        slip.space(6).centered(fonts.masthead(38f), title).space(12);
        SlipBits.paragraphs(slip, fonts.regular(21f), List.of(text.split("\n")));

        // The moral, set apart between two rules.
        slip.space(10).rule(3).space(4);
        slip.centered(Slip.tracked(fonts.black(15f), 0.2f), "THE MORAL").space(4);
        slip.centered(fonts.italic(24f), moral).space(8);
        slip.rule(3).space(2);
        SlipBits.credit(slip, fonts, credit);
        return slip.finish();
    }
}
