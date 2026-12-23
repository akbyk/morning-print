package io.github.akbyk.morningprint.source;

import io.github.akbyk.morningprint.game.Json;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The parsing behind /recipe, /album, /game and /wiki, on trimmed-down real responses. */
class CardClientsTest {

    @Test
    void recipeFromGraphWithSections() {
        String html = """
                <script type="application/ld+json">{"@context":"https://schema.org","@graph":[
                  {"@type":"WebPage","name":"Page"},
                  {"@type":["Recipe"],"name":"Mercimek &amp; Soup","author":{"@type":"Person","name":"Ayşe"},
                   "recipeYield":["4","4 servings"],"prepTime":"PT10M","cookTime":"PT1H5M",
                   "image":[{"@type":"ImageObject","url":"https://x/soup.jpg"}],
                   "recipeIngredient":["1 cup red lentils","1 onion"],
                   "recipeInstructions":[{"@type":"HowToSection","name":"Soup","itemListElement":[
                       {"@type":"HowToStep","text":"Fry the onion."},{"@type":"HowToStep","text":"Add lentils
                        and water."}]},
                     {"@type":"HowToSection","name":"To serve","itemListElement":[{"@type":"HowToStep","text":"Squeeze lemon."}]}]}
                ]}</script>""";
        String[] image = new String[1];
        RecipeClient.Recipe r = RecipeClient.parse(html, "https://www.example.com/soup", u -> { image[0] = u; return null; });
        assertThat(r.title()).isEqualTo("Mercimek & Soup");
        assertThat(r.author()).isEqualTo("Ayşe");
        assertThat(r.yield()).isEqualTo("4 servings");
        assertThat(r.prepMinutes()).isEqualTo(10);
        assertThat(r.cookMinutes()).isEqualTo(65);
        assertThat(r.ingredients()).containsExactly("1 cup red lentils", "1 onion");
        assertThat(r.method()).hasSize(2);
        assertThat(r.method().getFirst().name()).isEqualTo("Soup");
        assertThat(r.method().getFirst().steps()).containsExactly("Fry the onion.", "Add lentils and water.");
        assertThat(r.site()).isEqualTo("example.com");
        assertThat(image[0]).isEqualTo("https://x/soup.jpg");
    }

    @Test
    void recipeWithPlainSteps() {
        String html = """
                <script type="application/ld+json">{"@type":"Recipe","name":"Toast","recipeYield":"2",
                "recipeIngredient":["bread"],"recipeInstructions":["Toast it.","Butter it."],"totalTime":"PT5M"}</script>""";
        RecipeClient.Recipe r = RecipeClient.parse(html, "https://toast.example/", u -> null);
        assertThat(r.yield()).isEqualTo("serves 2");
        assertThat(r.totalMinutes()).isEqualTo(5);
        assertThat(r.method().getFirst().name()).isNull();
        assertThat(r.method().getFirst().steps()).containsExactly("Toast it.", "Butter it.");
        assertThat(RecipeClient.parse("<html>no recipe</html>", "u", u -> null)).isNull();
        assertThat(RecipeClient.method(Json.parse("\"\""))).isEmpty();
        assertThat(RecipeClient.method(Json.parse("{\"@type\":\"HowToStep\",\"text\":\"Toast it.\"}")).getFirst().steps())
                .containsExactly("Toast it.");
    }

