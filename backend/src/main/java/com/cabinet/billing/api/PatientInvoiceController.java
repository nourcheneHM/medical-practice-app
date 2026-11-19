package com.cabinet.billing.api;

import com.cabinet.billing.api.BillingDtos.CheckoutResponse;
import com.cabinet.billing.api.BillingDtos.PatientInvoiceListItem;
import com.cabinet.billing.api.BillingDtos.PatientInvoiceView;
import com.cabinet.billing.service.InvoiceQueryService;
import com.cabinet.billing.service.InvoiceQueryService.Pdf;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * A patient's own invoices (approved plan §9.1, §16): issued, paid and cancelled-after-issue invoices, amounts in TND,
 * and the online payment button. Other patients' invoices and drafts are 404.
 */
@RestController
@RequestMapping("/api/v1/patients/me")
@PreAuthorize("hasRole('PATIENT')")
@Tag(name = "Patient invoices")
public class PatientInvoiceController {

    private final InvoiceQueryService queries;

    public PatientInvoiceController(InvoiceQueryService queries) {
        this.queries = queries;
    }

    @GetMapping("/invoices")
    @Operation(summary = "My invoices")
    public List<PatientInvoiceListItem> list() {
        return queries.patientInvoices();
    }

    @GetMapping("/invoices/{id}")
    @Operation(summary = "One of my invoices, with onlinePaymentAvailable (and the reason when not)")
    public PatientInvoiceView detail(@PathVariable UUID id) {
        return queries.patientInvoice(id);
    }

    @GetMapping("/invoices/{id}/pdf")
    @Operation(summary = "Invoice PDF")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID id) {
        Pdf pdf = queries.patientInvoicePdf(id);
        return BillingFiles.pdf(pdf.filename(), pdf.content());
    }

    @GetMapping("/payments/{id}/receipt")
    @Operation(summary = "Receipt PDF of one of my payments")
    public ResponseEntity<byte[]> receipt(@PathVariable UUID id) {
        Pdf pdf = queries.patientReceiptPdf(id);
        return BillingFiles.pdf(pdf.filename(), pdf.content());
    }

    @PostMapping("/invoices/{id}/checkout")
    @Operation(summary = "Pay online: returns the Stripe Checkout URL to redirect to (409 ONLINE_PAYMENT_IN_PROGRESS "
            + "with Retry-After while an earlier attempt is being verified)")
    public CheckoutResponse checkout(@PathVariable UUID id) {
        return queries.checkout(id);
    }
}
