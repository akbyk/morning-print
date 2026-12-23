package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/** Short poems for /poem, from PoetryDB (free, no key). */
@Component
public class PoemClient {

    /** @param lines blank ones separate the stanzas */
    public record Poem(String title, String author, List<String> lines) {}

    /** A random poem of 14 lines or fewer. */
    public Poem random() {
        return parse(Web.json("https://poetrydb.org/linecount,random/-14;1"));
    }

    static Poem parse(Json.Node root) {
        Json.Node p = root.at(0);
        List<String> lines = new ArrayList<>();
        for (Json.Node l : p.get("lines").list()) {
            String line = tidy(l.text(""));
            if (!line.isEmpty() || (!lines.isEmpty() && !lines.getLast().isEmpty())) lines.add(line);
        }
        if (!lines.isEmpty() && lines.getLast().isEmpty()) lines.removeLast();
        // Errors come as {"status":404,...} with a 200, so they end up here too.
        if (lines.isEmpty()) throw new IllegalStateException("PoetryDB sent no poem");
        return new Poem(tidy(p.get("title").text("Untitled")), tidy(p.get("author").text("Anonymous")), lines);
    }

    /** The poems come from plain-text books: "--" is a dash and _word_ is italics. */
    private static String tidy(String s) {
        return s.replaceAll("-{2,}", "—").replace("_", "").strip();
    }
}
