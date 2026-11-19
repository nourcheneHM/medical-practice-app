package com.cabinet.billing.service;

import com.cabinet.billing.api.BillingDtos.ItemRequest;
import com.cabinet.billing.api.BillingDtos.ItemView;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.exception.ApiException;
import com.cabinet.common.security.Role;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Price list (plan §5): admins create, update and deactivate items (never delete); secretaries and admins read it.
 * Changing a price never affects existing invoices, whose lines keep a copy of label and price.
 */
@Service
public class BillingItemService {

    static final RowMapper<ItemRow> ITEM = (rs, i) -> new ItemRow(rs.getObject("id", UUID.class),
            rs.getString("label"), rs.getLong("unit_price"), rs.getBoolean("active"),
            rs.getTimestamp("updated_at").toInstant());

    record ItemRow(UUID id, String label, long unitPrice, boolean active, Instant updatedAt) {
    }

    private final JdbcTemplate jdbc;
    private final Clock clock;

    public BillingItemService(JdbcTemplate jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<ItemView> list(Boolean active) {
        BillingAccess.require(Role.SECRETARY, Role.ADMIN);
        String sql = "SELECT id, label, unit_price, active, updated_at FROM billing_item"
                + (active == null ? "" : " WHERE active = ?") + " ORDER BY lower(label), id";
        List<ItemRow> rows = active == null ? jdbc.query(sql, ITEM) : jdbc.query(sql, ITEM, active);
        return rows.stream().map(BillingItemService::view).toList();
    }

    @Transactional
    public ItemView create(ItemRequest request) {
        UUID by = BillingAccess.require(Role.ADMIN).id();
        long price = Money.parseTnd(request.unitPrice(), "unitPrice");
        UUID id = UUID.randomUUID();
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("""
                INSERT INTO billing_item (id, label, unit_price, active, created_at, created_by, updated_at, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, id, clean(request.label()), price, request.active() == null || request.active(), now, by, now, by);
        return view(find(id).orElseThrow());
    }

    @Transactional
    public ItemView update(UUID id, ItemRequest request) {
        UUID by = BillingAccess.require(Role.ADMIN).id();
        long price = Money.parseTnd(request.unitPrice(), "unitPrice");
        int updated = jdbc.update("""
                UPDATE billing_item SET label = ?, unit_price = ?, active = ?, updated_at = ?, updated_by = ?,
                       version = version + 1
                 WHERE id = ?
                """, clean(request.label()), price, request.active() == null || request.active(),
                Timestamp.from(clock.instant()), by, id);
        if (updated == 0) {
            throw ApiException.notFound("Billing item");
        }
        return view(find(id).orElseThrow());
    }

    Optional<ItemRow> find(UUID id) {
        return jdbc.query("SELECT id, label, unit_price, active, updated_at FROM billing_item WHERE id = ?", ITEM, id)
                .stream().findFirst();
    }

    private static String clean(String label) {
        return label.strip().replaceAll("\\s+", " ");
    }

    private static ItemView view(ItemRow row) {
        return new ItemView(row.id(), row.label(), Money.formatTnd(row.unitPrice()), row.active(), row.updatedAt());
    }
}
