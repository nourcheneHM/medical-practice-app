package com.cabinet.reporting.stats;

import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.patient.service.PatientSelfService;
import com.cabinet.reporting.stats.StatisticsViews.AdminStatistics;
import com.cabinet.reporting.stats.StatisticsViews.AgeBand;
import com.cabinet.reporting.stats.StatisticsViews.AppointmentsByStatus;
import com.cabinet.reporting.stats.StatisticsViews.AppointmentsByYear;
import com.cabinet.reporting.stats.StatisticsViews.ClinicalActivity;
import com.cabinet.reporting.stats.StatisticsViews.DoctorInvoicing;
import com.cabinet.reporting.stats.StatisticsViews.DoctorLeadTime;
import com.cabinet.reporting.stats.StatisticsViews.DoctorMedicalActivity;
import com.cabinet.reporting.stats.StatisticsViews.DoctorOutcomes;
import com.cabinet.reporting.stats.StatisticsViews.DoctorRef;
import com.cabinet.reporting.stats.StatisticsViews.DoctorReschedules;
import com.cabinet.reporting.stats.StatisticsViews.DoctorStatistics;
import com.cabinet.reporting.stats.StatisticsViews.DoctorWorkload;
import com.cabinet.reporting.stats.StatisticsViews.InvoiceTotals;
import com.cabinet.reporting.stats.StatisticsViews.LeadTime;
import com.cabinet.reporting.stats.StatisticsViews.NextAppointment;
import com.cabinet.reporting.stats.StatisticsViews.Notifications;
import com.cabinet.reporting.stats.StatisticsViews.OnlinePaymentsMonthly;
import com.cabinet.reporting.stats.StatisticsViews.Outcomes;
import com.cabinet.reporting.stats.StatisticsViews.PatientStatistics;
import com.cabinet.reporting.stats.StatisticsViews.PatientsMonthly;
import com.cabinet.reporting.stats.StatisticsViews.PaymentsMonthly;
import com.cabinet.reporting.stats.StatisticsViews.Period;
import com.cabinet.reporting.stats.StatisticsViews.ReceivablesBucket;
import com.cabinet.reporting.stats.StatisticsViews.Reschedules;
import com.cabinet.reporting.stats.StatisticsViews.SecretaryStatistics;
import com.cabinet.reporting.stats.StatisticsViews.Workload;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * In-app statistics (OBS-25, docs/api-obs-25.md). The scope comes only from the authenticated user ({@link CurrentUser}),
 * never from the request: ADMIN reads the {@code reporting} views (the same as Metabase and the CSV export, k = 5
 * suppression included); DOCTOR reads the same views restricted to their own {@code doctor_id}, with the columns of the
 * Phase 7 {@code reporting_doctor} views (no amounts); SECRETARY reads practice-wide scheduling, patient-file and
 * e-mail figures (no amounts, no medical activity, no personal actions: D13); PATIENT reads counts and totals of their
 * own appointments, invoices and documents only. Every role check is repeated here in addition to
 * {@code @PreAuthorize}. Reads are not audited (aggregates, like the other list pages); nothing is written.
 */
@Service
public class StatisticsService {

    static final int DEFAULT_MONTHS = 12;
    static final int MAX_MONTHS = 24;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Clock clock;
    @Autowired
    private ZoneId practiceZone;
    @Autowired
    private PatientSelfService patientSelf;

    // ================================================================== ADMIN

