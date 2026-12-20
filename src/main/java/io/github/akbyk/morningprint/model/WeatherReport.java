package io.github.akbyk.morningprint.model;

import java.time.LocalTime;
import java.util.List;

/**
 * Weather for the day being printed. Codes are WMO weather codes as returned by Open-Meteo.
 */
public record WeatherReport(
        String locationLabel,
        double currentTemp,
        double feelsLike,
        int currentCode,
        boolean currentIsDay,
        double maxTemp,
        double minTemp,
        int dayCode,
        Integer precipChance,
        Double precipSum,
        Double windMax,
        LocalTime sunrise,
        LocalTime sunset,
        List<HourlyPoint> hourly
) {
    public record HourlyPoint(LocalTime time, double temp, int code, Integer precipChance, boolean isDay) {}
}
