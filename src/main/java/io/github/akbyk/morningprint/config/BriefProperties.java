package io.github.akbyk.morningprint.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.ZoneId;
import java.util.List;

/**
 * Everything configurable lives under {@code brief.*} in application.yml.
 * Secrets (Todoist token, calendar URL, access token) come from environment variables.
 */
@ConfigurationProperties("brief")
public record BriefProperties(
        String title,
        String timezone,
        Weather weather,
        Calendar calendar,
        Todoist todoist,
        Printer printer,
        Security security,
        Telegram telegram,
        Spotify spotify
) {

    public ZoneId zone() {
        return ZoneId.of(timezone == null || timezone.isBlank() ? "Europe/Istanbul" : timezone);
    }

    /**
     * @param place       name looked up with Open-Meteo's geocoder, e.g. "Konuralp"
     * @param region      province/state used to pick the right match when several places share
     *                    the name, e.g. "Düzce" (optional)
     * @param countryCode ISO country code to narrow the search, e.g. "TR" (optional)
     * @param label       what's printed under the masthead; defaults to "place, region"
     * @param latitude    set both latitude and longitude to skip geocoding entirely (optional)
     * @param hours       hours of the day shown in the hourly strip
     */
    public record Weather(
            String place,
            String region,
            String countryCode,
            String label,
            Double latitude,
            Double longitude,
            List<Integer> hours
    ) {
        public String displayLabel() {
            if (label != null && !label.isBlank()) return label;
            if (region != null && !region.isBlank()) return place + ", " + region;
            return place;
        }
    }

    public record Calendar(List<Feed> feeds) {
        /** @param url the calendar's "Secret address in iCal format" */
        public record Feed(String name, String url) {}
    }

    /**
     * @param token  API token from Todoist Settings → Integrations → Developer
     * @param filter a Todoist filter query, written in your Todoist app's language
     */
    public record Todoist(String token, String filter) {}

    /**
     * @param mode      DIRECT: this app connects to the printer itself (must run on your home network).
     *                  RELAY: this app only serves /api/print-job and the ESP32 relay prints it.
     *                  NONE: no printing, just previews.
     * @param host      printer IP on your network (DIRECT mode)
     * @param port      raw printing port, 9100 on practically every network receipt printer
     * @param cron      Spring cron expression (sec min hour day month weekday), DIRECT mode only
     * @param feedLines blank lines fed after the page
     * @param cut       send the cut command at the end
     */
    public record Printer(
            Mode mode,
            String host,
            int port,
            String cron,
            int feedLines,
            boolean cut
    ) {
        public enum Mode { DIRECT, RELAY, NONE }
    }

    /** @param botToken from @BotFather; the server needs it only to download photos sent to the bot */
    public record Telegram(String botToken) {}

    /** Optional: keys from developer.spotify.com, so /playlist can print track lists. */
    public record Spotify(String clientId, String clientSecret) {}

    /** @param token shared secret required on every request (header X-Brief-Token or ?token=). Blank = no auth. */
    public record Security(String token) {}
}
