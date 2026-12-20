package io.github.akbyk.morningprint.source;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MetNorwayClientTest {

    @Test
    void mapsMetSymbolsToWmoCodes() {
        assertThat(MetNorwayClient.wmoCode("clearsky_day")).isEqualTo(0);
        assertThat(MetNorwayClient.wmoCode("fair_night")).isEqualTo(1);
        assertThat(MetNorwayClient.wmoCode("partlycloudy_day")).isEqualTo(2);
        assertThat(MetNorwayClient.wmoCode("cloudy")).isEqualTo(3);
        assertThat(MetNorwayClient.wmoCode("fog")).isEqualTo(45);
        assertThat(MetNorwayClient.wmoCode("lightrain")).isEqualTo(61);
        assertThat(MetNorwayClient.wmoCode("heavyrainshowers_day")).isEqualTo(82);
        assertThat(MetNorwayClient.wmoCode("snow")).isEqualTo(73);
        assertThat(MetNorwayClient.wmoCode("lightsleet")).isEqualTo(66);
        assertThat(MetNorwayClient.wmoCode("rainandthunder")).isEqualTo(95);
        assertThat(MetNorwayClient.wmoCode(null)).isEqualTo(3);
    }

    @Test
    void windChillOnlyWhenColdAndWindy() {
        assertThat(MetNorwayClient.windChill(15, 30)).isEqualTo(15);
        assertThat(MetNorwayClient.windChill(0, 2)).isEqualTo(0);
        assertThat(MetNorwayClient.windChill(0, 20)).isCloseTo(-5.2, within(0.2));
    }

    @Test
    void nightSymbolsAreNight() {
        assertThat(MetNorwayClient.isDay("clearsky_night", 12)).isFalse();
        assertThat(MetNorwayClient.isDay("clearsky_day", 3)).isTrue();
        assertThat(MetNorwayClient.isDay("rain", 22)).isFalse();
    }
}
