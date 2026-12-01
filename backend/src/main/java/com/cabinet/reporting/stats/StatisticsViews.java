package com.cabinet.reporting.stats;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Responses of the in-app statistics (OBS-25, docs/api-obs-25.md). Aggregates only: no row per patient, appointment,
 * invoice or payment, no free text. Amounts are exact decimal strings in TND ("120.500"); Stripe amounts in USD
 * ("12.00"). Rates are fractions rounded to 4 decimals (0.2500 = 25 %).
 */
public final class StatisticsViews {

    private StatisticsViews() {
    }

    /** First day of the first month and last day of the last month covered (Africa/Tunis calendar). */
    public record Period(LocalDate from, LocalDate to, int months) {
    }

    // ------------------------------------------------------------------ shared rows

    public record AppointmentsByStatus(LocalDate month, String status, long appointments) {
    }

    public record Outcomes(LocalDate month, long booked, long completed, long noShow, long cancelled,
                           BigDecimal noShowRate, BigDecimal cancellationRate) {
    }

    public record LeadTime(LocalDate month, long appointments, BigDecimal medianLeadHours, BigDecimal p90LeadHours) {
    }

    public record Workload(LocalDate week, long bookedMinutes, long workingMinutes, BigDecimal utilisationRate) {
    }

    public record Reschedules(LocalDate month, long reschedules, long doctorChanges) {
    }

    public record PatientsMonthly(LocalDate month, long newFiles, long withOnlineAccount, long inactive) {
    }

    public record Notifications(LocalDate month, String type, String status, long notifications,
                                long deliveryAttempts) {
    }

    // ------------------------------------------------------------------ ADMIN

    public record DoctorRef(UUID doctorId, String displayName, String specialty, boolean enabled) {
    }

    public record DoctorOutcomes(LocalDate month, UUID doctorId, long booked, long completed, long noShow,
                                 long cancelled, BigDecimal noShowRate, BigDecimal cancellationRate) {
    }

    public record DoctorLeadTime(LocalDate month, UUID doctorId, long appointments, BigDecimal medianLeadHours,
                                 BigDecimal p90LeadHours) {
    }

    public record DoctorWorkload(LocalDate week, UUID doctorId, long bookedMinutes, long workingMinutes,
                                 BigDecimal utilisationRate) {
    }

    public record DoctorReschedules(LocalDate month, UUID doctorId, long reschedules, long doctorChanges) {
    }

    /** k = 5: {@code patients} is null and {@code suppressed} true for a hidden band (reporting.patient_age_bands). */
    public record AgeBand(int bandOrder, String ageBand, Long patients, boolean suppressed) {
    }

    public record DoctorMedicalActivity(LocalDate month, UUID doctorId, long consultationsFinalized,
                                        long consultationDrafts, long prescriptionsIssued, long prescriptionsCancelled,
                                        long documentsUploaded) {
    }

    public record DoctorInvoicing(LocalDate month, UUID doctorId, long invoicesIssued, long invoicesCancelled,
                                  String invoicedTnd, String paidTnd, String outstandingTnd, String cancelledTnd) {
    }

    public record PaymentsMonthly(LocalDate month, String method, long payments, String collectedTnd,
                                  long correctedPayments, String correctedTnd) {
    }

    public record ReceivablesBucket(int bucketOrder, String bucket, long invoices, String outstandingTnd) {
    }

    public record OnlinePaymentsMonthly(LocalDate month, long payments, String amountTnd, String providerAmountUsd,
                                        long checkoutAttempts, long attemptsCompleted, long attemptsExpired,
                                        long attemptsFailed, long attemptsOpen) {
    }

    public record AdminStatistics(Period period, List<DoctorRef> doctors,
                                  List<AppointmentsByStatus> appointmentsByStatus, List<DoctorOutcomes> outcomes,
                                  List<DoctorLeadTime> leadTimes, List<DoctorWorkload> workload,
                                  List<DoctorReschedules> reschedules, List<PatientsMonthly> patients,
                                  List<AgeBand> ageBands, List<Notifications> notifications,
                                  List<DoctorMedicalActivity> medicalActivity, List<DoctorInvoicing> invoicing,
                                  List<PaymentsMonthly> payments, List<ReceivablesBucket> receivables,
                                  List<OnlinePaymentsMonthly> onlinePayments) {
    }

    // ------------------------------------------------------------------ DOCTOR (own figures, no amounts)

    /** The columns of reporting_doctor.my_clinical_activity_monthly. */
    public record ClinicalActivity(LocalDate month, long consultationsFinalized, long consultationDrafts,
                                   long prescriptionsIssued, long prescriptionsCancelled) {
    }

    public record DoctorStatistics(Period period, List<AppointmentsByStatus> appointmentsByStatus,
                                   List<Outcomes> outcomes, List<LeadTime> leadTimes, List<Workload> workload,
                                   List<ClinicalActivity> clinicalActivity) {
    }

    // ------------------------------------------------------------------ SECRETARY (practice-wide, no amounts)

    public record SecretaryStatistics(Period period, List<AppointmentsByStatus> appointmentsByStatus,
                                      List<Outcomes> outcomes, List<LeadTime> leadTimes,
                                      List<Reschedules> reschedules, List<PatientsMonthly> patients,
                                      List<Notifications> notifications) {
    }

    // ------------------------------------------------------------------ PATIENT (own records only)

    public record NextAppointment(Instant start, Instant end, String status, String doctorName) {
    }

    public record AppointmentsByYear(int year, String status, long appointments) {
    }

    /** Invoices the patient can see (issued at least once). Totals exclude cancelled invoices. */
    public record InvoiceTotals(long invoices, long cancelled, String invoicedTnd, String paidTnd,
                                String outstandingTnd) {
    }

    public record PatientStatistics(NextAppointment nextAppointment, long upcomingAppointments,
                                    long totalAppointments, List<AppointmentsByYear> appointmentsByYear,
                                    long completedVisits, InvoiceTotals invoices, long documents) {
    }
}
