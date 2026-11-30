package com.cabinet.billing.domain;

import com.cabinet.billing.domain.BillingEnums.AlertType;
import com.cabinet.billing.domain.BillingEnums.AttemptStatus;
import com.cabinet.billing.domain.BillingEnums.ClosedBy;
import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingEnums.PaymentState;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Rows of the billing tables, read with plain SQL (billing transactions lock rows explicitly in the global order of
 * plan §17, which is clearer with SQL than with entity state). Amounts are millimes (TND) or cents (USD).
 */
public final class BillingRows {

    private BillingRows() {
    }

    public record InvoiceRow(UUID id, UUID patientId, UUID appointmentId, UUID doctorId, LocalDate serviceDate,
                             String currency, InvoiceStatus status, String number, Instant issuedAt, long total,
                             long paidTotal, boolean alertFlag, Instant cancelledAt, UUID cancelledBy,
                             String cancelReason, String patientName, String patientFileNumber, String doctorName,
                             String practiceName, String practiceAddress, String practicePhone, String practiceTaxId,
                             String invoiceFooter, Instant createdAt, UUID createdBy, Instant updatedAt,
                             UUID stampId) {

        public long balance() {
            return total - paidTotal;
        }

        public boolean wasIssued() {
            return number != null;
        }

        public PaymentState paymentState() {
            if (paidTotal == 0) {
                return status == InvoiceStatus.PAID ? PaymentState.PAID : PaymentState.UNPAID;
            }
            return paidTotal >= total ? PaymentState.PAID : PaymentState.PARTIALLY_PAID;
        }
    }

    public record LineRow(UUID id, int position, UUID itemId, String label, int quantity, long unitPrice,
                          long lineTotal) {
    }

    /** A payment with its correction, if any (corrected payments do not count in {@code paid_total}). */
    public record PaymentRow(UUID id, UUID invoiceId, PaymentMethod method, long amount, Instant paidAt,
                             String reference, long balanceAfter, UUID recordedBy, UUID clientRequestId,
                             Long providerAmount, String providerCurrency, String conversionRule,
                             String stripeSessionId, String stripePaymentIntentId, UUID checkoutAttemptId,
                             Instant createdAt, UUID correctionId, Instant correctedAt, UUID correctedBy,
                             String correctionReason, UUID stampId) {

        public boolean corrected() {
            return correctionId != null;
        }
    }

    public record AttemptRow(UUID id, UUID invoiceId, AttemptStatus status, long expectedAmount,
                             long expectedProviderAmount, Instant createdAt, Instant sendDeadline, Instant expiresAt,
                             int sendsStarted, int sendsAnswered, boolean allAnswersRejected, String lastSendOutcome,
                             String stripeSessionId, Instant stripeCreatedAt, String checkoutUrl, boolean credited,
                             ClosedBy closedBy, Instant updatedAt) {
    }

    public record AlertRow(UUID id, AlertType type, UUID invoiceId, UUID attemptId, String eventId, Instant createdAt,
                           UUID resolvedBy, Instant resolvedAt, String resolutionNote) {

        public boolean resolved() {
            return resolvedAt != null;
        }
    }
}
