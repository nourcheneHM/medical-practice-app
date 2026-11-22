package com.cabinet.notification.service;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * {@code app.notifications.*} (approved plan §14).
 *
 * @param enabled      master switch: when false nothing is delivered (the outbox keeps filling)
 * @param polling      periodic poll of due rows; when false only the after-commit wake-up runs (test profile)
 * @param pollInterval delay between polls (ISO-8601, e.g. {@code PT30S})
 * @param batchSize    rows claimed per run
 */
@Validated
@ConfigurationProperties(prefix = "app.notifications")
public record NotificationProperties(@DefaultValue("true") boolean enabled,
                                     @DefaultValue("true") boolean polling,
                                     @DefaultValue("PT30S") Duration pollInterval,
                                     @DefaultValue("20") @Min(1) @Max(200) int batchSize) {

    /** Fixed by the approved plan, not configurable. */
    public static final int MAX_ATTEMPTS = 3;
    public static final Duration FIRST_RETRY_DELAY = Duration.ofMinutes(5);
    public static final Duration SECOND_RETRY_DELAY = Duration.ofMinutes(30);
    public static final Duration LEASE = Duration.ofMinutes(5);
    public static final Duration REMINDER_LEAD = Duration.ofHours(24);
    public static final Duration REMINDER_LATE_LIMIT = Duration.ofHours(2);
}
