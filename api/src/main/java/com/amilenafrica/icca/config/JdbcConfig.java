package com.amilenafrica.icca.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.time.ZoneId;

@Configuration
public class JdbcConfig {

    @Bean
    ZoneId appZone(AppProperties app) {
        return ZoneId.of(app.timezone() == null ? "Africa/Nairobi" : app.timezone());
    }

    /** Single worker: only one sync runs at a time. */
    @Bean(name = "syncExecutor")
    ThreadPoolTaskExecutor syncExecutor() {
        ThreadPoolTaskExecutor ex = new ThreadPoolTaskExecutor();
        ex.setCorePoolSize(1);
        ex.setMaxPoolSize(1);
        ex.setQueueCapacity(5);
        ex.setThreadNamePrefix("survey-sync-");
        ex.initialize();
        return ex;
    }
}
