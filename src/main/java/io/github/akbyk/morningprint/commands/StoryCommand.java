package io.github.akbyk.morningprint.commands;

import io.github.akbyk.morningprint.render.Fonts;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.List;
import java.util.Random;

/** /story: a short story and its moral, saved from shortstories-api. Works offline. */
@Component
public class StoryCommand implements PrintCommand {

    private final List<Tale> tales = Tale.load("/text/stories.json");
    private final Random random = new SecureRandom();

    @Override public String name() { return "story"; }
    @Override public String description() { return "a short story with a moral"; }
    @Override public int order() { return 37; }

    @Override
    public BufferedImage render(CommandRequest request) {
        return tales.get(random.nextInt(tales.size())).draw("A SHORT STORY", "The Aesop for Children (1919), via shortstories-api",
                request, Fonts.shared());
    }
}
