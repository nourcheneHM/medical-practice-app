package com.cabinet.scheduling.domain;

import java.util.EnumSet;
import java.util.Set;

/**
 * Appointment statuses (cahier §3.2). New appointments are CONFIRME; PLANIFIE is kept for compatibility but no flow
 * creates it. TERMINE, ABSENT and ANNULE are terminal.
 */
public enum AppointmentStatus {
    PLANIFIE,
    CONFIRME,
    TERMINE,
    ANNULE,
    ABSENT;

    /** Statuses that occupy the time slot (the exclusion constraints use the same list). */
    public static final Set<AppointmentStatus> OCCUPYING = EnumSet.of(PLANIFIE, CONFIRME, TERMINE, ABSENT);

    /** Statuses that grant the doctor access to the patient (ANNULE and ABSENT never do). */
    public static final Set<AppointmentStatus> GRANTING_ACCESS = EnumSet.of(PLANIFIE, CONFIRME, TERMINE);

    /** Upcoming appointments that an unavailability would conflict with. */
    public static final Set<AppointmentStatus> SCHEDULED = EnumSet.of(PLANIFIE, CONFIRME);

    public boolean isTerminal() {
        return this == TERMINE || this == ABSENT || this == ANNULE;
    }
}
