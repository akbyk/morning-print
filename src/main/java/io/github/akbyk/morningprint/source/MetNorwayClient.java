package io.github.akbyk.morningprint.source;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.akbyk.morningprint.model.WeatherReport;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.URI;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Backup weather source: MET Norway's Locationforecast (https://api.met.no), free and keyless,
 * with worldwide coverage. Used when Open-Meteo fails (for example when a shared cloud IP has
 * used up Open-Meteo's daily limit). Data: MET Norway, CC BY 4.0.
 *
 * MET requires a User-Agent that identifies the app; generic ones like "Java" are blocked.
 * It has no precipitation probability or sunrise/sunset in this endpoint, so those parts
 * of the paper are simply left out when this source is used.
 */
@Component
public class MetNorwayClient {

    private static final String USER_AGENT = "morning-print/1.0 github.com/akbyk/morning-print";

    private final RestClient http = RestClient.builder()
            .defaultHeader("User-Agent", USER_AGENT)
            .build();

    public WeatherReport fetch(LocalDate date, double lat, double lon, ZoneId zone, String label, List<Integer> hours) {
        // MET asks for at most 4 decimals in coordinates.
        String url = String.format(Locale.ROOT,
                "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=%.4f&lon=%.4f", lat, lon);
        Compact r = http.get().uri(URI.create(url)).retrieve().body(Compact.class);
        if (r == null || r.properties() == null || r.properties().timeseries() == null) {
            throw new IllegalStateException("MET Norway returned no forecast");
        }

        List<Step> today = new ArrayList<>();
        for (Step s : r.properties().timeseries()) {
            if (s.time() == null || s.data() == null || s.data().instant() == null) continue;
            LocalDateTime t = LocalDateTime.ofInstant(Instant.parse(s.time()), zone);
            if (t.toLocalDate().equals(date)) today.add(s);
        }
        if (today.isEmpty()) {
            throw new IllegalStateException("MET Norway has no forecast for " + date);
        }

        // "Now" = the step closest to the current time (or the first step for another day).
        Instant now = Instant.now();
        Step current = today.getFirst();
        for (Step s : today) {
            if (Math.abs(Instant.parse(s.time()).getEpochSecond() - now.getEpochSecond())
                    < Math.abs(Instant.parse(current.time()).getEpochSecond() - now.getEpochSecond())) {
                current = s;
            }
        }

        double max = -Double.MAX_VALUE, min = Double.MAX_VALUE, windMax = 0, precip = 0;
        int dayCode = 0;
        boolean anyPrecip = false;
        List<WeatherReport.HourlyPoint> hourly = new ArrayList<>();
        for (Step s : today) {
            LocalDateTime t = LocalDateTime.ofInstant(Instant.parse(s.time()), zone);
            Details d = s.data().instant().details();
            if (d == null || d.temperature() == null) continue;
            max = Math.max(max, d.temperature());
            min = Math.min(min, d.temperature());
            if (d.windSpeed() != null) windMax = Math.max(windMax, d.windSpeed() * 3.6);

            Period next = s.data().next1() != null ? s.data().next1() : s.data().next6();
            String symbol = next == null || next.summary() == null ? null : next.summary().symbol();
            int code = wmoCode(symbol);
            if (s.data().next1() != null && s.data().next1().details() != null
                    && s.data().next1().details().precipitation() != null) {
                precip += s.data().next1().details().precipitation();
                anyPrecip = true;
            }
            // Like Open-Meteo's daily code: the most severe weather during waking hours.
            if (t.getHour() >= 6 && t.getHour() <= 21) dayCode = Math.max(dayCode, code);
            if (hours.contains(t.getHour()) && t.getMinute() == 0) {
                hourly.add(new WeatherReport.HourlyPoint(t.toLocalTime(), d.temperature(), code, null,
                        isDay(symbol, t.getHour())));
            }
        }

        if (max == -Double.MAX_VALUE) {
            throw new IllegalStateException("MET Norway returned no temperatures");
        }
        Details cd = current.data().instant().details();
        double temp = cd != null && cd.temperature() != null ? cd.temperature() : max;
        double windKmh = cd == null || cd.windSpeed() == null ? 0 : cd.windSpeed() * 3.6;
        Period cn = current.data().next1() != null ? current.data().next1() : current.data().next6();
        String currentSymbol = cn == null || cn.summary() == null ? null : cn.summary().symbol();
        int currentHour = LocalDateTime.ofInstant(Instant.parse(current.time()), zone).getHour();

        return new WeatherReport(
                label,
                temp,
                windChill(temp, windKmh),
                wmoCode(currentSymbol),
                isDay(currentSymbol, currentHour),
                max,
                min,
                dayCode,
                null,
                anyPrecip ? precip : null,
                windMax,
                null,
                null,
                hourly);
    }

    /** Wind chill (Environment Canada formula); same as the temperature when it doesn't apply. */
    static double windChill(double t, double windKmh) {
        if (t > 10 || windKmh < 4.8) return t;
        double v = Math.pow(windKmh, 0.16);
        return 13.12 + 0.6215 * t - 11.37 * v + 0.3965 * t * v;
    }

    static boolean isDay(String symbol, int hour) {
        if (symbol != null && symbol.endsWith("_night")) return false;
        if (symbol != null && (symbol.endsWith("_day") || symbol.endsWith("_polartwilight"))) return true;
        return hour >= 7 && hour < 17; // symbols without a suffix (cloudy, rain...) don't say
    }

    /** Maps MET symbol codes (e.g. "lightrainshowers_day") to the WMO codes the renderer uses. */
    static int wmoCode(String symbol) {
        if (symbol == null) return 3;
        String s = symbol.replaceAll("_(day|night|polartwilight)$", "");
        if (s.contains("thunder")) return 95;
        if (s.contains("sleet")) return s.startsWith("heavy") ? 67 : 66;
        if (s.contains("snow")) {
            if (s.contains("showers")) return s.startsWith("heavy") ? 86 : 85;
            return s.startsWith("light") ? 71 : s.startsWith("heavy") ? 75 : 73;
        }
        if (s.contains("rain")) {
            if (s.contains("showers")) return s.startsWith("light") ? 80 : s.startsWith("heavy") ? 82 : 81;
            return s.startsWith("light") ? 61 : s.startsWith("heavy") ? 65 : 63;
        }
        return switch (s) {
            case "clearsky" -> 0;
            case "fair" -> 1;
            case "partlycloudy" -> 2;
            case "fog" -> 45;
            default -> 3; // cloudy and anything unknown
        };
    }

    // ------------------------------------------------------------------ MET JSON

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Compact(Properties properties) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Properties(List<Step> timeseries) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Step(String time, StepData data) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StepData(
            InstantBlock instant,
            @JsonProperty("next_1_hours") Period next1,
            @JsonProperty("next_6_hours") Period next6) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record InstantBlock(Details details) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Details(
            @JsonProperty("air_temperature") Double temperature,
            @JsonProperty("wind_speed") Double windSpeed) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Period(Summary summary, PeriodDetails details) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Summary(@JsonProperty("symbol_code") String symbol) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PeriodDetails(@JsonProperty("precipitation_amount") Double precipitation) {}
}
