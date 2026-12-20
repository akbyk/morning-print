package io.github.akbyk.morningprint.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class BookClientTest {

    @Test
    void titleFromGoodreadsLinks() {
        assertThat(BookClient.titleFromGoodreadsUrl("https://www.goodreads.com/book/show/5907.The_Hobbit")).isEqualTo("The Hobbit");
        assertThat(BookClient.titleFromGoodreadsUrl("https://www.goodreads.com/book/show/5907-the-hobbit?ref=x")).isEqualTo("the hobbit");
        assertThat(BookClient.titleFromGoodreadsUrl("https://www.goodreads.com/")).isEmpty();
    }

    @Test
    void cleansHtmlAndEscapes() {
        assertThat(BookClient.clean("A <i>great</i> book &amp; more<br>Line two")).isEqualTo("A great book & more\nLine two");
        assertThat(BookClient.unescapeJson("Tolkien\\u0027s \\\"Hobbit\\\"")).isEqualTo("Tolkien's \"Hobbit\"");
        assertThat(BookClient.clean("See [this](https://x.y) edition")).isEqualTo("See this edition");
    }
}