    @Test
    void steamAppDetails() {
        Json.Node root = Json.parse("""
                {"1145360":{"success":true,"data":{"name":"Hades","is_free":false,
                 "short_description":"Defy the god of the dead &amp; hack and slash out of the Underworld.",
                 "header_image":"https://cdn/header.jpg","developers":["Supergiant Games"],
                 "price_overview":{"final_formatted":"$24.99 USD"},"metacritic":{"score":93},
                 "genres":[{"description":"Action"},{"description":"Indie"},{"description":"RPG"},{"description":"Extra"}],
                 "release_date":{"coming_soon":false,"date":"17 Sep, 2020"}}}}""");
        SteamClient.SteamGame g = SteamClient.parse(root, "1145360", u -> null);
        assertThat(g.name()).isEqualTo("Hades");
        assertThat(g.developer()).isEqualTo("Supergiant Games");
        assertThat(g.released()).isEqualTo("2020");
        assertThat(g.genres()).containsExactly("Action", "Indie", "RPG");
        assertThat(g.metacritic()).isEqualTo(93L);
        assertThat(g.price()).isEqualTo("$24.99 USD");
        assertThat(g.description()).contains("dead & hack");
        assertThat(g.url()).isEqualTo("https://store.steampowered.com/app/1145360/");

        assertThatThrownBy(() -> SteamClient.parse(Json.parse("{\"1\":{\"success\":false}}"), "1", u -> null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void wikiSummary() {
        Json.Node s = Json.parse("""
                {"type":"standard","title":"Cappadocia","titles":{"normalized":"Cappadocia"},
                 "description":"Historical region in Central Anatolia, Turkey",
                 "extract":"Cappadocia is a historical region in Central Anatolia.",
                 "thumbnail":{"source":"https://upload.wikimedia.org/x/thumb/a/ab/C.jpg/320px-C.jpg"},
                 "originalimage":{"width":2000},
                 "content_urls":{"desktop":{"page":"https://en.wikipedia.org/wiki/Cappadocia"}}}""");
        String[] asked = new String[1];
        WikiClient.Article a = WikiClient.parse(s, false, u -> { asked[0] = u; return null; });
        assertThat(a.title()).isEqualTo("Cappadocia");
        assertThat(a.url()).isEqualTo("https://en.wikipedia.org/wiki/Cappadocia");
        assertThat(asked[0]).endsWith("/320px-C.jpg");  // the 960px one "failed", so it fell back
        WikiClient.parse(s, false, u -> { asked[0] = u; return new java.awt.image.BufferedImage(1, 1, 1); });
        assertThat(asked[0]).endsWith("/960px-C.jpg");

        assertThatThrownBy(() -> WikiClient.parse(Json.parse("{\"type\":\"disambiguation\",\"title\":\"Mercury\"}"), false, u -> null))
                .hasMessageContaining("could mean several things");
    }

    @Test
    void albumFromItunesInTrackOrder() {
        Json.Node r = Json.parse("""
                {"results":[{"wrapperType":"collection","collectionName":"Blonde","artistName":"Frank Ocean",
                  "releaseDate":"2016-08-20T07:00:00Z","artworkUrl100":"https://a/100x100bb.jpg","collectionViewUrl":"https://music.apple.com/x"},
                 {"wrapperType":"track","trackName":"Ivy","trackNumber":2,"discNumber":1,"trackTimeMillis":249000},
                 {"wrapperType":"track","trackName":"Nikes","trackNumber":1,"discNumber":1,"trackTimeMillis":314000}]}""");
        String[] art = new String[1];
        AlbumClient.Album a = AlbumClient.parseItunes(r, null, u -> { art[0] = u; return null; });
        assertThat(a.name()).isEqualTo("Blonde");
        assertThat(a.year()).isEqualTo("2016");
        assertThat(a.tracks()).extracting(AlbumClient.Track::name).containsExactly("Nikes", "Ivy");
        assertThat(art[0]).isEqualTo("https://a/600x600bb.jpg");
        assertThat(a.url()).isEqualTo("https://music.apple.com/x");
    }

    @Test
    void albumFromSpotifyEmbedAndApi() {
        String html = """
                <script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":
                {"name":"Blonde","subtitle":"Frank Ocean","releaseDate":{"isoString":"2016-08-20T00:00:00Z"},
                 "coverArt":{"sources":[{"url":"https://i/small","width":64},{"url":"https://i/big","width":640}]},
                 "trackList":[{"title":"Nikes","subtitle":"Frank Ocean","duration":314000}]}}}}}}</script>""";
        String[] art = new String[1];
        AlbumClient.Album e = AlbumClient.parseSpotifyEmbed(html, "https://open.spotify.com/album/x", u -> { art[0] = u; return null; });
        assertThat(e.artist()).isEqualTo("Frank Ocean");
        assertThat(e.tracks()).hasSize(1);
        assertThat(art[0]).isEqualTo("https://i/big");
        assertThat(AlbumClient.parseSpotifyEmbed("<html></html>", "u", u -> null)).isNull();

        AlbumClient.Album api = AlbumClient.parseSpotifyApi(Json.parse("""
                {"name":"Blonde","label":"Boys Don't Cry","release_date":"2016-08-20","artists":[{"name":"Frank Ocean"}],
                 "images":[{"url":"https://i/640"}],"tracks":{"items":[{"name":"Nikes","duration_ms":314000}]}}"""), "u", u -> null);
        assertThat(api.label()).isEqualTo("Boys Don't Cry");
        assertThat(api.year()).isEqualTo("2016");
    }

    @Test
    void isoDurations() {
        assertThat(Web.isoMinutes("PT1H30M")).isEqualTo(90);
        assertThat(Web.isoMinutes("P0DT2H")).isEqualTo(120);
        assertThat(Web.isoMinutes("PT0M")).isNull();
        assertThat(Web.isoMinutes(null)).isNull();
    }
}
