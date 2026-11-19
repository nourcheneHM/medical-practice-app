package com.cabinet.billing.domain;

/** Billing value sets (approved plan §6-§9). Stored as their names; the database CHECKs list the same values. */
public final class BillingEnums {

    private BillingEnums() {
    }

    public enum InvoiceStatus {
        DRAFT, ISSUED, PAID, CANCELLED
    }

    /** Derived from the amounts, exposed in views ("partially paid" is not a status). */
    public enum PaymentState {
        UNPAID, PARTIALLY_PAID, PAID
    }

    public enum PaymentMethod {
        CASH, CHEQUE, CARD_TERMINAL, BANK_TRANSFER, STRIPE_CHECKOUT;

        public boolean isDesk() {
            return this != STRIPE_CHECKOUT;
        }
    }

    public enum PaymentStatus {
        VALID, CORRECTED
    }

    public enum InvoiceEventType {
        CREATED, LINES_REPLACED, ISSUED, CANCELLED, PAYMENT_RECORDED, PAYMENT_CORRECTED, PAID, REOPENED_BY_CORRECTION,
        CHECKOUT_CREATED, CHECKOUT_CLOSED, ALERT_RAISED, ALERT_RESOLVED
    }

    /** Checkout attempt (plan §9.3). Non-final: CREATING, OPEN, EXPIRING. */
    public enum AttemptStatus {
        CREATING, OPEN, EXPIRING, COMPLETED, EXPIRED, FAILED;

        public boolean isFinal() {
            return this == COMPLETED || this == EXPIRED || this == FAILED;
        }
    }

    public enum ClosedBy {
        STRIPE_EXPIRE, STRIPE_RETRIEVE, STRIPE_LIST, WEBHOOK, ALL_SENDS_REJECTED
    }

    public enum AlertType {
        AMOUNT_MISMATCH, CURRENCY_MISMATCH, INVOICE_MISMATCH, LATE_PAYMENT, UNKNOWN_SESSION, REJECTED_INVALID,
        REJECTED_LIVE_MODE, WEBHOOK_MISSING
    }

    public enum WebhookOutcome {
        CREDITED, NOT_CREDITED_MISMATCH, NOT_CREDITED_LATE, PROCESSED, IGNORED, REJECTED_LIVE_MODE, REJECTED_INVALID,
        UNKNOWN_SESSION
    }

    /** Why online payment is not offered (patient view, 409 ONLINE_PAYMENT_NOT_AVAILABLE). */
    public enum OnlinePaymentUnavailableReason {
        BELOW_MINIMUM, NOT_CENT_EXACT, PAYMENT_UNDER_REVIEW
    }

    public enum ExportType {
        INVOICES, PAYMENTS
    }
}
