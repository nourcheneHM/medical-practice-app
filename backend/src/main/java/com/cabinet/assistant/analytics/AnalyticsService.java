package com.cabinet.assistant.analytics;

import com.cabinet.assistant.AssistantProperties;
import com.cabinet.assistant.analytics.AnalyticsDtos.AnalyticsAnswer;
import com.cabinet.assistant.analytics.AnalyticsDtos.AnalyticsPeriod;
import com.cabinet.assistant.analytics.AnalyticsDtos.Breakdown;
import com.cabinet.assistant.analytics.AnalyticsDtos.Function;
import com.cabinet.assistant.analytics.AnalyticsDtos.Intent;
import com.cabinet.assistant.analytics.AnalyticsDtos.PeriodKey;
import com.cabinet.assistant.analytics.AnalyticsDtos.Point;
import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.exception.ErrorCode;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

/**
 * Statistics assistant (G-33 conditions): predefined read-only functions over the aggregated {@code reporting} views
 * (the same views as Metabase and the CSV export), no free SQL, no identifier, no medical content. A doctor only gets
 * their own figures and no amounts (like the DOCTOR dashboard); the administrator gets the whole practice. Every
 * question is audited.
 */
@Service
public class AnalyticsService {

    private static final ZoneId TUNIS = ZoneId.of("Africa/Tunis");

    @Autowired
    private IntentReader intents;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditService audit;
    @Autowired
    private Clock clock;
    @Autowired
    private AssistantProperties props;

    /**
     * No surrounding transaction: the model call can take seconds and must not hold a database connection, the audit
     * entry is written in its own transaction, and each statistics query only reads the reporting views.
     */
    public AnalyticsAnswer ask(String question) {
        AuthenticatedUser user = CurrentUser.require();
        if (user.role() != Role.DOCTOR && user.role() != Role.ADMIN) {
            throw new AccessDeniedException("Statistics are for doctors and the administrator");
        }
        if (!props.enabled()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCode.ASSISTANT_DISABLED, "The assistant is not enabled.");
        }
        IntentReader.Read read = intents.read(question.strip());
        Intent intent = read.intent();
        AnalyticsPeriod period = period(intent.period(), LocalDate.now(clock.withZone(TUNIS)));
        UUID doctor = user.role() == Role.DOCTOR ? user.id() : null;
        String scope = doctor == null ? "PRACTICE" : "ME";
        audit.record(AuditAction.READ, "ANALYTICS_ASSISTANT", null);

