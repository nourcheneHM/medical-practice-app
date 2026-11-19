package com.cabinet.billing.api;

import com.cabinet.billing.api.BillingDtos.CancelRequest;
import com.cabinet.billing.api.BillingDtos.CreateInvoiceRequest;
import com.cabinet.billing.api.BillingDtos.DeskPaymentRequest;
import com.cabinet.billing.api.BillingDtos.InvoiceDetail;
import com.cabinet.billing.api.BillingDtos.InvoiceListItem;
import com.cabinet.billing.api.BillingDtos.PaymentView;
import com.cabinet.billing.api.BillingDtos.ReplaceLinesRequest;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentState;
import com.cabinet.billing.service.DeskPaymentService;
import com.cabinet.billing.service.InvoiceQueryService;
import com.cabinet.billing.service.InvoiceQueryService.Pdf;
import com.cabinet.billing.service.InvoiceService;
import com.cabinet.user.api.UserDtos.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Invoices for secretaries (approved plan §6, §7, §16). Invoice access is for secretaries only: admins and doctors get
 * 403 here (admins have the metadata-only billing administration instead).
 */
@RestController
@RequestMapping("/api/v1")
@PreAuthorize("hasRole('SECRETARY')")
@Tag(name = "Invoices", description = "Invoices, desk payments, PDFs (secretary)")
public class InvoiceController {

    private final InvoiceService invoices;
    private final InvoiceQueryService queries;
    private final DeskPaymentService payments;

    public InvoiceController(InvoiceService invoices, InvoiceQueryService queries, DeskPaymentService payments) {
        this.invoices = invoices;
        this.queries = queries;
        this.payments = payments;
    }

    @PostMapping("/invoices")
    @Operation(summary = "Create a draft invoice for a completed appointment (TERMINE)")
    public ResponseEntity<InvoiceDetail> create(@Valid @RequestBody CreateInvoiceRequest request) {
        UUID id = invoices.createDraft(request.appointmentId(), request.lines());
        return ResponseEntity.created(URI.create("/api/v1/invoices/" + id)).body(queries.detail(id));
    }

    @PutMapping("/invoices/{id}")
    @Operation(summary = "Replace all lines of a draft invoice")
    public InvoiceDetail replaceLines(@PathVariable UUID id, @Valid @RequestBody ReplaceLinesRequest request) {
        invoices.replaceLines(id, request.lines());
        return queries.detail(id);
    }

    @PostMapping("/invoices/{id}/issue")
    @Operation(summary = "Issue a draft: assigns the next yearly number; the content is then frozen")
    public InvoiceDetail issue(@PathVariable UUID id) {
        invoices.issue(id);
        return queries.detail(id);
    }

    @PostMapping("/invoices/{id}/cancel")
    @Operation(summary = "Discard a draft, or cancel an issued invoice that received no payment")
    public InvoiceDetail cancel(@PathVariable UUID id, @Valid @RequestBody CancelRequest request) {
        invoices.cancel(id, request.reason());
        return queries.detail(id);
    }

    @GetMapping("/invoices")
    @Operation(summary = "Invoices, newest first (service date period, status, payment state, patient, alert)")
    public PageResponse<InvoiceListItem> search(
            @RequestParam(required = false) InvoiceStatus status,
            @RequestParam(required = false) PaymentState paymentState,
            @RequestParam(required = false) UUID patientId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Boolean alert,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.from(queries.search(status, paymentState, patientId, from, to, alert, page, size));
    }

    @GetMapping("/invoices/{id}")
    @Operation(summary = "Invoice with lines, payments, corrections, online attempts and alerts")
    public InvoiceDetail detail(@PathVariable UUID id) {
        return queries.detail(id);
    }

    @GetMapping("/invoices/{id}/pdf")
    @Operation(summary = "Invoice PDF (drafts carry a BROUILLON watermark)")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        Pdf pdf = queries.invoicePdf(id);
        return BillingFiles.pdf(pdf.filename(), pdf.content());
    }

    @PostMapping("/invoices/{id}/payments")
    @Operation(summary = "Record a desk payment (Idempotency-Key header: a repeated key returns the first result)")
    public ResponseEntity<PaymentView> recordPayment(@PathVariable UUID id,
                                                     @RequestHeader(name = "Idempotency-Key", required = false)
                                                     String idempotencyKey,
                                                     @Valid @RequestBody DeskPaymentRequest request) {
        DeskPaymentService.Recorded result = payments.record(id, idempotencyKey, request);
        if (result.created()) {
            return ResponseEntity.created(URI.create("/api/v1/payments/" + result.payment().id() + "/receipt"))
                    .body(result.payment());
        }
        return ResponseEntity.ok(result.payment());
    }

    @GetMapping("/payments/{id}/receipt")
    @Operation(summary = "Payment receipt PDF")
    public ResponseEntity<byte[]> receipt(@PathVariable UUID id) {
        Pdf pdf = queries.receiptPdf(id);
        return BillingFiles.pdf(pdf.filename(), pdf.content());
    }
}
