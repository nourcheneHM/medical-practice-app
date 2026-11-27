package com.cabinet.billing.api;

import com.cabinet.billing.domain.BillingEnums.AlertType;
import com.cabinet.billing.domain.BillingEnums.AttemptStatus;
import com.cabinet.billing.domain.BillingEnums.ClosedBy;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.OnlinePaymentUnavailableReason;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingEnums.PaymentState;
import com.cabinet.billing.domain.BillingEnums.PaymentStatus;
import com.cabinet.scheduling.api.AppointmentViews.PatientRef;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Billing requests and responses (approved plan §16). Every amount is a decimal string with exact scale: TND with 3
 * decimals ({@code "120.000"}), USD with 2 ({@code "120.00"}). No medical data, no staff contact details.
 */
public final class BillingDtos {

    private BillingDtos() {
    }

    // ---------------------------------------------------------------- requests

    public record ItemRequest(@NotBlank @Size(max = 100) String label,
                              @NotNull @Schema(example = "45.000", description = "TND, at most 3 decimals")
                              String unitPrice,
                              Boolean active) {
    }

    public record LineRequest(@NotNull UUID itemId,
                              @NotNull @Min(1) @Max(99) Integer quantity,
                              @Schema(description = "Optional price for this draft line (TND); default: the "
                                      + "price list price") String unitPrice) {
    }

    public record CreateInvoiceRequest(@NotNull UUID appointmentId,
                                       @Valid @Size(max = 50) List<@NotNull LineRequest> lines) {
    }

    public record ReplaceLinesRequest(@NotNull @Valid @Size(max = 50) List<@NotNull LineRequest> lines) {
    }

    public record CancelRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record DeskPaymentRequest(@NotNull PaymentMethod method,
                                     @NotNull @Schema(example = "50.000") String amount,
                                     @Schema(description = "Default: now. Not in the future, not before the issue "
                                             + "date.") OffsetDateTime paidAt,
                                     @Size(max = 100) @Schema(description = "Cheque number or transfer reference. "
                                             + "Never a card number.") String reference) {
    }

    public record CorrectionRequest(@NotBlank @Size(max = 500) String reason) {
    }

    public record ResolveAlertRequest(@NotBlank @Size(max = 1000) String note) {
    }

    // ---------------------------------------------------------------- staff views

    public record ItemView(UUID id, String label, String unitPrice, boolean active, Instant updatedAt) {
    }

    /** Own schema name: other modules also have a DoctorRef, and the OpenAPI document keeps one schema per name. */
    @Schema(name = "InvoiceDoctorRef")
    public record DoctorRef(UUID id, String name) {
    }

    public record LineView(UUID id, int position, UUID itemId, String label, int quantity, String unitPrice,
                           String lineTotal) {
    }

    public record CorrectionView(UUID id, Instant correctedAt, UUID correctedBy, String reason) {
    }

    public record PaymentView(UUID id, PaymentMethod method, String amount, String currency, Instant paidAt,
                              String reference, String balanceAfter, PaymentStatus status, String providerAmount,
                              String providerCurrency, String conversionRule, String stripeSessionId,
                              String stripePaymentIntentId, CorrectionView correction) {
    }

    public record AttemptView(UUID id, AttemptStatus status, String expectedAmount, String expectedProviderAmount,
                              Instant createdAt, Instant expiresAt, ClosedBy closedBy, boolean credited,
                              String stripeSessionId) {
    }

    public record AlertView(UUID id, AlertType type, UUID invoiceId, String invoiceNumber, String patientFileNumber,
                            UUID attemptId, String eventId, String stripeSessionId, String expectedAmount,
                            String expectedProviderAmount, Instant createdAt, Instant resolvedAt, UUID resolvedBy,
                            String resolutionNote) {
    }

    public record InvoiceListItem(UUID id, String number, InvoiceStatus status, PaymentState paymentState,
                                  LocalDate serviceDate, Instant issuedAt, PatientRef patient, String currency,
                                  String total, String paidTotal, String balance, boolean alertFlag,
                                  Instant createdAt) {
    }

    public record InvoiceDetail(UUID id, String number, InvoiceStatus status, PaymentState paymentState,
                                UUID appointmentId, LocalDate serviceDate, Instant issuedAt, PatientRef patient,
                                DoctorRef doctor, String currency, String total, String paidTotal, String balance,
                                boolean alertFlag, Instant cancelledAt, String cancelReason, List<LineView> lines,
                                List<PaymentView> payments, List<AttemptView> attempts, List<AlertView> alerts,
                                Instant createdAt) {
    }

    /** Payments ledger entry (admin, metadata only: no patient name, no invoice document). */
    public record LedgerEntry(UUID paymentId, UUID invoiceId, String invoiceNumber, String patientFileNumber,
                              Instant paidAt, PaymentMethod method, String amount, String currency,
                              String providerAmount, String providerCurrency, String conversionRule,
                              String reference, PaymentStatus status, String stripeSessionId,
                              String stripePaymentIntentId, CorrectionView correction) {
    }

    // ---------------------------------------------------------------- patient views (TND only)

    public record PatientPaymentView(UUID id, PaymentMethod method, String amount, String currency, Instant paidAt,
                                     PaymentStatus status) {
    }

    public record PatientInvoiceListItem(UUID id, String number, InvoiceStatus status, PaymentState paymentState,
                                         LocalDate serviceDate, Instant issuedAt, String currency, String total,
                                         String balance, boolean paymentInProgress) {
    }

    public record PatientInvoiceView(UUID id, String number, InvoiceStatus status, PaymentState paymentState,
                                     LocalDate serviceDate, Instant issuedAt, String doctorName, String currency,
                                     String total, String paidTotal, String balance, List<LineView> lines,
                                     List<PatientPaymentView> payments, boolean onlinePaymentAvailable,
                                     OnlinePaymentUnavailableReason onlinePaymentUnavailableReason,
                                     @Schema(description = "An online attempt is not closed yet: being verified, or "
                                             + "abandoned by the patient. Not a proof of payment. After "
                                             + "?checkout=success show \"paiement en cours de vérification\"; "
                                             + "otherwise the payment can be resumed while onlinePaymentAvailable "
                                             + "is true") boolean paymentInProgress,
                                     Instant cancelledAt) {
    }

    public record CheckoutResponse(String checkoutUrl) {
    }
}
