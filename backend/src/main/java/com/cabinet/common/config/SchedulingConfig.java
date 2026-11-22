package com.cabinet.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables {@code @Scheduled} (Phase 5 notification dispatcher), on Spring Boot's auto-configured task scheduler
 * (its own thread, separate from the {@code @Async} executor).
 */
@Configuration
@EnableScheduling
public class SchedulingConfig {
}
