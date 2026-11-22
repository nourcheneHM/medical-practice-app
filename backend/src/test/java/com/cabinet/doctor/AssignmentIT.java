package com.cabinet.doctor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

/** Admin assignments: grant doctor access, uniqueness, history, audit (approved plan §2, §6, §8). */
class AssignmentIT extends IntegrationTest {

    private ResultActions assignVia(String admin, UserAccount doctor, Patient patient) throws Exception {
        return mvc.perform(json(authed(post("/api/v1/assignments"), admin), Json.of(
                "doctorId", doctor.getId().toString(), "patientId", patient.getId().toString())));
    }

    private int audited(String action, String assignmentId) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and target_id = ?::uuid",
                Integer.class, action, assignmentId);
    }

    @Test
    void assignmentGrantsAccessAndRevocationRemovesItKeepingHistory() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        UserAccount doctor = doctor();
        Patient patient = patientProfile();
        String patientUrl = "/api/v1/patients/" + patient.getId();

        MvcResult created = assignVia(admin, doctor, patient)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.doctor.id").value(doctor.getId().toString()))
                .andExpect(jsonPath("$.patient.fileNumber").value(patient.getFileNumber()))
                .andExpect(jsonPath("$.patient.email").doesNotExist())
                .andReturn();
        String id = read(created, "$.id");
        assertThat(audited("ASSIGN", id)).isEqualTo(1);
        mvc.perform(authed(get(patientUrl), bearer(doctor))).andExpect(status().isOk());

        assignVia(admin, doctor, patient)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ASSIGNMENT_EXISTS"));

        mvc.perform(authed(patch("/api/v1/assignments/" + id + "/revoke"), admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.revokedAt").exists());
        mvc.perform(authed(patch("/api/v1/assignments/" + id + "/revoke"), admin)).andExpect(status().isOk());
        assertThat(audited("REVOKE", id)).as("idempotent revoke audited once").isEqualTo(1);
        mvc.perform(authed(get(patientUrl), bearer(doctor))).andExpect(status().isNotFound());

        assignVia(admin, doctor, patient).andExpect(status().isCreated());   // a new assignment after revocation
        mvc.perform(authed(get("/api/v1/assignments").param("patientId", patient.getId().toString()), admin))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(authed(get("/api/v1/assignments").param("patientId", patient.getId().toString())
                        .param("active", "false"), admin))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value(id));
    }

    @Test
    void onlyActiveDoctorsAndActivePatientsCanBeAssigned() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        Patient patient = patientProfile();

        assignVia(admin, activeUser(Role.SECRETARY), patient)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_A_DOCTOR"));
        UserAccount disabled = doctor();
        disabled.setEnabled(false);
        users.saveAndFlush(disabled);
        assignVia(admin, disabled, patient).andExpect(jsonPath("$.code").value("NOT_A_DOCTOR"));

        Patient archived = patientProfile();
        archived.setActive(false);
        patientRepository.saveAndFlush(archived);
        assignVia(admin, doctor(), archived).andExpect(status().isConflict());

        mvc.perform(json(authed(post("/api/v1/assignments"), admin), Json.of("doctorId", doctor().getId().toString(),
                "patientId", UUID.randomUUID().toString()))).andExpect(status().isNotFound());
    }

    @Test
    void assignmentsAreAdminOnly() throws Exception {
        UserAccount doctor = doctor();
        Patient patient = patientProfile();
        for (UserAccount user : new UserAccount[] {doctor, activeUser(Role.SECRETARY), activeUser(Role.PATIENT)}) {
            assignVia(bearer(user), doctor, patient).andExpect(status().isForbidden());
            mvc.perform(authed(get("/api/v1/assignments"), bearer(user))).andExpect(status().isForbidden());
        }
    }

    @Test
    void simultaneousAssignmentsOfTheSamePairCreateOnlyOne() throws Exception {
        String admin = bearer(activeUser(Role.ADMIN));
        UserAccount doctor = doctor();
        Patient patient = patientProfile();

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return assignVia(admin, doctor, patient).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get());
        }
        pool.shutdown();

        assertThat(statuses).filteredOn(s -> s == 201).hasSize(1);
        assertThat(statuses).filteredOn(s -> s == 409).hasSize(threads - 1);
    }

    @Test
    void assignmentHistoryCannotBeDeletedByTheApplication() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            for (String table : new String[] {"doctor_patient_assignment", "patient", "doctor", "patient_link_request"}) {
                assertThatThrownBy(() -> st.execute("delete from " + table + " where false"))
                        .as(table)
                        .isInstanceOfSatisfying(SQLException.class,
                                e -> assertThat(e.getSQLState()).isEqualTo("42501"));
            }
        }
    }
}
