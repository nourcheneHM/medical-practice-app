package com.cabinet.billing.pdf;

import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.LineRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.common.pdf.PdfPage;
import com.cabinet.settings.stamp.PracticeStampService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Invoice and receipt PDFs (approved plan §10), Apache PDFBox 3. French, TND only (no USD on any PDF), no medical data,
 * no invented legal or tax wording: the practice's own tax identifier and footer are printed as entered (§13).
 * The invoice PDF is generated from the immutable issue-time snapshot and lines only, with a fixed document id, so it is
 * the same every time and does not change when payments are recorded. Layout, fonts and stamp: {@link PdfPage}.
 */
@Service
public class BillingPdfService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final PDType1Font REGULAR = PdfPage.REGULAR;
    private static final PDType1Font BOLD = PdfPage.BOLD;

    @Autowired
    private ZoneId zone;
    @Autowired
    private PracticeStampService stamps;

    /** Live practice and patient details used for a draft preview (drafts have no snapshot yet). */
    public record DraftHeader(String patientName, String patientFileNumber, String doctorName, String practiceName,
                              String practiceAddress, String practicePhone, String practiceTaxId,
                              String invoiceFooter) {
    }

    public byte[] invoice(InvoiceRow inv, List<LineRow> lines, DraftHeader draft) {
        boolean isDraft = draft != null;
        PdfPage page = new PdfPage();
        page.practiceHeader(isDraft ? draft.practiceName() : inv.practiceName(),
                isDraft ? draft.practiceAddress() : inv.practiceAddress(),
                isDraft ? draft.practicePhone() : inv.practicePhone(),
                isDraft ? draft.practiceTaxId() : inv.practiceTaxId());
        page.gap(18);
        page.line(isDraft ? "FACTURE (BROUILLON)" : "FACTURE N° " + inv.number(), BOLD, 16);
        page.gap(6);
        if (!isDraft) {
            page.line("Date d'émission : " + date(inv.issuedAt()), REGULAR, 10);
        }
        page.line("Date du service : " + DATE.format(inv.serviceDate()), REGULAR, 10);
        page.line("Patient : " + (isDraft ? draft.patientName() : inv.patientName()) + " (dossier "
                + (isDraft ? draft.patientFileNumber() : inv.patientFileNumber()) + ")", REGULAR, 10);
        page.line("Médecin : " + (isDraft ? draft.doctorName() : inv.doctorName()), REGULAR, 10);
        page.gap(14);
        page.columns(BOLD, 10, "Désignation", "Qté", "Prix unitaire", "Total");
        page.rule();
        for (LineRow l : lines) {
            page.columns(REGULAR, 10, l.label(), String.valueOf(l.quantity()), Money.displayTnd(l.unitPrice()),
                    Money.displayTnd(l.lineTotal()));
        }
        page.rule();
        page.columns(BOLD, 11, "Total", "", "", Money.displayTnd(inv.total()));
        String footer = isDraft ? draft.invoiceFooter() : inv.invoiceFooter();
        if (footer != null && !footer.isBlank()) {
            page.gap(24);
            for (String text : footer.split("\\R")) {
                page.wrapped(text, REGULAR, 9);
            }
        }
        boolean cancelled = !isDraft && inv.status() == InvoiceStatus.CANCELLED;
        if (cancelled) {
            page.gap(14);
            page.line("Facture annulée le " + date(inv.cancelledAt()), BOLD, 11);
        }
        // OBS-30: after all the content, so the stamp is on the last page and covers nothing; before the watermark,
        // so a page the stamp opens is watermarked too. The version frozen at issue; never on a draft.
        if (!isDraft) {
            stampOf(inv.stampId()).ifPresent(page::stamp);
        }
        if (isDraft) {
            page.watermark("BROUILLON");
        } else if (cancelled) {
            page.watermark("ANNULÉE");
        }
        // payments never change the invoice PDF (ISSUED and PAID give the same bytes); cancellation adds its mark
        return page.save(isDraft ? "draft-" + inv.id()
                : inv.id() + (inv.status() == InvoiceStatus.CANCELLED ? "-cancelled" : ""));
    }

    public byte[] receipt(PaymentRow p, InvoiceRow inv) {
        PdfPage page = new PdfPage();
        page.practiceHeader(inv.practiceName(), inv.practiceAddress(), inv.practicePhone(), inv.practiceTaxId());
        page.gap(18);
        page.line("REÇU DE PAIEMENT", BOLD, 16);
        page.gap(6);
        page.line("Facture N° " + inv.number() + " du " + date(inv.issuedAt()), REGULAR, 10);
        page.line("Patient : " + inv.patientName() + " (dossier " + inv.patientFileNumber() + ")", REGULAR, 10);
        page.gap(10);
        page.line("Date du paiement : " + DATE_TIME.format(p.paidAt().atZone(zone)), REGULAR, 10);
        page.line("Mode de paiement : " + methodLabel(p.method()), REGULAR, 10);
        if (p.reference() != null) {
            page.line("Référence : " + p.reference(), REGULAR, 10);
        }
        page.line("Montant : " + Money.displayTnd(p.amount()), BOLD, 11);
        page.line("Reste à payer après ce paiement : " + Money.displayTnd(p.balanceAfter()), REGULAR, 10);
        if (p.corrected()) {
            page.gap(10);
            page.line("Paiement corrigé le " + date(p.correctedAt()) + " : ce paiement n'est plus pris en compte.",
                    BOLD, 10);
        }
        stampOf(p.stampId()).ifPresent(page::stamp);   // OBS-30: the version active when the payment was recorded
        return page.save("receipt-" + p.id() + (p.corrected() ? "-corrected" : ""));
    }

    /** The stamp a document printed (NULL for documents created before OBS-30 or without an active stamp). */
    private Optional<byte[]> stampOf(UUID stampId) {
        return stampId == null ? Optional.empty() : stamps.content(stampId);
    }

    static String methodLabel(PaymentMethod method) {
        return switch (method) {
            case CASH -> "Espèces";
            case CHEQUE -> "Chèque";
            case CARD_TERMINAL -> "Carte bancaire (terminal du cabinet)";
            case BANK_TRANSFER -> "Virement bancaire";
            case STRIPE_CHECKOUT -> "Paiement en ligne par carte";
        };
    }

    private String date(Instant instant) {
        return instant == null ? "" : DATE.format(instant.atZone(zone).toLocalDate());
    }

    static String date(LocalDate date) {
        return DATE.format(date);
    }
}
