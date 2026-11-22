package com.cabinet.scheduling.service;

import java.time.Duration;
import java.time.Instant;

/** Who may book how far ahead (approved plan §2). Applies to booking and rescheduling. */
public enum BookingWindow {
    /** Patients: from now + 2 hours to 90 days ahead. */
    PATIENT(Duration.ofHours(2), Duration.ofDays(90)),
    /** Secretaries and doctors: from now to 365 days ahead. */
    STAFF(Duration.ZERO, Duration.ofDays(365));

    private final Duration minimumLead;
    private final Duration maximumAhead;

    BookingWindow(Duration minimumLead, Duration maximumAhead) {
        this.minimumLead = minimumLead;
        this.maximumAhead = maximumAhead;
    }

    public Instant earliest(Instant now) {
        return now.plus(minimumLead);
    }

    public Instant latest(Instant now) {
        return now.plus(maximumAhead);
    }

    public boolean contains(Instant slotStart, Instant now) {
        return !slotStart.isBefore(earliest(now)) && !slotStart.isAfter(latest(now));
    }
}
