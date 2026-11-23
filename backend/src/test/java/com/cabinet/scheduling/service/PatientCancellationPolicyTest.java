package com.cabinet.scheduling.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

/** The 24-hour limit of patient cancellation, on instants (no time-zone dependency). */
class PatientCancellationPolicyTest {

    private static final Instant START = Instant.parse("2026-12-10T08:00:00Z");   // 09:00 in Africa/Tunis

    @Test
    void moreThanOrExactlyTwentyFourHoursBeforeIsAllowed() {
        assertThat(PatientCancellationPolicy.allows(START, START.minus(Duration.ofDays(3)))).isTrue();
        assertThat(PatientCancellationPolicy.allows(START, START.minus(Duration.ofHours(24)).minusNanos(1))).isTrue();
        assertThat(PatientCancellationPolicy.allows(START, START.minus(Duration.ofHours(24)))).isTrue();
    }

    @Test
    void lessThanTwentyFourHoursBeforeOrAfterTheStartIsRefused() {
        assertThat(PatientCancellationPolicy.allows(START, START.minus(Duration.ofHours(24)).plusNanos(1))).isFalse();
        assertThat(PatientCancellationPolicy.allows(START, START.minus(Duration.ofHours(23)))).isFalse();
        assertThat(PatientCancellationPolicy.allows(START, START)).isFalse();
        assertThat(PatientCancellationPolicy.allows(START, START.plus(Duration.ofMinutes(5)))).isFalse();
    }

    @Test
    void theLimitIsTheSameInstantWhateverTheZoneUsedToExpressIt() {
        Instant limit = PatientCancellationPolicy.cancellableUntil(START);
        assertThat(limit).isEqualTo(Instant.parse("2026-12-09T08:00:00Z"));
        Instant inTunis = ZonedDateTime.of(2026, 12, 9, 9, 0, 0, 0, ZoneId.of("Africa/Tunis")).toInstant();
        Instant inTokyo = ZonedDateTime.of(2026, 12, 9, 17, 0, 0, 0, ZoneId.of("Asia/Tokyo")).toInstant();
        assertThat(inTunis).isEqualTo(limit);
        assertThat(inTokyo).isEqualTo(limit);
        assertThat(PatientCancellationPolicy.allows(START, inTunis)).isTrue();
    }
}
