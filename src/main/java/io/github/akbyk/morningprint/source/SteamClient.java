package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Games for /game, from Steam's public store API (free, no key). Takes a store link or a name. */
@Component
public class SteamClient {

    public record SteamGame(String name, String developer, String released, List<String> genres, Long metacritic,
                            String price, String description, BufferedImage header, String url) {}

    public SteamGame find(String input) {
        String in = input.strip();
        String link = Web.firstLink(in);
        String appId;
        if (link != null) {
            appId = Web.first(link, "/app/(\\d+)");
            if (appId == null) throw new IllegalArgumentException("Send a Steam store link, like store.steampowered.com/app/1145360/Hades/, or the game's name.");
        } else {
            Json.Node search = Web.json("https://store.steampowered.com/api/storesearch/?l=english&cc=TR&term=" + Web.enc(in));
            Long id = search.get("items").at(0).get("id").asLong();
            if (id == null) throw new IllegalArgumentException("Steam doesn't have a game called \"" + in + "\".");
            appId = id.toString();
        }
        Json.Node root = Web.json("https://store.steampowered.com/api/appdetails?l=english&cc=TR&appids=" + appId);
        return parse(root, appId, Web::image);
    }

    static SteamGame parse(Json.Node root, String appId, Function<String, BufferedImage> images) {
        Json.Node app = root.get(appId);
        if (!app.get("success").bool()) throw new IllegalArgumentException("Steam has no store page for that game.");
        Json.Node d = app.get("data");

        List<String> devs = new ArrayList<>();
        for (Json.Node x : d.get("developers").list()) if (devs.size() < 2 && x.text() != null) devs.add(x.text());
        List<String> genres = new ArrayList<>();
        for (Json.Node g : d.get("genres").list()) {
            String name = g.get("description").text();
            if (name != null && genres.size() < 3) genres.add(name);
        }
        String released = d.get("release_date").get("coming_soon").bool() ? "coming soon"
                : Web.first(d.get("release_date").get("date").text(), "((?:19|20)\\d{2})");
        String price = d.get("is_free").bool() ? "Free to play" : d.get("price_overview").get("final_formatted").text();

        return new SteamGame(BookClient.clean(d.get("name").text()), devs.isEmpty() ? null : String.join(", ", devs),
                released, genres, d.get("metacritic").get("score").asLong(), price,
                BookClient.clean(d.get("short_description").text()), images.apply(d.get("header_image").text()),
                "https://store.steampowered.com/app/" + appId + "/");
    }
}
