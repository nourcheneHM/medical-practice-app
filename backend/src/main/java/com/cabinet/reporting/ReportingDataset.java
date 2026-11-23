package com.cabinet.reporting;

import java.util.Arrays;
import java.util.Optional;

/**
 * The exportable datasets: the ADMIN views of the {@code reporting} schema only (approved plan §8). The scoped views of
 * {@code reporting_doctor} and {@code reporting_secretary} are never exportable through the API. The SQL only ever uses
 * the fixed view name of a constant, never request input.
 */
public enum ReportingDataset {

    DOCTORS("doctors", Period.NONE, "Doctors (staff directory)"),
    APPOINTMENTS_DAILY("appointments_daily", Period.DAY, "Appointments per day, doctor and status"),
    APPOINTMENT_OUTCOMES_MONTHLY("appointment_outcomes_monthly", Period.MONTH,
            "Appointment outcomes per month and doctor (completed, no-show, cancelled, rates)"),
    BOOKING_LEAD_TIME_MONTHLY("booking_lead_time_monthly", Period.MONTH,
            "Booking lead time per month and doctor (median, 90th percentile, hours)"),
    DOCTOR_WORKLOAD_WEEKLY("doctor_workload_weekly", Period.WEEK,
            "Booked and working minutes per ISO week and doctor, utilisation"),
    RESCHEDULES_MONTHLY("reschedules_monthly", Period.MONTH, "Reschedules per month and doctor"),
    PATIENTS_MONTHLY("patients_monthly", Period.MONTH, "New patient files per month"),
    PATIENT_AGE_BANDS("patient_age_bands", Period.NONE, "Patient files by age band today (k = 5 suppression)"),
    NOTIFICATIONS_MONTHLY("notifications_monthly", Period.MONTH, "E-mail notifications per month, type and status"),
    MEDICAL_ACTIVITY_MONTHLY("medical_activity_monthly", Period.MONTH,
            "Consultations, prescriptions and documents per month and doctor (counts only)"),
    INVOICING_MONTHLY("invoicing_monthly", Period.MONTH, "Invoiced, paid and outstanding amounts per month and doctor"),
    PAYMENTS_MONTHLY("payments_monthly", Period.MONTH, "Payments collected per month and method"),
    RECEIVABLES_AGING("receivables_aging", Period.NONE, "Outstanding balance today by days since issue"),
    ONLINE_PAYMENTS_MONTHLY("online_payments_monthly", Period.MONTH,
            "Stripe Checkout (test mode) payments and attempts per month");

    /** How a dataset is restricted to a period: by its {@code day}, {@code week} or {@code month} column, or not. */
    public enum Period {
        NONE(null), DAY("day"), WEEK("week"), MONTH("month");

        private final String column;

        Period(String column) {
            this.column = column;
        }

        public String column() {
            return column;
        }
    }

    private final String view;
    private final Period period;
    private final String description;

    ReportingDataset(String view, Period period, String description) {
        this.view = view;
        this.period = period;
        this.description = description;
    }

    /** The dataset name used by the API (the view name). */
    public String view() {
        return view;
    }

    public Period period() {
        return period;
    }

    public String description() {
        return description;
    }

    public static Optional<ReportingDataset> fromView(String name) {
        return Arrays.stream(values()).filter(d -> d.view.equals(name)).findFirst();
    }
}
