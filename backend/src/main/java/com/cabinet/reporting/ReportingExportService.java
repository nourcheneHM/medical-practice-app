package com.cabinet.reporting;

import com.cabinet.audit.AuditAction;
import com.cabinet.audit.AuditService;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.AuthenticatedUser;
import com.cabinet.common.security.CurrentUser;
import com.cabinet.common.security.Role;
import com.cabinet.reporting.ReportingDataset.Period;
import java.sql.ResultSetMetaData;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Anonymised CSV export of the ADMIN reporting views (approved plan §8). Aggregates only, read as {@code cabinet_app}
 * from the same views as Metabase. Every export is logged in {@code reporting_export_log} and audited ({@code EXPORT},
 * target {@code REPORTING_EXPORT}) in the same transaction.
 */
@Service
public class ReportingExportService {

    static final int MAX_DAYS = 366;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AuditService audit;
    @Autowired
    private Clock clock;

    public record Csv(String filename, byte[] content) {
    }

    public record DatasetInfo(String name, Period period, String description) {
    }

    public List<DatasetInfo> datasets() {
        requireAdmin();
        List<DatasetInfo> out = new ArrayList<>();
        for (ReportingDataset d : ReportingDataset.values()) {
            out.add(new DatasetInfo(d.view(), d.period(), d.description()));
        }
        return out;
    }

    @Transactional
    public Csv export(String datasetName, LocalDate from, LocalDate to) {
        UUID by = requireAdmin().id();
        ReportingDataset dataset = ReportingDataset.fromView(datasetName == null ? "" : datasetName)
                .orElseThrow(() -> ApiException.fieldError("dataset", "unknown dataset"));
        String sql = "SELECT * FROM reporting." + dataset.view();
        Object[] args = {};
        if (dataset.period() == Period.NONE) {
            if (from != null || to != null) {
                throw ApiException.fieldError("from", "this dataset has no period: omit from and to");
            }
        } else {
            if (from == null || to == null) {
                throw ApiException.fieldError(from == null ? "from" : "to", "is required for this dataset");
            }
            if (to.isBefore(from)) {
                throw ApiException.fieldError("to", "must not be before from");
            }
            if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
                throw ApiException.fieldError("to", "the period must not exceed " + MAX_DAYS + " days");
            }
            String column = dataset.period().column();
            // A week or month is included when it starts within the period, or contains its first day.
            String lower = dataset.period() == Period.DAY ? "?::date"
                    : "date_trunc('" + column + "', ?::date::timestamp)::date";
            sql += " WHERE " + column + " >= " + lower + " AND " + column + " <= ?::date ORDER BY " + column;
            args = new Object[] {from, to};
        }

        ReportingCsv csv = new ReportingCsv();
        jdbc.query(sql, rs -> {
            ResultSetMetaData meta = rs.getMetaData();
            int n = meta.getColumnCount();
            String[] names = new String[n];
            for (int i = 0; i < n; i++) {
                names[i] = meta.getColumnLabel(i + 1);
            }
            csv.header(names);
            while (rs.next()) {
                Object[] values = new Object[n];
                for (int i = 0; i < n; i++) {
                    Object v = rs.getObject(i + 1);
                    values[i] = v instanceof java.sql.Date d ? d.toLocalDate() : v;
                }
                csv.row(values);
            }
            return null;
        }, args);

        UUID logId = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO reporting_export_log (id, exported_by, exported_at, dataset, period_from, period_to,
                                                  row_count)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, logId, by, Timestamp.from(clock.instant()), dataset.view(), from, to, csv.rows());
        audit.record(AuditAction.EXPORT, "REPORTING_EXPORT", logId);
        String name = "statistiques-" + dataset.view().replace('_', '-')
                + (from == null ? "" : "-" + from + "-" + to) + ".csv";
        return new Csv(name, csv.bytes());
    }

    /** Service-level check in addition to {@code @PreAuthorize}: ADMIN only. */
    private static AuthenticatedUser requireAdmin() {
        AuthenticatedUser user = CurrentUser.require();
        if (user.role() != Role.ADMIN) {
            throw new AccessDeniedException("Reporting export: ADMIN only");
        }
        return user;
    }
}
