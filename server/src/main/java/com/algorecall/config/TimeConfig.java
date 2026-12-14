package com.algorecall.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * Single source of truth for the application's time zone.
 * <p>
 * {@code app.timezone} (env {@code APP_TIMEZONE}) selects the zone; when blank the JVM's
 * system default zone is used. Every "today"/"now" computation must go through the
 * {@link Clock} bean (or {@link ZoneId} bean) defined here.
 */
@Configuration
@Slf4j
public class TimeConfig {

    /**
     * Zone for code that cannot receive Spring beans (e.g. JPA entity callbacks).
     * Updated once when the {@link ZoneId} bean is created.
     */
    private static volatile ZoneId currentZone = ZoneId.systemDefault();

    @Bean
    public ZoneId appZoneId(@Value("${app.timezone:}") String timezone) {
        ZoneId zone;
        if (timezone == null || timezone.isBlank()) {
            zone = ZoneId.systemDefault();
        } else {
            try {
                zone = ZoneId.of(timezone.trim());
            } catch (Exception e) {
                throw new IllegalStateException("Invalid app.timezone / APP_TIMEZONE value: '" + timezone + "'", e);
            }
        }
        currentZone = zone;
        log.info("Application time zone: {}", zone);
        return zone;
    }

    @Bean
    public Clock appClock(ZoneId appZoneId) {
        return Clock.system(appZoneId);
    }

    public static ZoneId currentZone() {
        return currentZone;
    }
}
