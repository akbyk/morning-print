package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Recipes for /recipe. Nearly every recipe site publishes its recipe as schema.org "Recipe"
 * JSON-LD (Google requires it for recipe search results), so one reader works for most of them.
 */
@Component
public class RecipeClient {

    /** @param name null for the unnamed main part */
    public record Section(String name, List<String> steps) {}

    public record Recipe(String title, String author, String yield, Integer prepMinutes, Integer cookMinutes,
                         Integer totalMinutes, List<String> ingredients, List<Section> method,
                         BufferedImage photo, String url, String site) {}

    public Recipe find(String input) {
        String link = Web.firstLink(input);
        if (link == null) {
            throw new IllegalArgumentException("Send a link to a recipe page, like /recipe https://www.bbcgoodfood.com/recipes/...");
        }
        Web.Page page = Web.get(link, Web.BROWSER_UA);
        if (page.status() != 200) {
            throw new IllegalArgumentException(Web.host(link) + " didn't let me read the page (it answered "
                    + page.status() + "). Try the same recipe on another site.");
        }
        Recipe r = parse(page.body(), page.url(), Web::image);
        if (r == null) {
            throw new IllegalArgumentException("I couldn't find a recipe on that page. Recipe sites usually work; "
                    + "a blog post without a recipe card doesn't.");
        }
        return r;
    }

    static Recipe parse(String html, String url, Function<String, BufferedImage> images) {
        Json.Node r = Web.jsonLd(html).stream().filter(n -> Web.isType(n, "Recipe")).findFirst().orElse(null);
        if (r == null) return null;
        String title = BookClient.clean(r.get("name").text());
        if (title == null) return null;

        List<String> ingredients = new ArrayList<>();
        for (Json.Node i : r.any("recipeIngredient", "ingredients").list()) {
            String t = BookClient.clean(i.text());
            if (t != null) ingredients.add(t);
        }
        return new Recipe(title, author(r.get("author")), servings(r.get("recipeYield")),
                Web.isoMinutes(r.get("prepTime").text()), Web.isoMinutes(r.get("cookTime").text()),
                Web.isoMinutes(r.get("totalTime").text()), ingredients, method(r.get("recipeInstructions")),
                images.apply(imageUrl(r.get("image"))), url, Web.host(url));
    }

    /** Instructions come as one string, a list of strings, HowToSteps, or HowToSections of steps. */
    static List<Section> method(Json.Node n) {
        List<Section> out = new ArrayList<>();
        List<String> main = new ArrayList<>();
        List<Json.Node> items = n.value() instanceof java.util.Map<?, ?> ? List.of(n) : n.list();  // a lone step or section
        if (items.isEmpty()) {
            String text = n.value() instanceof String s ? BookClient.clean(s.replaceAll("(?i)</?(p|li)[^>]*>", "\n")) : null;
            if (text != null) {
                for (String line : text.split("\\n+")) {
                    if (!line.isBlank()) main.add(line.strip());
                }
            }
        } else {
            for (Json.Node item : items) {
                if (Web.isType(item, "HowToSection")) {
                    List<String> steps = new ArrayList<>();
                    for (Json.Node s : item.get("itemListElement").list()) addStep(steps, s);
                    if (!steps.isEmpty()) out.add(new Section(BookClient.clean(item.get("name").text()), steps));
                } else {
                    addStep(main, item);
                }
            }
        }
        if (!main.isEmpty()) out.addFirst(new Section(null, main));
        return out;
    }

    private static void addStep(List<String> steps, Json.Node s) {
        String text = s.get("text").text();
        if (text == null) text = s.get("name").text();
        if (text == null) text = s.text();  // a plain string
        if (text != null && s.value() instanceof java.util.Map<?, ?> && text.equals(String.valueOf(s.value()))) return;
        text = BookClient.clean(text);
        if (text != null) steps.add(text);
    }

    private static String author(Json.Node n) {
        Json.Node a = n.list().isEmpty() ? n : n.at(0);
        String name = a.get("name").text();
        if (name == null && !(a.value() instanceof java.util.Map<?, ?>)) name = a.text();
        return BookClient.clean(name);
    }

    /** "4", ["4", "4 servings"] or "Serves 4-6" → something readable. */
    private static String servings(Json.Node n) {
        String y = n.list().isEmpty() ? n.text() : n.list().getLast().text();
        y = BookClient.clean(y);
        if (y == null) return null;
        return y.matches("\\d+(?:\\s*-\\s*\\d+)?") ? "serves " + y : y;
    }

    private static String imageUrl(Json.Node n) {
        Json.Node i = n.list().isEmpty() ? n : n.at(0);
        String url = i.get("url").text();
        if (url == null && !(i.value() instanceof java.util.Map<?, ?>)) url = i.text();
        return url;
    }
}
