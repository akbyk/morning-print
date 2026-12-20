package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.WeatherReport;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Weather from Open-Meteo (https://open-meteo.com): free for non-commercial use, no API key.
 * The location is resolved from {@code brief.weather.place} once and cached.
 */
@Component
public class WeatherClient {

    private final BriefProperties props;
    private final RestClient http = RestClient.create();
    private volatile double[] cachedCoordinates;

    public WeatherClient(BriefProperties props) {
        this.props = props;
    }

    public WeatherReport fetch(LocalDate date) {
        BriefProperties.Weather cfg = props.weather();
        double[] coords = coordinates(cfg);
        String daily = "weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max,"
                + "precipitation_sum,wind_speed_10m_max,sunrise,sunset";

        ForecastResponse r = http.get()
                .uri("https://api.open-meteo.com/v1/forecast", (UriBuilder b) -> b
                        .queryParam("latitude", coords[0])
                        .queryParam("longitude", coords[1])
                        .queryParam("current", "temperature_2m,apparent_temperature,weather_code,is_day")
                        .queryParam("hourly", "temperature_2m,weather_code,precipitation_probability,is_day")
                        .queryParam("daily", daily)
                        .queryParam("timezone", props.zone().getId())
                        .queryParam("start_date", date)
                        .queryParam("end_date", date)
                        .build())
                .retrieve()
                .body(ForecastResponse.class);

        if (r == null || r.daily() == null || r.daily().time() == null || r.daily().time().isEmpty()) {
            throw new IllegalStateException("Open-Meteo returned no daily data");
        }
        Daily d = r.daily();
        Current c = r.current();

        List<Integer> hours = cfg.hours() == null || cfg.hours().isEmpty() ? List.of(9, 12, 15, 18, 21) : cfg.hours();
        List<WeatherReport.HourlyPoint> hourly = new ArrayList<>();
        Hourly h = r.hourly();
        if (h != null && h.time() != null) {
            for (int i = 0; i < h.time().size(); i++) {
                LocalDateTime t = LocalDateTime.parse(h.time().get(i));
                if (t.toLocalDate().equals(date) && hours.contains(t.getHour())) {
                    hourly.add(new WeatherReport.HourlyPoint(
                            t.toLocalTime(),
                            orZero(at(h.temperature(), i)),
                            orZero(at(h.code(), i)).intValue(),
                            at(h.precip(), i),
                            orZero(at(h.isDay(), i)).intValue() == 1));
                }
            }
        }

        boolean hasCurrent = c != null && c.temperature() != null;
        return new WeatherReport(
                cfg.displayLabel(),
                hasCurrent ? c.temperature() : orZero(at(d.max(), 0)),
                hasCurrent && c.apparent() != null ? c.apparent() : orZero(at(d.max(), 0)),
                hasCurrent && c.code() != null ? c.code() : orZero(at(d.code(), 0)).intValue(),
                !hasCurrent || c.isDay() == null || c.isDay() == 1,
                orZero(at(d.max(), 0)),
                orZero(at(d.min(), 0)),
                orZero(at(d.code(), 0)).intValue(),
                at(d.precipChance(), 0),
                at(d.precipSum(), 0),
                at(d.windMax(), 0),
                time(at(d.sunrise(), 0)),
                time(at(d.sunset(), 0)),
                hourly);
    }

    private double[] coordinates(BriefProperties.Weather cfg) {
        if (cfg.latitude() != null && cfg.longitude() != null) {
            return new double[]{cfg.latitude(), cfg.longitude()};
        }
        double[] cached = cachedCoordinates;
        if (cached != null) return cached;

        GeoResponse geo = http.get()
                .uri("https://geocoding-api.open-meteo.com/v1/search", (UriBuilder b) -> {
                    b.queryParam("name", cfg.place())
                            .queryParam("count", 10)
                            .queryParam("language", "en")
                            .queryParam("format", "json");
                    if (cfg.countryCode() != null && !cfg.countryCode().isBlank()) {
                        b.queryParam("countryCode", cfg.countryCode());
                    }
                    return b.build();
                })
                .retrieve()
                .body(GeoResponse.class);

        if (geo == null || geo.results() == null || geo.results().isEmpty()) {
            throw new IllegalStateException("Couldn't find \"" + cfg.place()
                    + "\". Set brief.weather.latitude/longitude instead.");
        }
        GeoResult pick = geo.results().getFirst();
        if (cfg.region() != null && !cfg.region().isBlank()) {
            String wanted = cfg.region().toLowerCase(Locale.forLanguageTag("tr"));
            pick = geo.results().stream()
                    .filter(g -> g.admin1() != null && g.admin1().toLowerCase(Locale.forLanguageTag("tr")).contains(wanted))
                    .findFirst()
                    .orElse(pick);
        }
        cachedCoordinates = new double[]{pick.latitude(), pick.longitude()};
        return cachedCoordinates;
    }

    private static <T> T at(List<T> list, int i) {
        return list == null || i >= list.size() ? null : list.get(i);
    }

    private static Double orZero(Double v) {
        return v == null ? 0.0 : v;
    }

    private static Integer orZero(Integer v) {
        return v == null ? 0 : v;
    }

    private static LocalTime time(String isoDateTime) {
        return isoDateTime == null ? null : LocalDateTime.parse(isoDateTime).toLocalTime();
    }

    // ------------------------------------------------------------------ Open-Meteo JSON

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ForecastResponse(Current current, Hourly hourly, Daily daily) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Current(
            @JsonProperty("temperature_2m") Double temperature,
            @JsonProperty("apparent_temperature") Double apparent,
            @JsonProperty("weather_code") Integer code,
            @JsonProperty("is_day") Integer isDay) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Hourly(
            List<String> time,
            @JsonProperty("temperature_2m") List<Double> temperature,
            @JsonProperty("weather_code") List<Integer> code,
            @JsonProperty("precipitation_probability") List<Integer> precip,
            @JsonProperty("is_day") List<Integer> isDay) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Daily(
            List<String> time,
            @JsonProperty("weather_code") List<Integer> code,
            @JsonProperty("temperature_2m_max") List<Double> max,
            @JsonProperty("temperature_2m_min") List<Double> min,
            @JsonProperty("precipitation_probability_max") List<Integer> precipChance,
            @JsonProperty("precipitation_sum") List<Double> precipSum,
            @JsonProperty("wind_speed_10m_max") List<Double> windMax,
            List<String> sunrise,
            List<String> sunset) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GeoResponse(List<GeoResult> results) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GeoResult(String name, double latitude, double longitude, String admin1, String country) {}
}
