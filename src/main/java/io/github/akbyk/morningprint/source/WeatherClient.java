package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.model.WeatherReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriBuilder;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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

    private static final Logger log = LoggerFactory.getLogger(WeatherClient.class);
    private static final Duration REUSE_FOR = Duration.ofMinutes(30);
    private static final Duration MET_MIN_INTERVAL = Duration.ofHours(3); // MET's rule outside the Nordics

    private final BriefProperties props;
    private final MetNorwayClient met;
    private final RestClient http = RestClient.create();
    private volatile double[] cachedCoordinates;
    private volatile Cached lastGood;

    private record Cached(LocalDate date, WeatherReport report, Instant fetchedAt, String source) {}

    public WeatherClient(BriefProperties props, MetNorwayClient met) {
        this.props = props;
        this.met = met;
    }

    /**
     * Weather for a day, trying in order: a result from the last 30 minutes, Open-Meteo,
     * MET Norway, and finally the last forecast that worked for that day, however old.
     * Only throws when all of those fail. The cache lives in memory, so it's gone after the
     * server restarts or a free host spins down; the MET backup covers that case.
     */
    public WeatherReport fetch(LocalDate date) {
        Cached last = lastGood;
        Instant now = Instant.now();
        if (last != null && last.date().equals(date) && last.fetchedAt().plus(REUSE_FOR).isAfter(now)) {
            return last.report();
        }

        BriefProperties.Weather cfg = props.weather();
        List<Integer> hours = cfg.hours() == null || cfg.hours().isEmpty() ? List.of(9, 12, 15, 18, 21) : cfg.hours();
        String openMeteoError;
        String metError;
        try {
            double[] coords = coordinates(cfg);
            try {
                return remember(date, fetchOpenMeteo(date, coords), "open-meteo");
            } catch (RuntimeException e) {
                openMeteoError = shortMessage(e);
                log.warn("Open-Meteo failed ({}), trying MET Norway", openMeteoError);
            }
            if (last != null && last.date().equals(date) && "met".equals(last.source())
                    && last.fetchedAt().plus(MET_MIN_INTERVAL).isAfter(now)) {
                return last.report();
            }
            try {
                return remember(date, met.fetch(date, coords[0], coords[1], props.zone(), cfg.displayLabel(), hours), "met");
            } catch (RuntimeException e) {
                metError = shortMessage(e);
                log.warn("MET Norway failed too ({})", metError);
            }
        } catch (RuntimeException e) {
            openMeteoError = "location lookup failed: " + shortMessage(e);
            metError = "skipped";
        }

        if (last != null && last.date().equals(date)) {
            log.warn("Using the weather fetched at {}", last.fetchedAt());
            return last.report();
        }
        throw new IllegalStateException("Open-Meteo: " + openMeteoError + "; MET Norway: " + metError);
    }

    private WeatherReport remember(LocalDate date, WeatherReport report, String source) {
        lastGood = new Cached(date, report, Instant.now(), source);
        return report;
    }

    private static String shortMessage(RuntimeException e) {
        String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return m.length() > 60 ? m.substring(0, 60) + "…" : m;
    }

    private WeatherReport fetchOpenMeteo(LocalDate date, double[] coords) {
        BriefProperties.Weather cfg = props.weather();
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
        try {
            cachedCoordinates = geocodeOpenMeteo(cfg);
        } catch (RuntimeException e) {
            log.warn("Open-Meteo place lookup failed ({}), trying OpenStreetMap", shortMessage(e));
            cachedCoordinates = geocodeNominatim(cfg);
        }
        return cachedCoordinates;
    }

    /** Backup place lookup: OpenStreetMap's Nominatim. Called at most once per server start. */
    private double[] geocodeNominatim(BriefProperties.Weather cfg) {
        String query = cfg.region() == null || cfg.region().isBlank() ? cfg.place() : cfg.place() + ", " + cfg.region();
        String url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=1&q="
                + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + (cfg.countryCode() == null || cfg.countryCode().isBlank() ? ""
                    : "&countrycodes=" + cfg.countryCode().toLowerCase(Locale.ROOT));
        NominatimResult[] results = http.get()
                .uri(URI.create(url))
                .header("User-Agent", "morning-print/1.0 github.com/akbyk/morning-print")
                .retrieve()
                .body(NominatimResult[].class);
        if (results == null || results.length == 0) {
            throw new IllegalStateException("Couldn't find \"" + query + "\". Set brief.weather.latitude/longitude instead.");
        }
        return new double[]{Double.parseDouble(results[0].lat()), Double.parseDouble(results[0].lon())};
    }

    private double[] geocodeOpenMeteo(BriefProperties.Weather cfg) {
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
        return new double[]{pick.latitude(), pick.longitude()};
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
    public record NominatimResult(String lat, String lon) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record GeoResult(String name, double latitude, double longitude, String admin1, String country) {}
}
