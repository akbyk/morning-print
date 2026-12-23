package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.List;
import java.util.Random;

/** /fable: one of Aesop's fables, from the 1912 translation on Project Gutenberg (book 11339). Works offline. */
@Component
public class FableCommand implements PrintCommand {

    private final List<Tale> tales = Tale.load("/text/fables.json");
    private final Random random = new SecureRandom();

    @Override public String name() { return "fable"; }
    @Override public String description() { return "one of Aesop's fables, with its moral"; }
    @Override public int order() { return 37; }

    @Override
    public BufferedImage render(CommandRequest request) {
        return tales.get(random.nextInt(tales.size())).draw("A FABLE", "Aesop's Fables, translated by V. S. Vernon Jones (1912), Project Gutenberg",
                request, Fonts.shared());
    }
}
