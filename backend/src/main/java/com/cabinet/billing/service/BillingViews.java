package com.cabinet.billing.service;

import com.cabinet.billing.api.BillingDtos.AlertView;
import com.cabinet.billing.api.BillingDtos.AttemptView;
import com.cabinet.billing.api.BillingDtos.CorrectionView;
import com.cabinet.billing.api.BillingDtos.LineView;
import com.cabinet.billing.api.BillingDtos.PatientPaymentView;
import com.cabinet.billing.api.BillingDtos.PaymentView;
import com.cabinet.billing.domain.BillingEnums.PaymentStatus;
import com.cabinet.billing.domain.BillingRows.AlertRow;
import com.cabinet.billing.domain.BillingRows.AttemptRow;
import com.cabinet.billing.domain.BillingRows.LineRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;

/** Row-to-view mapping shared by the billing services. */
final class BillingViews {

    private BillingViews() {
    }

    static LineView line(LineRow l) {
        return new LineView(l.id(), l.position(), l.itemId(), l.label(), l.quantity(), Money.formatTnd(l.unitPrice()),
                Money.formatTnd(l.lineTotal()));
    }

    static PaymentStatus status(PaymentRow p) {
        return p.corrected() ? PaymentStatus.CORRECTED : PaymentStatus.VALID;
    }

    static CorrectionView correction(PaymentRow p) {
        return p.corrected() ? new CorrectionView(p.correctionId(), p.correctedAt(), p.correctedBy(),
                p.correctionReason()) : null;
    }

    static PaymentView payment(PaymentRow p) {
        return new PaymentView(p.id(), p.method(), Money.formatTnd(p.amount()), Money.TND, p.paidAt(), p.reference(),
                Money.formatTnd(p.balanceAfter()), status(p),
                p.providerAmount() == null ? null : Money.formatUsd(p.providerAmount()), p.providerCurrency(),
                p.conversionRule(), p.stripeSessionId(), p.stripePaymentIntentId(), correction(p));
    }

    /** Patients see TND only (no USD amount, no Stripe identifiers). */
    static PatientPaymentView patientPayment(PaymentRow p) {
        return new PatientPaymentView(p.id(), p.method(), Money.formatTnd(p.amount()), Money.TND, p.paidAt(),
                status(p));
    }

    static AttemptView attempt(AttemptRow a) {
        return new AttemptView(a.id(), a.status(), Money.formatTnd(a.expectedAmount()),
                Money.formatUsd(a.expectedProviderAmount()), a.createdAt(), a.expiresAt(), a.closedBy(), a.credited(),
                a.stripeSessionId());
    }

    static AlertView alert(AlertRow a, String invoiceNumber, String fileNumber, AttemptRow attempt) {
        return new AlertView(a.id(), a.type(), a.invoiceId(), invoiceNumber, fileNumber, a.attemptId(), a.eventId(),
                attempt == null ? null : attempt.stripeSessionId(),
                attempt == null ? null : Money.formatTnd(attempt.expectedAmount()),
                attempt == null ? null : Money.formatUsd(attempt.expectedProviderAmount()), a.createdAt(),
                a.resolvedAt(), a.resolvedBy(), a.resolutionNote());
    }
}
