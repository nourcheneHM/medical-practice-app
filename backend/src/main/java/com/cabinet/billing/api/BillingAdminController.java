package com.cabinet.billing.api;

import com.cabinet.billing.api.BillingDtos.AlertView;
import com.cabinet.billing.api.BillingDtos.CorrectionRequest;
import com.cabinet.billing.api.BillingDtos.ItemRequest;
import com.cabinet.billing.api.BillingDtos.ItemView;
import com.cabinet.billing.api.BillingDtos.LedgerEntry;
import com.cabinet.billing.api.BillingDtos.PaymentView;
import com.cabinet.billing.api.BillingDtos.ResolveAlertRequest;
import com.cabinet.billing.domain.BillingEnums.ExportType;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingEnums.PaymentStatus;
import com.cabinet.billing.service.BillingAdminService;
import com.cabinet.billing.service.BillingExportService;
import com.cabinet.billing.service.BillingItemService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Price list, billing administration (metadata only) and CSV export (approved plan §4, §5, §8, §9.8, §11).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Billing administration")
public class BillingAdminController {

    private final BillingItemService items;
    private final BillingAdminService admin;
    private final BillingExportService export;

    public BillingAdminController(BillingItemService items, BillingAdminService admin, BillingExportService export) {
        this.items = items;
        this.admin = admin;
        this.export = export;
    }

    @GetMapping("/billing/items")
    @PreAuthorize("hasAnyRole('SECRETARY', 'ADMIN')")
    @Operation(summary = "Price list (TND)")
    public List<ItemView> items(@RequestParam(required = false) Boolean active) {
        return items.list(active);
    }

    @PostMapping("/billing/items")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Add a price list item")
    public ResponseEntity<ItemView> createItem(@Valid @RequestBody ItemRequest request) {
        ItemView created = items.create(request);
        return ResponseEntity.created(URI.create("/api/v1/billing/items/" + created.id())).body(created);
    }

    @PutMapping("/billing/items/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Update or deactivate a price list item (existing invoices keep their copy)")
    public ItemView updateItem(@PathVariable UUID id, @Valid @RequestBody ItemRequest request) {
        return items.update(id, request);
    }

    @GetMapping("/billing/payments")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Payments ledger (metadata only: invoice number, patient file number)")
    public PageResponse<LedgerEntry> ledger(
            @RequestParam(required = false) String invoiceNumber,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) PaymentMethod method,
            @RequestParam(required = false) PaymentStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(admin.ledger(invoiceNumber, from, to, method, status, page, size));
    }

    @PostMapping("/payments/{id}/corrections")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Correct a desk payment recorded in error (reason required; the original row is kept)")
    public ResponseEntity<PaymentView> correct(@PathVariable UUID id, @Valid @RequestBody CorrectionRequest request) {
        return ResponseEntity.status(201).body(admin.correct(id, request.reason()));
    }

    @GetMapping("/billing/alerts")
    @PreAuthorize("hasAnyRole('SECRETARY', 'ADMIN')")
    @Operation(summary = "Billing alerts (metadata only), newest first")
    public List<AlertView> alerts(@RequestParam(required = false) Boolean resolved) {
        return admin.alerts(resolved);
    }

    @PostMapping("/billing/alerts/{id}/resolve")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Resolve an alert with a mandatory note (never credits a payment)")
    public AlertView resolve(@PathVariable UUID id, @Valid @RequestBody ResolveAlertRequest request) {
        return admin.resolve(id, request.note());
    }

    @GetMapping("/billing/export")
    @PreAuthorize("hasAnyRole('SECRETARY', 'ADMIN')")
    @Operation(summary = "CSV export for the accountant (period of at most 366 days, file numbers only)")
    public ResponseEntity<byte[]> export(
            @RequestParam ExportType type,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        BillingExportService.Csv csv = export.export(type, from, to);
        return BillingFiles.csv(csv.filename(), csv.content());
    }
}