    @Transactional(readOnly = true)
    public AdminStatistics admin(Integer months) {
        require(Role.ADMIN);
        Period p = period(months);
        Object[] range = {p.from(), p.to()};
        return new AdminStatistics(p,
                jdbc.query("SELECT doctor_id, display_name, specialty, enabled FROM reporting.doctors "
                        + "ORDER BY display_name, doctor_id", (rs, i) -> new DoctorRef(rs.getObject(1, UUID.class),
                        rs.getString(2), rs.getString(3), rs.getBoolean(4))),
                appointmentsByStatus(p, null),
                jdbc.query("SELECT month, doctor_id, booked, completed, no_show, cancelled, no_show_rate, "
                        + "cancellation_rate FROM reporting.appointment_outcomes_monthly "
                        + "WHERE month BETWEEN ? AND ? ORDER BY month, doctor_id", (rs, i) -> new DoctorOutcomes(
                        date(rs, 1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                        rs.getLong(6), rs.getBigDecimal(7), rs.getBigDecimal(8)), range),
                jdbc.query("SELECT month, doctor_id, appointments, median_lead_hours, p90_lead_hours "
                        + "FROM reporting.booking_lead_time_monthly WHERE month BETWEEN ? AND ? "
                        + "ORDER BY month, doctor_id", (rs, i) -> new DoctorLeadTime(date(rs, 1),
                        rs.getObject(2, UUID.class), rs.getLong(3), rs.getBigDecimal(4), rs.getBigDecimal(5)), range),
                jdbc.query("SELECT week, doctor_id, booked_minutes, working_minutes, utilisation_rate "
                        + "FROM reporting.doctor_workload_weekly " + WEEKS + " ORDER BY week, doctor_id",
                        (rs, i) -> new DoctorWorkload(date(rs, 1), rs.getObject(2, UUID.class), rs.getLong(3),
                                rs.getLong(4), rs.getBigDecimal(5)), range),
                jdbc.query("SELECT month, doctor_id, reschedules, doctor_changes FROM reporting.reschedules_monthly "
                        + "WHERE month BETWEEN ? AND ? ORDER BY month, doctor_id", (rs, i) -> new DoctorReschedules(
                        date(rs, 1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4)), range),
                patientsMonthly(p),
                // k = 5 suppression is computed by the view itself; the values are passed through unchanged.
                jdbc.query("SELECT band_order, age_band, patients, suppressed FROM reporting.patient_age_bands "
                        + "ORDER BY band_order", (rs, i) -> new AgeBand(rs.getInt(1), rs.getString(2),
                        rs.getObject(3) == null ? null : rs.getLong(3), rs.getBoolean(4))),
                notifications(p),
                jdbc.query("SELECT month, doctor_id, consultations_finalized, consultation_drafts, "
                        + "prescriptions_issued, prescriptions_cancelled, documents_uploaded "
                        + "FROM reporting.medical_activity_monthly WHERE month BETWEEN ? AND ? "
                        + "ORDER BY month, doctor_id", (rs, i) -> new DoctorMedicalActivity(date(rs, 1),
                        rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
                        rs.getLong(7)), range),
                jdbc.query("SELECT month, doctor_id, invoices_issued, invoices_cancelled, invoiced_millimes, "
                        + "paid_millimes, outstanding_millimes, cancelled_millimes FROM reporting.invoicing_monthly "
                        + "WHERE month BETWEEN ? AND ? ORDER BY month, doctor_id", (rs, i) -> new DoctorInvoicing(
                        date(rs, 1), rs.getObject(2, UUID.class), rs.getLong(3), rs.getLong(4), tnd(rs, 5),
                        tnd(rs, 6), tnd(rs, 7), tnd(rs, 8)), range),
                jdbc.query("SELECT month, method, payments, collected_millimes, corrected_payments, "
                        + "corrected_millimes FROM reporting.payments_monthly WHERE month BETWEEN ? AND ? "
                        + "ORDER BY month, method", (rs, i) -> new PaymentsMonthly(date(rs, 1), rs.getString(2),
                        rs.getLong(3), tnd(rs, 4), rs.getLong(5), tnd(rs, 6)), range),
                jdbc.query("SELECT bucket_order, bucket, invoices, outstanding_millimes "
                        + "FROM reporting.receivables_aging ORDER BY bucket_order", (rs, i) -> new ReceivablesBucket(
                        rs.getInt(1), rs.getString(2), rs.getLong(3), tnd(rs, 4))),
                jdbc.query("SELECT month, payments, amount_millimes, provider_amount_cents, checkout_attempts, "
                        + "attempts_completed, attempts_expired, attempts_failed, attempts_open "
                        + "FROM reporting.online_payments_monthly WHERE month BETWEEN ? AND ? ORDER BY month",
                        (rs, i) -> new OnlinePaymentsMonthly(date(rs, 1), rs.getLong(2), tnd(rs, 3),
                                Money.formatUsd(rs.getLong(4)), rs.getLong(5), rs.getLong(6), rs.getLong(7),
                                rs.getLong(8), rs.getLong(9)), range));
    }

    // ================================================================== DOCTOR

    @Transactional(readOnly = true)
    public DoctorStatistics doctor(Integer months) {
        UUID me = require(Role.DOCTOR).id();
        Period p = period(months);
        Object[] mine = {p.from(), p.to(), me};
        return new DoctorStatistics(p,
                appointmentsByStatus(p, me),
                jdbc.query("SELECT month, booked, completed, no_show, cancelled, no_show_rate, cancellation_rate "
                        + "FROM reporting.appointment_outcomes_monthly WHERE month BETWEEN ? AND ? AND doctor_id = ? "
                        + "ORDER BY month", (rs, i) -> outcomes(rs), mine),
                jdbc.query("SELECT month, appointments, median_lead_hours, p90_lead_hours "
                        + "FROM reporting.booking_lead_time_monthly WHERE month BETWEEN ? AND ? AND doctor_id = ? "
                        + "ORDER BY month", (rs, i) -> new LeadTime(date(rs, 1), rs.getLong(2), rs.getBigDecimal(3),
                        rs.getBigDecimal(4)), mine),
                jdbc.query("SELECT week, booked_minutes, working_minutes, utilisation_rate "
                        + "FROM reporting.doctor_workload_weekly " + WEEKS + " AND doctor_id = ? ORDER BY week",
                        (rs, i) -> new Workload(date(rs, 1), rs.getLong(2), rs.getLong(3), rs.getBigDecimal(4)),
                        mine),
                // The columns of reporting_doctor.my_clinical_activity_monthly (documents_uploaded is ADMIN only).
                jdbc.query("SELECT month, consultations_finalized, consultation_drafts, prescriptions_issued, "
                        + "prescriptions_cancelled FROM reporting.medical_activity_monthly "
                        + "WHERE month BETWEEN ? AND ? AND doctor_id = ? ORDER BY month",
                        (rs, i) -> new ClinicalActivity(date(rs, 1), rs.getLong(2), rs.getLong(3), rs.getLong(4),
                                rs.getLong(5)), mine));
    }

    // ================================================================== SECRETARY

    @Transactional(readOnly = true)
    public SecretaryStatistics secretary(Integer months) {
        require(Role.SECRETARY);
        Period p = period(months);
        Object[] range = {p.from(), p.to()};
        return new SecretaryStatistics(p,
                appointmentsByStatus(p, null),
                // Practice-wide totals per month (no breakdown per doctor), rates recomputed with the view's formulas.
                jdbc.query("""
                        SELECT month, sum(booked) AS booked, sum(completed) AS completed, sum(no_show) AS no_show,
                               sum(cancelled) AS cancelled,
                               round(sum(no_show)::numeric / nullif(sum(completed) + sum(no_show), 0), 4),
                               round(sum(cancelled)::numeric / nullif(sum(booked), 0), 4)
                          FROM reporting.appointment_outcomes_monthly
                         WHERE month BETWEEN ? AND ?
                         GROUP BY month ORDER BY month
                        """, (rs, i) -> outcomes(rs), range),
                // A practice-wide median cannot be derived from the per-doctor medians: same formula as
                // reporting_private.booking_lead_time_monthly, over every doctor. Aggregate only.
                jdbc.query("""
                        SELECT date_trunc('month', a.start_at AT TIME ZONE ?)::date AS month,
                               count(*),
                               round((percentile_cont(0.5) WITHIN GROUP (
                                   ORDER BY greatest(extract(epoch FROM a.start_at - a.created_at), 0) / 3600))::numeric, 2),
                               round((percentile_cont(0.9) WITHIN GROUP (
                                   ORDER BY greatest(extract(epoch FROM a.start_at - a.created_at), 0) / 3600))::numeric, 2)
                          FROM appointment a
                         WHERE a.start_at >= ? AND a.start_at < ?
                         GROUP BY 1 ORDER BY 1
                        """, (rs, i) -> new LeadTime(date(rs, 1), rs.getLong(2), rs.getBigDecimal(3),
                        rs.getBigDecimal(4)), practiceZone.getId(), startOf(p.from()), startOf(p.to().plusDays(1))),
                jdbc.query("SELECT month, sum(reschedules), sum(doctor_changes) FROM reporting.reschedules_monthly "
                        + "WHERE month BETWEEN ? AND ? GROUP BY month ORDER BY month", (rs, i) -> new Reschedules(
                        date(rs, 1), rs.getLong(2), rs.getLong(3)), range),
                patientsMonthly(p),
                notifications(p));
    }

    // ================================================================== PATIENT

    /** Counts and totals of the patient's own records, which the patient can already list one by one. */
    @Transactional
    public PatientStatistics patient() {
        require(Role.PATIENT);
        UUID patientId = patientSelf.requireOwnPatient().getId();
        Timestamp now = Timestamp.from(clock.instant());

        List<NextAppointment> next = jdbc.query("""
                SELECT a.start_at, a.end_at, a.status, 'Dr ' || u.first_name || ' ' || u.last_name
                  FROM appointment a JOIN users u ON u.id = a.doctor_id
                 WHERE a.patient_id = ? AND a.start_at > ? AND a.status IN ('PLANIFIE', 'CONFIRME')
                 ORDER BY a.start_at, a.id LIMIT 1
                """, (rs, i) -> new NextAppointment(rs.getTimestamp(1).toInstant(), rs.getTimestamp(2).toInstant(),
                rs.getString(3), rs.getString(4)), patientId, now);
        long upcoming = count("SELECT count(*) FROM appointment WHERE patient_id = ? AND start_at > ? "
                + "AND status IN ('PLANIFIE', 'CONFIRME')", patientId, now);
        List<AppointmentsByYear> byYear = jdbc.query("""
                SELECT extract(year FROM start_at AT TIME ZONE ?)::int AS year, status, count(*)
                  FROM appointment WHERE patient_id = ?
                 GROUP BY 1, 2 ORDER BY 1, 2
                """, (rs, i) -> new AppointmentsByYear(rs.getInt(1), rs.getString(2), rs.getLong(3)),
                practiceZone.getId(), patientId);
        long total = byYear.stream().mapToLong(AppointmentsByYear::appointments).sum();
        long completed = byYear.stream().filter(r -> "TERMINE".equals(r.status()))
                .mapToLong(AppointmentsByYear::appointments).sum();

        // The invoices the patient can see: issued at least once (a number), as in GET /patients/me/invoices.
        InvoiceTotals invoices = jdbc.queryForObject("""
                SELECT count(*),
                       count(*) FILTER (WHERE status = 'CANCELLED'),
                       coalesce(sum(total) FILTER (WHERE status <> 'CANCELLED'), 0),
                       coalesce(sum(paid_total) FILTER (WHERE status <> 'CANCELLED'), 0),
                       coalesce(sum(total - paid_total) FILTER (WHERE status = 'ISSUED'), 0)
                  FROM invoice WHERE patient_id = ? AND number IS NOT NULL
                """, (rs, i) -> new InvoiceTotals(rs.getLong(1), rs.getLong(2), tnd(rs, 3), tnd(rs, 4), tnd(rs, 5)),
                patientId);
        // The documents the patient can see in their record (available, not withdrawn), as GET /patients/me/documents.
        long documents = count("SELECT count(*) FROM medical_document WHERE patient_id = ? AND status = 'AVAILABLE'",
                patientId);

        return new PatientStatistics(next.isEmpty() ? null : next.getFirst(), upcoming, total, byYear, completed,
                invoices, documents);
    }

    // ================================================================== shared

    /** Weeks starting within the period, or containing its first day. Parameters: from, to. */
    private static final String WEEKS = "WHERE week >= date_trunc('week', ?::date::timestamp)::date AND week <= ?";

    /** Appointments per month and status, practice-wide ({@code doctorId} null) or for one doctor. */
    private List<AppointmentsByStatus> appointmentsByStatus(Period p, UUID doctorId) {
        String sql = "SELECT date_trunc('month', day)::date AS month, status, sum(appointments)::bigint "
                + "FROM reporting.appointments_daily WHERE day BETWEEN ? AND ?"
                + (doctorId == null ? "" : " AND doctor_id = ?") + " GROUP BY 1, 2 ORDER BY 1, 2";
        Object[] args = doctorId == null ? new Object[] {p.from(), p.to()} : new Object[] {p.from(), p.to(), doctorId};
        return jdbc.query(sql, (rs, i) -> new AppointmentsByStatus(date(rs, 1), rs.getString(2), rs.getLong(3)),
                args);
    }

    private List<PatientsMonthly> patientsMonthly(Period p) {
        return jdbc.query("SELECT month, new_files, with_online_account, inactive FROM reporting.patients_monthly "
                + "WHERE month BETWEEN ? AND ? ORDER BY month", (rs, i) -> new PatientsMonthly(date(rs, 1),
                rs.getLong(2), rs.getLong(3), rs.getLong(4)), p.from(), p.to());
    }

    private List<Notifications> notifications(Period p) {
        return jdbc.query("SELECT month, type, status, notifications, delivery_attempts "
                + "FROM reporting.notifications_monthly WHERE month BETWEEN ? AND ? ORDER BY month, type, status",
                (rs, i) -> new Notifications(date(rs, 1), rs.getString(2), rs.getString(3), rs.getLong(4),
                        rs.getLong(5)), p.from(), p.to());
    }

    private static Outcomes outcomes(ResultSet rs) throws SQLException {
        return new Outcomes(date(rs, 1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5),
                rs.getBigDecimal(6), rs.getBigDecimal(7));
    }

    /** The last {@code months} calendar months, the current one included (Africa/Tunis). */
    Period period(Integer months) {
        int n = months == null ? DEFAULT_MONTHS : months;
        if (n < 1 || n > MAX_MONTHS) {
            throw ApiException.fieldError("months", "must be between 1 and " + MAX_MONTHS);
        }
        YearMonth current = YearMonth.from(clock.instant().atZone(practiceZone));
        return new Period(current.minusMonths(n - 1L).atDay(1), current.atEndOfMonth(), n);
    }

    private Timestamp startOf(LocalDate day) {
        return Timestamp.from(day.atStartOfDay(practiceZone).toInstant());
    }

    private long count(String sql, Object... args) {
        Long n = jdbc.queryForObject(sql, Long.class, args);
        return n == null ? 0 : n;
    }

    private static LocalDate date(ResultSet rs, int column) throws SQLException {
        return rs.getObject(column, LocalDate.class);
    }

    private static String tnd(ResultSet rs, int column) throws SQLException {
        return Money.formatTnd(rs.getLong(column));
    }

    /** Service-level role check in addition to {@code @PreAuthorize}. */
    private static AuthenticatedUser require(Role role) {
        AuthenticatedUser user = CurrentUser.require();
        if (user.role() != role) {
            throw new AccessDeniedException("Statistics: " + role + " only");
        }
        return user;
    }
}
