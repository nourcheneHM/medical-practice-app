package com.cabinet.billing;

import static com.cabinet.support.StampImages.png;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.FakeStripe;
import com.cabinet.support.PdfInspector;
import com.cabinet.support.PdfInspector.DrawnImage;
import com.cabinet.support.PdfInspector.Glyph;
import com.cabinet.support.PdfInspector.Layout;
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;

/**
 * OBS-30: the stamp on issued invoices and receipts, whoever downloads them (D1, D2, D6, D8; safeguard 3: proportions
 * kept, inside the margins, never over the document's text). The stamp is practice-wide state, so each test leaves
 * none active.
 */
class StampOnDocumentsIT extends BillingTestSupport {

    private static final float MARGIN = 50;
    private static final float MAX_W = 45 / 25.4f * 72;
    private static final float MAX_H = 30 / 25.4f * 72;

    @AfterEach
    void noActiveStampLeft() {
        UUID adminId = jdbc.queryForObject("SELECT id FROM users WHERE role = 'ADMIN' ORDER BY created_at LIMIT 1", UUID.class);
        jdbc.update("UPDATE practice_stamp SET retired_at = greatest(now(), uploaded_at), retired_by = ? WHERE retired_at IS NULL",
                adminId);
    }

    private UUID uploadStamp(byte[] bytes) throws Exception {
        String body = mvc.perform(multipart(HttpMethod.PUT, "/api/v1/settings/stamp")
                        .file(new MockMultipartFile("file", "cachet.png", "image/png", bytes))
                        .header(HttpHeaders.AUTHORIZATION, admin))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private byte[] download(String url, String bearer) throws Exception {
        return mvc.perform(authed(get(url), bearer)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private byte[] invoicePdf(UUID invoiceId) throws Exception {
        return download("/api/v1/invoices/" + invoiceId + "/pdf", secretary);
    }

    private UUID payDesk(UUID invoiceId, String amount) throws Exception {
        String body = pay(invoiceId, "CASH", amount).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID stampOfInvoice(UUID invoiceId) {
        return jdbc.queryForObject("SELECT stamp_id FROM invoice WHERE id = ?", UUID.class, invoiceId);
    }

    private UUID stampOfPayment(UUID paymentId) {
        return jdbc.queryForObject("SELECT stamp_id FROM payment WHERE id = ?", UUID.class, paymentId);
    }

    /** Exactly one stamp, on the last page, proportions kept, within 45 × 30 mm and the margins, over no text. */
    private static DrawnImage checkStamp(Layout layout, int pixelWidth, int pixelHeight) {
        assertThat(layout.images()).hasSize(1);
        DrawnImage img = layout.images().getFirst();
        assertThat(img.page()).isEqualTo(layout.pages() - 1);
        assertThat(img.pw()).isEqualTo(pixelWidth);
        assertThat(img.ph()).isEqualTo(pixelHeight);
        assertThat(img.w() / img.h()).isCloseTo((float) pixelWidth / pixelHeight, within(0.01f));
        assertThat(img.w()).isLessThanOrEqualTo(MAX_W + 0.01f);
        assertThat(img.h()).isLessThanOrEqualTo(MAX_H + 0.01f);
        assertThat(img.x()).isGreaterThanOrEqualTo(MARGIN - 0.5f);
        assertThat(img.x() + img.w()).isLessThanOrEqualTo(PDRectangle.A4.getWidth() - MARGIN + 0.5f);
        assertThat(img.y()).isGreaterThanOrEqualTo(MARGIN - 0.5f);
        assertThat(img.y() + img.h()).isLessThanOrEqualTo(PDRectangle.A4.getHeight() - MARGIN + 0.5f);
        for (Glyph g : layout.glyphs()) {
            if (g.page() != img.page() || g.fontSize() > 20 || g.text().isBlank()) {
                continue;   // other pages, the diagonal watermark, spaces
            }
            boolean overlaps = g.right() > img.x() && g.x() < img.x() + img.w() && g.top() > img.y() && g.bottom() < img.y() + img.h();
            assertThat(overlaps).as("stamp covers '%s' at (%s, %s)", g.text(), g.x(), g.bottom()).isFalse();
        }
        return img;
    }

    private static String text(byte[] pdf) throws Exception {
        return InvoiceLifecycleIT.pdfText(pdf);
    }

    @Test
    void issuedInvoiceAndDeskReceiptCarryTheStampForSecretaryAndPatient() throws Exception {
        UUID stamp = uploadStamp(png(400, 200, true));
        Billed b = issued("40.000");
        assertThat(stampOfInvoice(b.invoiceId())).isEqualTo(stamp);

        byte[] bySecretary = invoicePdf(b.invoiceId());
        byte[] byPatient = download("/api/v1/patients/me/invoices/" + b.invoiceId() + "/pdf", b.patient());
        assertThat(byPatient).isEqualTo(bySecretary);
        assertThat(invoicePdf(b.invoiceId())).isEqualTo(bySecretary);   // same bytes on every download
        checkStamp(PdfInspector.inspect(bySecretary), 400, 200);
        assertThat(text(bySecretary)).contains("FACTURE N°").contains("40,000");

        UUID payment = payDesk(b.invoiceId(), "10.000");
        assertThat(stampOfPayment(payment)).isEqualTo(stamp);
        byte[] receipt = download("/api/v1/payments/" + payment + "/receipt", secretary);
        assertThat(download("/api/v1/patients/me/payments/" + payment + "/receipt", b.patient())).isEqualTo(receipt);
        checkStamp(PdfInspector.inspect(receipt), 400, 200);
        assertThat(text(receipt)).contains("REÇU DE PAIEMENT").contains("10,000");
    }

    @Test
    void onlinePaymentReceiptCarriesTheStamp() throws Exception {
        UUID stamp = uploadStamp(png(300, 150, false));
        Billed b = issued("50.000");
        checkout(b).andExpect(status().isOk());
        FakeStripe.Session s = stripe.session(sessionIdOf(lastAttempt(b.invoiceId())));
        assertThat(stripe.pay(s.id)).isTrue();
        webhook(completedEvent(stripe.session(s.id))).andExpect(status().isOk());
        UUID payment = jdbc.queryForObject("SELECT id FROM payment WHERE invoice_id = ? AND method = 'STRIPE_CHECKOUT'",
                UUID.class, b.invoiceId());
        assertThat(stampOfPayment(payment)).isEqualTo(stamp);
        byte[] receipt = download("/api/v1/patients/me/payments/" + payment + "/receipt", b.patient());
        checkStamp(PdfInspector.inspect(receipt), 300, 150);
        assertThat(text(receipt)).contains("Paiement en ligne");
    }

    @Test
    void draftsAndDocumentsWithoutAnActiveStampHaveNone() throws Exception {
        Billed none = issued("20.000");
        assertThat(stampOfInvoice(none.invoiceId())).isNull();
        assertThat(PdfInspector.inspect(invoicePdf(none.invoiceId())).images()).isEmpty();
        UUID payment = payDesk(none.invoiceId(), "5.000");
        assertThat(stampOfPayment(payment)).isNull();
        assertThat(PdfInspector.inspect(download("/api/v1/payments/" + payment + "/receipt", secretary)).images()).isEmpty();

        uploadStamp(png(200, 100, false));
        UUID draft = draft(completedAppointment(patientProfile()), "[" + line(item("Consultation", "30.000"), 1) + "]");
        assertThat(stampOfInvoice(draft)).isNull();
        byte[] draftPdf = invoicePdf(draft);
        assertThat(PdfInspector.inspect(draftPdf).images()).isEmpty();
        assertThat(text(draftPdf)).contains("BROUILLON");
        // a document issued before the stamp existed keeps none
        assertThat(PdfInspector.inspect(invoicePdf(none.invoiceId())).images()).isEmpty();
    }

    @Test
    void replacementAndRetirementNeverChangeIssuedDocuments() throws Exception {
        UUID first = uploadStamp(png(300, 100, false));
        Billed a = issued("40.000");
        UUID paymentA = payDesk(a.invoiceId(), "10.000");
        byte[] before = invoicePdf(a.invoiceId());

        UUID second = uploadStamp(png(200, 200, true));
        Billed b = issued("30.000");
        assertThat(stampOfInvoice(a.invoiceId())).isEqualTo(first);
        assertThat(stampOfInvoice(b.invoiceId())).isEqualTo(second);
        assertThat(invoicePdf(a.invoiceId())).isEqualTo(before);
        checkStamp(PdfInspector.inspect(invoicePdf(a.invoiceId())), 300, 100);
        checkStamp(PdfInspector.inspect(invoicePdf(b.invoiceId())), 200, 200);
        checkStamp(PdfInspector.inspect(download("/api/v1/payments/" + paymentA + "/receipt", secretary)), 300, 100);

        mvc.perform(authed(delete("/api/v1/settings/stamp"), admin)).andExpect(status().isNoContent());
        Billed c = issued("25.000");
        assertThat(stampOfInvoice(c.invoiceId())).isNull();
        assertThat(PdfInspector.inspect(invoicePdf(c.invoiceId())).images()).isEmpty();
        assertThat(invoicePdf(a.invoiceId())).isEqualTo(before);
        checkStamp(PdfInspector.inspect(invoicePdf(b.invoiceId())), 200, 200);
    }

    @Test
    void cancelledInvoiceKeepsItsStampAndItsWatermark() throws Exception {
        uploadStamp(png(240, 120, false));
        Billed b = issued("40.000");
        cancel(b.invoiceId()).andExpect(status().isOk());
        byte[] pdf = invoicePdf(b.invoiceId());
        checkStamp(PdfInspector.inspect(pdf), 240, 120);
        assertThat(text(pdf)).contains("ANNULÉE").contains("Facture annulée le");
    }

    @Test
    void theStampNeverCoversContentEvenWhenThePageIsAlmostFull() throws Exception {
        uploadStamp(png(200, 300, true));   // taller than wide: limited by the 30 mm height
        UUID item = item("Acte", "1.000");
        // The practice settings are shared by all tests: run with a long footer (which may itself spill onto a new page,
        // the stamp must then follow it), then without one, and put the original settings back.
        String original = mvc.perform(authed(get("/api/v1/settings"), admin)).andReturn().getResponse().getContentAsString();
        try {
            for (String footer : List.of("Pied de page ligne 1\nligne 2\nligne 3\nligne 4\nligne 5\nligne 6", "")) {
                saveSettings(original, footer);
                List<Integer> pagesSeen = new ArrayList<>();
                for (int lines : List.of(24, 28, 32, 36, 40, 44)) {
                    StringBuilder json = new StringBuilder("[");
                    for (int i = 0; i < lines; i++) {
                        json.append(i == 0 ? "" : ",").append(line(item, 1));
                    }
                    UUID invoice = draft(completedAppointment(patientProfile()), json.append("]").toString());
                    issue(invoice).andExpect(status().isOk());
                    Layout layout = PdfInspector.inspect(invoicePdf(invoice));
                    DrawnImage img = checkStamp(layout, 200, 300);
                    assertThat(img.h()).isCloseTo(MAX_H, within(0.01f));
                    if (!footer.isEmpty()) {
                        assertThat(text(invoicePdf(invoice))).contains("ligne 6");
                    }
                    pagesSeen.add(layout.pages());
                }
                // at least one of these lengths pushed the stamp to a new page, and it still covered nothing
                assertThat(pagesSeen).as("footer '%s'", footer).contains(1, 2);
            }
        } finally {
            mvc.perform(authed(put("/api/v1/settings"), admin).contentType(MediaType.APPLICATION_JSON).content(original))
                    .andExpect(status().isOk());
        }
    }

    private void saveSettings(String originalJson, String footer) throws Exception {
        String body = originalJson.replaceAll("\"invoiceFooter\"\\s*:\\s*(null|\"(\\\\.|[^\"\\\\])*\")",
                "\"invoiceFooter\":" + (footer.isEmpty() ? "null" : "\"" + footer.replace("\n", "\\n") + "\""));
        mvc.perform(authed(put("/api/v1/settings"), admin).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }
}
