package com.cabinet.common.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Enables {@code @Async} (account e-mails are sent off the request thread, after commit), using Spring Boot's
 * auto-configured application task executor.
 */
@Configuration
@EnableAsync
public class AsyncConfig {
}
