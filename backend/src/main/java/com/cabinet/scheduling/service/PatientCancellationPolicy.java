package com.cabinet.scheduling.service;

import java.time.Duration;
import java.time.Instant;

/**
 * Patients may cancel their own appointment until 24 hours before its start (rule of 23 nov. 2026, superseding the
 * Phase 3 rule that patients could not cancel). The limit is computed on instants: exactly 24 hours (86 400 seconds)
 * before the start instant is still allowed. No local calendar day is involved, so the practice time zone (Africa/Tunis)
 * and the caller's time zone do not change the result.
 */
final class PatientCancellationPolicy {

    static final Duration MINIMUM_NOTICE = Duration.ofHours(24);

    private PatientCancellationPolicy() {
    }

    /** The last instant at which the patient may still cancel. */
    static Instant cancellableUntil(Instant start) {
        return start.minus(MINIMUM_NOTICE);
    }

    /** True when {@code now} is at least 24 hours before {@code start}. */
    static boolean allows(Instant start, Instant now) {
        return !now.isAfter(cancellableUntil(start));
    }
}
