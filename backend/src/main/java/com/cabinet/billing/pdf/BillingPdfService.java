package com.cabinet.billing.pdf;

import com.cabinet.billing.domain.BillingEnums.InvoiceStatus;
import com.cabinet.billing.domain.BillingEnums.PaymentMethod;
import com.cabinet.billing.domain.BillingRows.InvoiceRow;
import com.cabinet.billing.domain.BillingRows.LineRow;
import com.cabinet.billing.domain.BillingRows.PaymentRow;
import com.cabinet.billing.domain.Money;
import com.cabinet.settings.stamp.PracticeStampService;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSString;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.util.Matrix;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Invoice and receipt PDFs (approved plan §10), Apache PDFBox 3. French, TND only (no USD on any PDF), no medical data,
 * no invented legal or tax wording: the practice's own tax identifier and footer are printed as entered (§13).
 * The invoice PDF is generated from the immutable issue-time snapshot and lines only, with a fixed document id, so it is
 * the same every time and does not change when payments are recorded. Standard PDF fonts (WinAnsi) are used; a
 * character they cannot draw is replaced by '?'.
 */
@Service
public class BillingPdfService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final float MARGIN = 50;
    private static final PDType1Font REGULAR = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
    private static final PDType1Font BOLD = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);

    @Autowired
    private ZoneId zone;
    @Autowired
    private PracticeStampService stamps;

    /** OBS-30 D8: the stamp fits in 45 mm × 30 mm (points), proportions kept. */
    static final float STAMP_MAX_WIDTH = 45 / 25.4f * 72;
    static final float STAMP_MAX_HEIGHT = 30 / 25.4f * 72;
    static final float STAMP_GAP = 16;

    /** Live practice and patient details used for a draft preview (drafts have no snapshot yet). */
    public record DraftHeader(String patientName, String patientFileNumber, String doctorName, String practiceName,
                              String practiceAddress, String practicePhone, String practiceTaxId,
                              String invoiceFooter) {
    }

    public byte[] invoice(InvoiceRow inv, List<LineRow> lines, DraftHeader draft) {
        boolean isDraft = draft != null;
        Page page = new Page();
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
        Page page = new Page();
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

    /** Text the standard fonts can draw (WinAnsi); anything else becomes '?'. */
    static String safe(String text, PDType1Font font) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(cp -> {
            String c = Character.isISOControl(cp) ? " " : new String(Character.toChars(cp));
            try {
                font.encode(c);
                out.append(c);
            } catch (IOException | IllegalArgumentException e) {
                out.append('?');
            }
        });
        return out.toString();
    }

    /** A simple top-down writer on A4 pages. */
    private static final class Page {

        private final PDDocument doc = new PDDocument();
        private final List<PDPage> pages = new ArrayList<>();
        private PDPageContentStream content;
        private float y;

        Page() {
            newPage();
        }

        private void newPage() {
            try {
                if (content != null) {
                    content.close();
                }
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                pages.add(page);
                content = new PDPageContentStream(doc, page);
                y = PDRectangle.A4.getHeight() - MARGIN;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void practiceHeader(String name, String address, String phone, String taxId) {
            line(name == null || name.isBlank() ? "Cabinet médical" : name, BOLD, 14);
            if (address != null && !address.isBlank()) {
                for (String text : address.split("\\R")) {
                    wrapped(text, REGULAR, 10);
                }
            }
            if (phone != null && !phone.isBlank()) {
                line("Tél. : " + phone, REGULAR, 10);
            }
            if (taxId != null && !taxId.isBlank()) {
                line("Identifiant fiscal : " + taxId, REGULAR, 10);
            }
        }

        void gap(float points) {
            y -= points;
        }

        void line(String text, PDType1Font font, float size) {
            ensure(size + 4);
            write(MARGIN, y, safe(text, font), font, size);
            y -= size + 4;
        }

        void wrapped(String text, PDType1Font font, float size) {
            float width = PDRectangle.A4.getWidth() - 2 * MARGIN;
            StringBuilder current = new StringBuilder();
            for (String word : safe(text, font).split(" ")) {
                String candidate = current.isEmpty() ? word : current + " " + word;
                if (textWidth(candidate, font, size) > width && !current.isEmpty()) {
                    line(current.toString(), font, size);
                    current = new StringBuilder(word);
                } else {
                    current = new StringBuilder(candidate);
                }
            }
            line(current.toString(), font, size);
        }

        /** Designation, quantity, unit price, total (amounts right-aligned). */
        void columns(PDType1Font font, float size, String label, String qty, String unit, String total) {
            ensure(size + 6);
            float right = PDRectangle.A4.getWidth() - MARGIN;
            String l = safe(label, font);
            while (textWidth(l, font, size) > 270 && l.length() > 4) {
                l = l.substring(0, l.length() - 4) + "...";
            }
            write(MARGIN, y, l, font, size);
            write(340 - textWidth(qty, font, size), y, qty, font, size);
            write(450 - textWidth(unit, font, size), y, unit, font, size);
            write(right - textWidth(total, font, size), y, total, font, size);
            y -= size + 6;
        }

        void rule() {
            ensure(6);
            try {
                content.moveTo(MARGIN, y + 2);
                content.lineTo(PDRectangle.A4.getWidth() - MARGIN, y + 2);
                content.stroke();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            y -= 6;
        }

        /**
         * The practice stamp (OBS-30 D8, safeguard 3): right-aligned in the text flow, below everything written so
         * far, so it can never cover document content; a new page is started when the rest of the page is too short.
         * Scaled to fit 45 × 30 mm with its proportions unchanged.
         */
        void stamp(byte[] png) {
            try {
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
                if (image == null) {
                    return;   // never stored by the service; a document is still produced without it
                }
                float scale = Math.min(STAMP_MAX_WIDTH / image.getWidth(), STAMP_MAX_HEIGHT / image.getHeight());
                float width = image.getWidth() * scale;
                float height = image.getHeight() * scale;
                ensure(STAMP_GAP + height);
                float x = PDRectangle.A4.getWidth() - MARGIN - width;
                float bottom = y - STAMP_GAP - height;
                PDImageXObject xobject = LosslessFactory.createFromImage(doc, image);
                content.drawImage(xobject, x, bottom, width, height);
                y = bottom - 4;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        void watermark(String text) {
            try {
                for (PDPage page : pages) {
                    try (PDPageContentStream mark = new PDPageContentStream(doc, page,
                            PDPageContentStream.AppendMode.APPEND, true)) {
                        mark.setNonStrokingColor(0.85f, 0.85f, 0.85f);
                        mark.beginText();
                        mark.setFont(BOLD, 80);
                        mark.setTextMatrix(Matrix.getRotateInstance(Math.toRadians(35), 140, 260));
                        mark.showText(safe(text, BOLD));
                        mark.endText();
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private void ensure(float needed) {
            if (y - needed < MARGIN) {
                newPage();
            }
        }

        private void write(float x, float atY, String text, PDType1Font font, float size) {
            try {
                content.beginText();
                content.setFont(font, size);
                content.newLineAtOffset(x, atY);
                content.showText(text);
                content.endText();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private static float textWidth(String text, PDType1Font font, float size) {
            try {
                return font.getStringWidth(text) / 1000 * size;
            } catch (IOException | IllegalArgumentException e) {
                return text.length() * size * 0.5f;
            }
        }

        /** Saves with a document id derived from {@code seed}, so the same content gives the same bytes. */
        byte[] save(String seed) {
            try {
                content.close();
                COSString id = new COSString(seed.getBytes(StandardCharsets.UTF_8));
                COSArray ids = new COSArray();
                ids.add(id);
                ids.add(id);
                doc.getDocument().getTrailer().setItem(COSName.ID, ids);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                doc.save(out);
                doc.close();
                return out.toByteArray();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
