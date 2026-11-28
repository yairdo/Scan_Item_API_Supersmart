package com.supersmart.scanitem.config;

import java.time.Clock;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AppConfig {

    /** Injected everywhere "now" matters (price-at-scan, promotion windows) so it can be controlled in tests. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
