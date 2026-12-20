package io.github.akbyk.morningprint;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.TimeZone;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class MorningPrintApplication {

    public static void main(String[] args) {
        // All-day calendar dates are read in the JVM's default zone, so pin it to yours.
        // Cloud hosts usually default to UTC. Override with the TZ environment variable.
        String tz = System.getenv("TZ");
        TimeZone.setDefault(TimeZone.getTimeZone(tz == null || tz.isBlank() ? "Europe/Istanbul" : tz));
        System.setProperty("java.awt.headless", "true");
        SpringApplication.run(MorningPrintApplication.class, args);
    }
}