        if (intent.function() == Function.REVENUE && doctor != null) {
            return new AnalyticsAnswer(intent.function(), intent.breakdown(), period, scope, "TND", Map.of(), List.of(),
                    read.method(), "AMOUNTS_ADMIN_ONLY");
        }
        Result r = switch (intent.function()) {
            case APPOINTMENTS -> appointments(period, doctor, intent.breakdown());
            case NO_SHOW_RATE -> noShowRate(period, doctor, intent.breakdown());
            case CANCELLATIONS -> cancellations(period, doctor, intent.breakdown());
            case OCCUPANCY -> occupancy(period, doctor);
            case LEAD_TIME -> leadTime(period, doctor);
            case REVENUE -> revenue(period);
        };
        return new AnalyticsAnswer(intent.function(), intent.breakdown(), period, scope, r.unit(), r.summary(), r.series(),
                read.method(), null);
    }

    record Result(String unit, Map<String, Object> summary, List<Point> series) {
    }

    /** Periods in Africa/Tunis days; "this week" starts on Monday. */
    static AnalyticsPeriod period(PeriodKey key, LocalDate today) {
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate first = today.withDayOfMonth(1);
        return switch (key) {
            case THIS_WEEK -> new AnalyticsPeriod(key, monday, monday.plusDays(6));
            case LAST_WEEK -> new AnalyticsPeriod(key, monday.minusWeeks(1), monday.minusDays(1));
            case THIS_MONTH -> new AnalyticsPeriod(key, first, first.plusMonths(1).minusDays(1));
            case LAST_MONTH -> new AnalyticsPeriod(key, first.minusMonths(1), first.minusDays(1));
            case LAST_3_MONTHS -> new AnalyticsPeriod(key, first.minusMonths(2), today);
            case LAST_6_MONTHS -> new AnalyticsPeriod(key, first.minusMonths(5), today);
            case THIS_YEAR -> new AnalyticsPeriod(key, today.withDayOfYear(1), today);
            case LAST_12_MONTHS -> new AnalyticsPeriod(key, first.minusMonths(11), today);
        };
    }

    // ---------------------------------------------------------------- appointments by day and status

    /** Counts by status over the period, from reporting.appointments_daily, grouped by the requested key. */
    private Map<String, Map<String, Long>> dailyCounts(AnalyticsPeriod p, UUID doctor, Breakdown by) {
        String key = switch (by) {
            case WEEKDAY -> "extract(isodow from day)::int::text";
            case STATUS -> "'ALL'";
            default -> "to_char(day, 'YYYY-MM')";
        };
        String sql = "SELECT " + key + " AS k, status, sum(appointments) AS n FROM reporting.appointments_daily"
                + " WHERE day BETWEEN ? AND ?" + (doctor != null ? " AND doctor_id = ?" : "") + " GROUP BY 1, 2";
        Object[] args = doctor != null ? new Object[] {p.from(), p.to(), doctor} : new Object[] {p.from(), p.to()};
        Map<String, Map<String, Long>> out = new TreeMap<>();
        jdbc.query(sql, rs -> {
            out.computeIfAbsent(rs.getString("k"), k -> new LinkedHashMap<>())
                    .merge(rs.getString("status"), rs.getLong("n"), Long::sum);
        }, args);
        return out;
    }

    private Result appointments(AnalyticsPeriod p, UUID doctor, Breakdown by) {
        Map<String, Map<String, Long>> counts = dailyCounts(p, doctor, by);
        Map<String, Long> byStatus = new LinkedHashMap<>();
        counts.values().forEach(m -> m.forEach((s, n) -> byStatus.merge(s, n, Long::sum)));
        long total = byStatus.values().stream().mapToLong(Long::longValue).sum();
        long cancelled = byStatus.getOrDefault("ANNULE", 0L);
        List<Point> series = new ArrayList<>();
        if (by == Breakdown.STATUS) {
            for (String s : List.of("CONFIRME", "TERMINE", "ABSENT", "ANNULE")) {
                series.add(new Point(s, byStatus.getOrDefault(s, 0L), Map.of()));
            }
        } else {
            for (String k : keys(counts, by, p)) {
                Map<String, Long> m = counts.getOrDefault(k, Map.of());
                long kept = m.values().stream().mapToLong(Long::longValue).sum() - m.getOrDefault("ANNULE", 0L);
                series.add(new Point(k, kept, Map.of("cancelled", m.getOrDefault("ANNULE", 0L))));
            }
        }
        return new Result("COUNT", map("total", total - cancelled, "cancelled", cancelled,
                "completed", byStatus.getOrDefault("TERMINE", 0L), "noShow", byStatus.getOrDefault("ABSENT", 0L)), series);
    }

    /** No-show rate = absent / (completed + absent), cancellations excluded (same definition as the reporting views). */
    private Result noShowRate(AnalyticsPeriod p, UUID doctor, Breakdown by) {
        Map<String, Map<String, Long>> counts = dailyCounts(p, doctor, by);
        long absent = 0, done = 0;
        List<Point> series = new ArrayList<>();
        for (String k : keys(counts, by, p)) {
            Map<String, Long> m = counts.getOrDefault(k, Map.of());
            long a = m.getOrDefault("ABSENT", 0L), t = m.getOrDefault("TERMINE", 0L);
            absent += a;
            done += t;
            series.add(new Point(k, rate(a, a + t), Map.of("noShow", a, "seen", a + t)));
        }
        return new Result("PERCENT", map("rate", rate(absent, absent + done), "noShow", absent, "seen", absent + done), series);
    }

    /** Cancellations and their share of all booked appointments. */
    private Result cancellations(AnalyticsPeriod p, UUID doctor, Breakdown by) {
        Map<String, Map<String, Long>> counts = dailyCounts(p, doctor, by);
        long cancelled = 0, booked = 0;
        List<Point> series = new ArrayList<>();
        for (String k : keys(counts, by, p)) {
            Map<String, Long> m = counts.getOrDefault(k, Map.of());
            long c = m.getOrDefault("ANNULE", 0L), all = m.values().stream().mapToLong(Long::longValue).sum();
            cancelled += c;
            booked += all;
            series.add(new Point(k, c, Map.of("booked", all)));
        }
        return new Result("COUNT", map("cancelled", cancelled, "booked", booked, "rate", rate(cancelled, booked)), series);
    }

    // ---------------------------------------------------------------- occupancy, lead time, revenue

    /** Booked minutes / working minutes per ISO week (current working-hour template, see reporting.md §1.5). */
    private Result occupancy(AnalyticsPeriod p, UUID doctor) {
        String sql = "SELECT to_char(week, 'YYYY-MM-DD') AS k, sum(booked_minutes) AS booked, sum(working_minutes) AS working"
                + " FROM reporting.doctor_workload_weekly WHERE week BETWEEN ? AND ?"
                + (doctor != null ? " AND doctor_id = ?" : "") + " GROUP BY 1 ORDER BY 1";
        LocalDate fromMonday = p.from().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        Object[] args = doctor != null ? new Object[] {fromMonday, p.to(), doctor} : new Object[] {fromMonday, p.to()};
        List<Point> series = new ArrayList<>();
        long[] totals = new long[2];
        jdbc.query(sql, rs -> {
            long booked = rs.getLong("booked"), working = rs.getLong("working");
            totals[0] += booked;
            totals[1] += working;
            series.add(new Point(rs.getString("k"), rate(booked, working), Map.of("bookedMinutes", booked, "workingMinutes", working)));
        }, args);
        return new Result("PERCENT", map("rate", rate(totals[0], totals[1]), "bookedMinutes", totals[0], "workingMinutes", totals[1]), series);
    }

    /** Median time between booking and appointment, per month (reporting.booking_lead_time_monthly). */
    private Result leadTime(AnalyticsPeriod p, UUID doctor) {
        String sql = "SELECT to_char(month, 'YYYY-MM') AS k, sum(appointments) AS n,"
                + " percentile_disc(0.5) WITHIN GROUP (ORDER BY median_lead_hours) AS median"
                + " FROM reporting.booking_lead_time_monthly WHERE month BETWEEN date_trunc('month', ?::date)::date AND ?"
                + (doctor != null ? " AND doctor_id = ?" : "") + " GROUP BY 1 ORDER BY 1";
        Object[] args = doctor != null ? new Object[] {p.from(), p.to(), doctor} : new Object[] {p.from(), p.to()};
        List<Point> series = new ArrayList<>();
        jdbc.query(sql, rs -> {
            BigDecimal median = rs.getBigDecimal("median");
            series.add(new Point(rs.getString("k"), median == null ? null : median.setScale(1, RoundingMode.HALF_UP),
                    Map.of("appointments", rs.getLong("n"))));
        }, args);
        Object latest = series.isEmpty() ? null : series.getLast().value();
        return new Result("HOURS", map("medianHours", latest), series);
    }

    /** ADMIN only: invoiced, paid and outstanding amounts per month of issue (TND, exact decimal strings). */
    private Result revenue(AnalyticsPeriod p) {
        String sql = "SELECT to_char(month, 'YYYY-MM') AS k, sum(invoiced_millimes) AS invoiced, sum(paid_millimes) AS paid,"
                + " sum(outstanding_millimes) AS outstanding FROM reporting.invoicing_monthly"
                + " WHERE month BETWEEN date_trunc('month', ?::date)::date AND ? GROUP BY 1 ORDER BY 1";
        List<Point> series = new ArrayList<>();
        long[] t = new long[3];
        jdbc.query(sql, rs -> {
            long inv = rs.getLong("invoiced"), paid = rs.getLong("paid"), out = rs.getLong("outstanding");
            t[0] += inv;
            t[1] += paid;
            t[2] += out;
            series.add(new Point(rs.getString("k"), tnd(inv), Map.of("paid", tnd(paid), "outstanding", tnd(out))));
        }, p.from(), p.to());
        return new Result("TND", map("invoiced", tnd(t[0]), "paid", tnd(t[1]), "outstanding", tnd(t[2])), series);
    }

    // ---------------------------------------------------------------- helpers

    /** Every label of the breakdown, empty ones included, so a chart has no missing month or weekday. */
    private static List<String> keys(Map<String, Map<String, Long>> counts, Breakdown by, AnalyticsPeriod p) {
        List<String> keys = new ArrayList<>();
        if (by == Breakdown.WEEKDAY) {
            for (int d = 1; d <= 7; d++) {
                keys.add(String.valueOf(d));
            }
        } else {
            for (LocalDate m = p.from().withDayOfMonth(1); !m.isAfter(p.to()); m = m.plusMonths(1)) {
                keys.add(m.toString().substring(0, 7));
            }
        }
        return keys;
    }

    /** Ratio rounded to 4 decimals (like the reporting views), or null when nothing to divide. */
    static BigDecimal rate(long part, long whole) {
        return whole == 0 ? null : BigDecimal.valueOf(part).divide(BigDecimal.valueOf(whole), 4, RoundingMode.HALF_UP);
    }

    /** Integer millimes to an exact TND string ("120.500"). */
    static String tnd(long millimes) {
        return BigDecimal.valueOf(millimes, 3).toPlainString();
    }

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }
}
