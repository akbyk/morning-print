package io.github.akbyk.morningprint.render;

/**
 * Maps WMO weather codes (used by Open-Meteo) to a short description and an icon.
 * Reference: https://open-meteo.com/en/docs (section "WMO Weather interpretation codes").
 */
public final class WeatherCodes {

    public enum Icon { CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, SNOW, THUNDER }

    private WeatherCodes() {}

    public static String describe(int code) {
        return switch (code) {
            case 0 -> "Clear sky";
            case 1 -> "Mostly clear";
            case 2 -> "Partly cloudy";
            case 3 -> "Overcast";
            case 45 -> "Fog";
            case 48 -> "Freezing fog";
            case 51 -> "Light drizzle";
            case 53 -> "Drizzle";
            case 55 -> "Heavy drizzle";
            case 56, 57 -> "Freezing drizzle";
            case 61 -> "Light rain";
            case 63 -> "Rain";
            case 65 -> "Heavy rain";
            case 66, 67 -> "Freezing rain";
            case 71 -> "Light snow";
            case 73 -> "Snow";
            case 75 -> "Heavy snow";
            case 77 -> "Snow grains";
            case 80 -> "Light showers";
            case 81 -> "Showers";
            case 82 -> "Violent showers";
            case 85 -> "Snow showers";
            case 86 -> "Heavy snow showers";
            case 95 -> "Thunderstorm";
            case 96, 99 -> "Thunderstorm, hail";
            default -> "Unknown (" + code + ")";
        };
    }

    public static Icon icon(int code) {
        return switch (code) {
            case 0, 1 -> Icon.CLEAR;
            case 2 -> Icon.PARTLY;
            case 3 -> Icon.CLOUD;
            case 45, 48 -> Icon.FOG;
            case 51, 53, 55, 56, 57 -> Icon.DRIZZLE;
            case 61, 63, 65, 66, 67, 80, 81, 82 -> Icon.RAIN;
            case 71, 73, 75, 77, 85, 86 -> Icon.SNOW;
            case 95, 96, 99 -> Icon.THUNDER;
            default -> Icon.CLOUD;
        };
    }
}
