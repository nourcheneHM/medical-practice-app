package com.cabinet.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.BillingTestSupport;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Billing permissions (approved plan §4, §13, §16): every endpoint × role. Invoice access for secretaries (and each
 * patient for their own); admins get the metadata-only administration; doctors get nothing.
 */
class BillingPermissionsIT extends BillingTestSupport {

    private record Endpoint(String name, MockHttpServletRequestBuilder request) {
    }

    private List<Endpoint> staffEndpoints(UUID invoiceId, UUID paymentId, UUID itemId) {
        String today = LocalDate.now().toString();
        return List.of(
                new Endpoint("items read", get("/api/v1/billing/items")),
                new Endpoint("items create", post("/api/v1/billing/items").contentType(MediaType.APPLICATION_JSON)
                        .content(Json.of("label", "X", "unitPrice", "1.000"))),
                new Endpoint("items update", put("/api/v1/billing/items/" + itemId)
                        .contentType(MediaType.APPLICATION_JSON).content(Json.of("label", "X", "unitPrice", "1.000"))),
                new Endpoint("invoice list", get("/api/v1/invoices")),
                new Endpoint("invoice detail", get("/api/v1/invoices/" + invoiceId)),
                new Endpoint("invoice pdf", get("/api/v1/invoices/" + invoiceId + "/pdf")),
                new Endpoint("receipt", get("/api/v1/payments/" + paymentId + "/receipt")),
                new Endpoint("invoice create", post("/api/v1/invoices").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"appointmentId\":\"" + UUID.randomUUID() + "\",\"lines\":[]}")),
                new Endpoint("desk payment", post("/api/v1/invoices/" + invoiceId + "/payments")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(Json.of("method", "CASH", "amount", "200.000"))),
                new Endpoint("ledger", get("/api/v1/billing/payments")),
                new Endpoint("correction", post("/api/v1/payments/" + UUID.randomUUID() + "/corrections")
                        .contentType(MediaType.APPLICATION_JSON).content(Json.of("reason", "x"))),
                new Endpoint("alerts", get("/api/v1/billing/alerts")),
                new Endpoint("resolve", post("/api/v1/billing/alerts/" + UUID.randomUUID() + "/resolve")
                        .contentType(MediaType.APPLICATION_JSON).content(Json.of("note", "x"))),
                new Endpoint("export", get("/api/v1/billing/export?type=PAYMENTS&from=" + today + "&to=" + today)));
    }

    /** Which roles pass authorization (403 for the others) for each staff endpoint. */
    private static final Map<String, List<Role>> ALLOWED = new LinkedHashMap<>();

    static {
        ALLOWED.put("items read", List.of(Role.SECRETARY, Role.ADMIN));
        ALLOWED.put("items create", List.of(Role.ADMIN));
        ALLOWED.put("items update", List.of(Role.ADMIN));
        ALLOWED.put("invoice list", List.of(Role.SECRETARY));
        ALLOWED.put("invoice detail", List.of(Role.SECRETARY));
        ALLOWED.put("invoice pdf", List.of(Role.SECRETARY));
        ALLOWED.put("receipt", List.of(Role.SECRETARY));
        ALLOWED.put("invoice create", List.of(Role.SECRETARY));
        ALLOWED.put("desk payment", List.of(Role.SECRETARY));
        ALLOWED.put("ledger", List.of(Role.ADMIN));
        ALLOWED.put("correction", List.of(Role.ADMIN));
        ALLOWED.put("alerts", List.of(Role.SECRETARY, Role.ADMIN));
        ALLOWED.put("resolve", List.of(Role.ADMIN));
        ALLOWED.put("export", List.of(Role.SECRETARY, Role.ADMIN));
    }

    @Test
    void everyStaffEndpointByRole() throws Exception {
        Billed b = issued("100.000");
        UUID paymentId = UUID.fromString(read(pay(b.invoiceId(), "CASH", "10.000").andReturn(), "$.id"));
        UUID itemId = item("Acte", "5.000");
        Map<Role, String> bearers = Map.of(Role.SECRETARY, secretary, Role.ADMIN, admin,
                Role.DOCTOR, bearer(doctor()), Role.PATIENT, b.patient());
        for (Role role : Role.values()) {
            for (Endpoint e : staffEndpoints(b.invoiceId(), paymentId, itemId)) {
                MvcResult r = mvc.perform(authed(e.request(), bearers.get(role))).andReturn();
                int status = r.getResponse().getStatus();
                if (ALLOWED.get(e.name()).contains(role)) {
                    assertThat(status).as(role + " " + e.name()).isNotIn(401, 403);
                } else {
                    assertThat(status).as(role + " " + e.name()).isEqualTo(403);
                }
            }
        }
        // anonymous: 401
        mvc.perform(get("/api/v1/invoices")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/patients/me/invoices")).andExpect(status().isUnauthorized());
    }

    @Test
    void patientEndpointsArePatientOnlyAndPendingPatientsGet409() throws Exception {
        Billed b = issued("20.000");
        for (String who : List.of(secretary, admin, bearer(doctor()))) {
            mvc.perform(authed(get("/api/v1/patients/me/invoices"), who)).andExpect(status().isForbidden());
            mvc.perform(authed(post("/api/v1/patients/me/invoices/" + b.invoiceId() + "/checkout"), who))
                    .andExpect(status().isForbidden());
        }
        UserAccount pending = activeUser(Role.PATIENT);   // no linked profile
        mvc.perform(authed(get("/api/v1/patients/me/invoices"), bearer(pending))).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PATIENT_PROFILE_PENDING"));
    }

    @Test
    void adminViewsCarryNoPatientNameAndNoDocument() throws Exception {
        Billed b = issued("20.000");
        pay(b.invoiceId(), UUID.randomUUID().toString(), "CHEQUE", "5.000", "Chèque 77").andExpect(status().isCreated());
        String ledger = mvc.perform(authed(get("/api/v1/billing/payments"), admin)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ledger).contains(b.profile().getFileNumber()).contains("Chèque 77")
                .doesNotContain(b.profile().getLastName()).doesNotContain("appointmentId");
    }

    @Test
    void practiceSettingsExtensionIsAdminOnly() throws Exception {
        String body = Json.of("practiceName", "Cabinet", "practiceAddress", null, "practicePhone", null,
                "practiceTaxId", "MF-1234567/A", "invoiceFooter", "Pied de page");
        for (String who : List.of(secretary, bearer(doctor()), bearer(linkedPatient()))) {
            mvc.perform(json(authed(put("/api/v1/settings"), who), body)).andExpect(status().isForbidden());
            mvc.perform(authed(get("/api/v1/settings"), who)).andExpect(status().isForbidden());
        }
        mvc.perform(json(authed(put("/api/v1/settings"), admin), body)).andExpect(status().isOk())
                .andExpect(jsonPath("$.practiceTaxId").value("MF-1234567/A"))
                .andExpect(jsonPath("$.invoiceFooter").value("Pied de page"));
        mvc.perform(json(authed(put("/api/v1/settings"), admin), Json.of("practiceName", "Cabinet",
                "practiceTaxId", "", "invoiceFooter", null))).andExpect(status().isOk())
                .andExpect(jsonPath("$.practiceTaxId").doesNotExist())
                .andExpect(jsonPath("$.invoiceFooter").doesNotExist());
        mvc.perform(json(authed(put("/api/v1/settings"), admin), Json.of("practiceTaxId", "x".repeat(51))))
                .andExpect(status().isBadRequest());
        mvc.perform(json(authed(put("/api/v1/settings"), admin), Json.of("invoiceFooter", "x".repeat(501))))
                .andExpect(status().isBadRequest());
    }
}
