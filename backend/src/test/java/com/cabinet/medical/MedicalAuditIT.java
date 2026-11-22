package com.cabinet.medical;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.MedicalTestSupport;
import com.cabinet.user.domain.UserAccount;
import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Audit of medical reads and changes (AC-08) and the two audit views (approved plan §9). */
class MedicalAuditIT extends MedicalTestSupport {

    private String range() {
        Instant now = clock.instant();
        return "from=" + now.minus(1, ChronoUnit.DAYS) + "&to=" + now.plus(1, ChronoUnit.DAYS);
    }

    @Test
    void oneRowPerReadOrChangeWithPatientAndNoneForFailures() throws Exception {
        Pair pair = pair();
        String doctor = bearer(pair.doctor());
        String patientPath = "/api/v1/patients/" + pair.patient().getId();

        id(createEntry(doctor, pair.patient().getId(), "ALLERGY", "Latex").andReturn());
        mvc.perform(authed(get(patientPath + "/history-entries"), doctor)).andExpect(status().isOk());
        mvc.perform(authed(get(patientPath + "/medical-record"), doctor)).andExpect(status().isOk());
        createEntry(doctor, pair.patient().getId(), "ALLERGY", "").andExpect(status().isBadRequest());

        List<Map<String, Object>> rows = jdbc.queryForList("select actor_role, action, target_type, patient_id "
                + "from audit_log where actor_id = ? order by id", pair.doctor().getId());
        assertThat(rows).extracting(r -> r.get("action") + " " + r.get("target_type")).containsExactly(
                "CREATE MEDICAL_HISTORY_ENTRY", "READ MEDICAL_HISTORY_LIST", "READ MEDICAL_RECORD");
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("actor_role")).isEqualTo("DOCTOR");
            assertThat(r.get("patient_id")).isEqualTo(pair.patient().getId());
        });
    }

    @Test
    void adminViewShowsMetadataOnly() throws Exception {
        Pair pair = pair();
        String consultation = finalized(pair.doctor(), pair.patient().getId());
        String body = mvc.perform(authed(get("/api/v1/audit?patientId=" + pair.patient().getId() + "&" + range()),
                        bearer(activeUser(Role.ADMIN))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(JsonPath.<Integer>read(body, "$.totalElements")).isEqualTo(2);   // create + finalize
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.content[0]").keySet()).containsExactlyInAnyOrder(
                "occurredAt", "actorId", "actorRole", "action", "targetType", "targetId", "patientId");
        assertThat(JsonPath.<List<String>>read(body, "$.content[*].targetId")).containsOnly(consultation);
        assertThat(body).doesNotContain("NOTE-CLINIQUE", "Bronchite", "ip");

        mvc.perform(authed(get("/api/v1/audit?from=2020-01-01T00:00:00Z&to=2026-01-01T00:00:00Z"),
                bearer(activeUser(Role.ADMIN)))).andExpect(status().isBadRequest());
    }

    @Test
    void consultingTheAuditLogIsItselfRecordedOncePerRequestWithoutRecursion() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        Pair pair = pair();
        String filtered = "/api/v1/audit?patientId=" + pair.patient().getId() + "&" + range();

        // the response never contains its own entry
        String first = mvc.perform(authed(get("/api/v1/audit?targetType=AUDIT_LOG&actorId=" + admin.getId() + "&"
                + range()), bearer(admin))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Integer>read(first, "$.totalElements")).isZero();
        mvc.perform(authed(get(filtered), bearer(admin))).andExpect(status().isOk());
        // refused or invalid queries are not recorded
        mvc.perform(authed(get("/api/v1/audit?from=2020-01-01T00:00:00Z&to=2026-01-01T00:00:00Z"), bearer(admin)))
                .andExpect(status().isBadRequest());

        List<Map<String, Object>> rows = jdbc.queryForList("select actor_role, action, target_type, target_id, "
                + "patient_id from audit_log where actor_id = ? order by id", admin.getId());
        assertThat(rows).hasSize(2).allSatisfy(r -> {
            assertThat(r.get("actor_role")).isEqualTo("ADMIN");
            assertThat(r.get("action")).isEqualTo("READ");
            assertThat(r.get("target_type")).isEqualTo("AUDIT_LOG");
            assertThat(r.get("patient_id")).as("never shown in a patient's access log").isNull();
        });
        assertThat(rows.get(0).get("target_id")).isNull();
        assertThat(rows.get(1).get("target_id")).as("the patient filter used").isEqualTo(pair.patient().getId());

        String second = mvc.perform(authed(get("/api/v1/audit?targetType=AUDIT_LOG&actorId=" + admin.getId() + "&"
                + range()), bearer(admin))).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Integer>read(second, "$.totalElements")).isEqualTo(2);
        assertThat(JsonPath.<List<String>>read(second, "$.content[*].targetType")).containsOnly("AUDIT_LOG");
    }

    @Test
    void patientsConsultingTheirAccessLogAreRecordedOutsideTheirAccessLog() throws Exception {
        Pair pair = pair();
        String me = bearer(pair.patientAccount());
        mvc.perform(authed(get("/api/v1/patients/me/history-entries"), me)).andExpect(status().isOk());

        for (int i = 0; i < 3; i++) {
            String body = mvc.perform(authed(get("/api/v1/patients/me/access-log?" + range()), me))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertThat(JsonPath.<Integer>read(body, "$.totalElements")).as("stable: no recursion").isEqualTo(1);
        }
        assertThat(auditCount(pair.patientAccount().getId(), "READ", "PATIENT_ACCESS_LOG")).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where target_type = 'PATIENT_ACCESS_LOG' "
                + "and target_id = ? and patient_id is null", Long.class, pair.patient().getId())).isEqualTo(3);
    }

    @Test
    void patientsSeeWhoAccessedTheirOwnRecordOnly() throws Exception {
        Pair mine = pair();
        Pair other = pair();
        mvc.perform(authed(get("/api/v1/patients/" + mine.patient().getId() + "/medical-record"),
                bearer(mine.doctor()))).andExpect(status().isOk());
        mvc.perform(authed(get("/api/v1/patients/" + other.patient().getId() + "/medical-record"),
                bearer(other.doctor()))).andExpect(status().isOk());
        String me = bearer(mine.patientAccount());
        mvc.perform(authed(get("/api/v1/patients/me/history-entries"), me)).andExpect(status().isOk());

        String body = mvc.perform(authed(get("/api/v1/patients/me/access-log?" + range()), me))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<Integer>read(body, "$.totalElements")).isEqualTo(2);
        assertThat(JsonPath.<Map<String, Object>>read(body, "$.content[0]").keySet()).containsExactlyInAnyOrder(
                "occurredAt", "action", "targetType", "actorRole", "actorName");
        assertThat(JsonPath.<List<String>>read(body, "$.content[*].actorName"))
                .containsExactlyInAnyOrder("vous", "Dr Prénom Nom");
        assertThat(body).doesNotContain(other.doctor().getId().toString(), mine.doctor().getId().toString());
    }
}
