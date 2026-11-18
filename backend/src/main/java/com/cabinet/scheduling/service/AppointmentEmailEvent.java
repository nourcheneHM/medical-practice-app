package com.cabinet.scheduling.service;

import java.time.Instant;
import java.util.UUID;

/**
 * Request to send a confirmation e-mail once the appointment operation has committed. For a reschedule, the previous
 * doctor and start are carried so the e-mail can say what changed.
 */
public record AppointmentEmailEvent(Kind kind, UUID appointmentId, UUID previousDoctorId, Instant previousStartAt) {

    public enum Kind { BOOKED, CANCELLED, RESCHEDULED }

    public static AppointmentEmailEvent of(Kind kind, UUID appointmentId) {
        return new AppointmentEmailEvent(kind, appointmentId, null, null);
    }
}
