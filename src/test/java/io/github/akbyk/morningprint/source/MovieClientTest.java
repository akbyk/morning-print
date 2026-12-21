package io.github.akbyk.morningprint.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MovieClientTest {

    @Test
    void readsLetterboxdJsonLd() {
        String html = """
                <html><head><meta property="og:description" content="Nora and Hae Sung, two deeply connected childhood friends&#8230;" />
                <script type="application/ld+json">
                /* <![CDATA[ */
                {"image":"https://a.ltrbxd.com/poster.jpg","director":[{"@type":"Person","name":"Celine Song"}],
                 "releasedEvent":[{"@type":"PublicationEvent","startDate":"2023"}],"name":"Past Lives",
                 "genre":["Drama","Romance"],"@type":"Movie",
                 "aggregateRating":{"@type":"AggregateRating","ratingValue":4.18,"bestRating":5}}
                /* ]]> */
                </script></head><body><p class="text-link text-footer">106&nbsp;mins</p></body></html>
                """;
        MovieClient.Movie m = MovieClient.parsePage(html, "https://letterboxd.com/film/past-lives/", "Letterboxd", 5, url -> null);
        assertThat(m).isNotNull();
        assertThat(m.title()).isEqualTo("Past Lives");
        assertThat(m.year()).isEqualTo("2023");
        assertThat(m.director()).isEqualTo("Celine Song");
        assertThat(m.minutes()).isEqualTo(106);
        assertThat(m.genres()).containsExactly("Drama", "Romance");
        assertThat(m.rating()).isEqualTo(4.18);
        assertThat(m.description()).startsWith("Nora and Hae Sung");
    }

    @Test
    void readsImdbJsonLd() {
        String html = """
                <script type="application/ld+json">{"@context":"https://schema.org","@type":"Movie",
                "name":"The Shawshank Redemption","image":"https://m.media-amazon.com/images/M/abc@._V1_.jpg",
                "description":"A banker convicted of uxoricide forms a friendship over a quarter century&apos;s time.",
                "aggregateRating":{"@type":"AggregateRating","ratingValue":9.3},"genre":"Drama",
                "datePublished":"1994-10-14","duration":"PT2H22M",
                "director":[{"@type":"Person","name":"Frank Darabont"}]}</script>
                """;
        String[] poster = new String[1];
        MovieClient.Movie m = MovieClient.parsePage(html, "https://www.imdb.com/title/tt0111161/", "IMDb", 10,
                url -> { poster[0] = url; return null; });
        assertThat(m.title()).isEqualTo("The Shawshank Redemption");
        assertThat(m.year()).isEqualTo("1994");
        assertThat(m.minutes()).isEqualTo(142);
        assertThat(m.genres()).containsExactly("Drama");
        assertThat(m.rating()).isEqualTo(9.3);
        assertThat(m.outOf()).isEqualTo(10);
        assertThat(m.description()).contains("quarter century's time");
        assertThat(poster[0]).isEqualTo("https://m.media-amazon.com/images/M/abc@._V1_SX400.jpg");
    }

    @Test
    void blockPagesGiveNull() {
        assertThat(MovieClient.parsePage("<html>Just a moment...</html>", "u", "Letterboxd", 5, url -> null)).isNull();
    }

    @Test
    void slugsAndDurations() {
        assertThat(MovieClient.titleFromSlug("past-lives")).containsExactly("past lives", null);
        assertThat(MovieClient.titleFromSlug("dune-2021")).containsExactly("dune", "2021");
        assertThat(MovieClient.minutes("PT2H22M")).isEqualTo(142);
        assertThat(MovieClient.minutes("PT45M")).isEqualTo(45);
        assertThat(MovieClient.minutes("PT2H")).isEqualTo(120);
        assertThat(MovieClient.minutes("nonsense")).isNull();
    }
}
