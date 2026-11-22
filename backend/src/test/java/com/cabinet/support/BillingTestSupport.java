package com.cabinet.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.cabinet.billing.service.CheckoutSweepJob;
import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.user.domain.UserAccount;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Fixtures for the Phase 6 tests: completed appointments, price list items, invoices through the API, the Stripe
 * double, signed webhook deliveries and the sweep.
 */
public abstract class BillingTestSupport extends SchedulingTestSupport {

    /** Same fake secret as application-test.yml. */
    protected static final String WEBHOOK_SECRET = "whsec_test_fake_secret_for_automated_tests";
    private static final AtomicInteger DAYS_BACK = new AtomicInteger(10);

    @Autowired
    protected FakeStripe stripe;
    @Autowired
    protected CheckoutSweepJob sweepJob;

    protected String secretary;
    protected String admin;

    @BeforeEach
    void setUpBilling() {
        stripe.reset();
        secretary = bearer(activeUser(Role.SECRETARY));
        admin = bearer(activeUser(Role.ADMIN));
    }

    /** Runs the sweep once (the periodic run is disabled in tests). */
    protected void sweep() {
        sweepJob.runOnce();
    }

    // ---------------------------------------------------------------- fixtures

    /** A completed (TERMINE) appointment in the past, inserted directly (as the scheduling flow would end). */
    protected UUID completedAppointment(Patient patient) {
        UserAccount doctor = doctor();
        Instant start = Instant.now().minus(Duration.ofDays(DAYS_BACK.incrementAndGet() % 300 + 1))
                .truncatedTo(java.time.temporal.ChronoUnit.HOURS);
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO appointment (id, doctor_id, patient_id, start_at, end_at, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'TERMINE', now(), now())
                """, id, doctor.getId(), patient.getId(), Timestamp.from(start),
                Timestamp.from(start.plus(Duration.ofMinutes(30))));
        return id;
    }

    protected UUID appointmentWithStatus(Patient patient, String status) {
        UUID id = completedAppointment(patient);
        jdbc.update("UPDATE appointment SET status = ? WHERE id = ?", status, id);
        return id;
    }

    /** A price list item at {@code price} TND (e.g. "120.000"). */
    protected UUID item(String label, String price) throws Exception {
        MvcResult r = mvc.perform(json(authed(post("/api/v1/billing/items"), admin),
                Json.of("label", label, "unitPrice", price))).andReturn();
        if (r.getResponse().getStatus() != 201) {
            throw new AssertionError("item: " + r.getResponse().getContentAsString());
        }
        return UUID.fromString(read(r, "$.id"));
    }

    protected ResultActions createDraft(UUID appointmentId, String linesJson) throws Exception {
        return mvc.perform(authed(post("/api/v1/invoices"), secretary).contentType(MediaType.APPLICATION_JSON)
                .content("{\"appointmentId\":\"" + appointmentId + "\",\"lines\":" + linesJson + "}"));
    }

    protected static String line(UUID itemId, int quantity) {
        return "{\"itemId\":\"" + itemId + "\",\"quantity\":" + quantity + "}";
    }

    protected static String line(UUID itemId, int quantity, String unitPrice) {
        return "{\"itemId\":\"" + itemId + "\",\"quantity\":" + quantity + ",\"unitPrice\":\"" + unitPrice + "\"}";
    }

    protected UUID draft(UUID appointmentId, String linesJson) throws Exception {
        MvcResult r = createDraft(appointmentId, linesJson).andReturn();
        if (r.getResponse().getStatus() != 201) {
            throw new AssertionError("draft: " + r.getResponse().getContentAsString());
        }
        return UUID.fromString(read(r, "$.id"));
    }

    protected ResultActions issue(UUID invoiceId) throws Exception {
        return mvc.perform(authed(post("/api/v1/invoices/" + invoiceId + "/issue"), secretary));
    }

    /** An issued invoice for a linked patient account, with one line at {@code amount} TND. */
    protected record Billed(UUID invoiceId, UserAccount patientAccount, String patient, Patient profile) {
    }

    protected Billed issued(String amount) throws Exception {
        UserAccount account = linkedPatient();
        Patient profile = profileOf(account);
        UUID invoiceId = draft(completedAppointment(profile), "[" + line(item("Consultation", amount), 1) + "]");
        MvcResult r = issue(invoiceId).andReturn();
        if (r.getResponse().getStatus() != 200) {
            throw new AssertionError("issue: " + r.getResponse().getContentAsString());
        }
        return new Billed(invoiceId, account, bearer(account), profile);
    }

    protected ResultActions pay(UUID invoiceId, String method, String amount) throws Exception {
        return pay(invoiceId, UUID.randomUUID().toString(), method, amount, null);
    }

    protected ResultActions pay(UUID invoiceId, String key, String method, String amount, String reference)
            throws Exception {
        return mvc.perform(json(authed(post("/api/v1/invoices/" + invoiceId + "/payments"), secretary)
                .header("Idempotency-Key", key), Json.of("method", method, "amount", amount, "reference", reference)));
    }

    protected ResultActions cancel(UUID invoiceId) throws Exception {
        return mvc.perform(json(authed(post("/api/v1/invoices/" + invoiceId + "/cancel"), secretary),
                Json.of("reason", "Erreur de saisie")));
    }

    protected ResultActions checkout(Billed b) throws Exception {
        return mvc.perform(authed(post("/api/v1/patients/me/invoices/" + b.invoiceId() + "/checkout"), b.patient()));
    }

    protected ResultActions patientView(Billed b) throws Exception {
        return mvc.perform(authed(get("/api/v1/patients/me/invoices/" + b.invoiceId()), b.patient()));
    }

    protected String invoiceStatus(UUID invoiceId) {
        return jdbc.queryForObject("SELECT status FROM invoice WHERE id = ?", String.class, invoiceId);
    }

    protected long paidTotal(UUID invoiceId) {
        return jdbc.queryForObject("SELECT paid_total FROM invoice WHERE id = ?", Long.class, invoiceId);
    }

    protected int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** The invoice's attempts, oldest first: id, status. */
    protected UUID lastAttempt(UUID invoiceId) {
        return jdbc.queryForObject("SELECT id FROM stripe_checkout_session WHERE invoice_id = ? "
                + "ORDER BY created_at DESC, id DESC LIMIT 1", UUID.class, invoiceId);
    }

    protected String attemptStatus(UUID attemptId) {
        return jdbc.queryForObject("SELECT status FROM stripe_checkout_session WHERE id = ?", String.class, attemptId);
    }

    protected String sessionIdOf(UUID attemptId) {
        return jdbc.queryForObject("SELECT stripe_session_id FROM stripe_checkout_session WHERE id = ?", String.class,
                attemptId);
    }

    // ---------------------------------------------------------------- webhooks

    /** The Stripe event JSON for a session as Stripe would send it (fields can be overridden for mismatch tests). */
    protected String event(String eventId, String type, FakeStripe.Session s, Instant created, String status,
                           String paymentStatus, long amount, String currency, String clientReferenceId,
                           String metadataInvoiceId) {
        return """
                {"id":"%s","object":"event","type":"%s","livemode":false,"created":%d,
                 "data":{"object":{"id":"%s","object":"checkout.session","status":"%s","payment_status":"%s",
                 "amount_total":%d,"currency":"%s","client_reference_id":"%s","expires_at":%d,
                 "payment_intent":%s,
                 "metadata":{"invoice_id":"%s","local_session_id":"%s"}}}}
                """.formatted(eventId, type, created.getEpochSecond(), s.id, status, paymentStatus, amount, currency,
                clientReferenceId, s.expiresAt.getEpochSecond(),
                s.paymentIntent() == null ? "null" : "\"" + s.paymentIntent() + "\"", metadataInvoiceId,
                s.metadata.get("local_session_id"));
    }

    protected String completedEvent(FakeStripe.Session s) {
        return event("evt_" + UUID.randomUUID(), "checkout.session.completed", s, clock.instant(), "complete", "paid",
                s.amount, "usd", s.clientReferenceId, s.metadata.get("invoice_id"));
    }

    protected String expiredEvent(FakeStripe.Session s) {
        return event("evt_" + UUID.randomUUID(), "checkout.session.expired", s, clock.instant(), "expired", "unpaid",
                s.amount, "usd", s.clientReferenceId, s.metadata.get("invoice_id"));
    }

    protected ResultActions webhook(String payload) throws Exception {
        return webhook(payload, signature(payload, Instant.now().getEpochSecond(), WEBHOOK_SECRET));
    }

    protected ResultActions webhook(String payload, String signatureHeader) throws Exception {
        var request = post("/api/v1/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
                .content(payload.getBytes(StandardCharsets.UTF_8));
        if (signatureHeader != null) {
            request.header("Stripe-Signature", signatureHeader);
        }
        return mvc.perform(request);
    }

    protected static String signature(String payload, long timestamp, String secret) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] sig = mac.doFinal((timestamp + "." + payload).getBytes(StandardCharsets.UTF_8));
        return "t=" + timestamp + ",v1=" + HexFormat.of().formatHex(sig);
    }
}
