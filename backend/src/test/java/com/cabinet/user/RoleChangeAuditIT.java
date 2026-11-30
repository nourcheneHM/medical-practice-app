package com.cabinet.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.IntegrationTest;
import com.cabinet.support.Json;
import com.cabinet.user.domain.UserAccount;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/**
 * OBS-08 (approved C2): a role change is recorded in the audit log (actor, target user, time) through the existing
 * audit infrastructure; no migration, no reason, no role values stored; existing restrictions unchanged.
 */
class RoleChangeAuditIT extends IntegrationTest {

    private ResultActions changeRole(String bearer, UUID userId, String role) throws Exception {
        return mvc.perform(json(authed(patch("/api/v1/users/" + userId + "/role"), bearer), Json.of("role", role)));
    }

    private List<Map<String, Object>> roleAudit(UUID userId) {
        return jdbc.queryForList("SELECT actor_id, actor_role, action, target_type, target_id, patient_id FROM audit_log "
                + "WHERE target_type = 'USER_ROLE' AND target_id = ?", userId);
    }

    @Test
    void aRoleChangeIsAuditedWithActorTargetAndTime() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        UserAccount staff = activeUser(Role.SECRETARY);
        changeRole(bearer(admin), staff.getId(), "DOCTOR").andExpect(status().isOk());

        List<Map<String, Object>> rows = roleAudit(staff.getId());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst()).containsEntry("actor_id", admin.getId()).containsEntry("actor_role", "ADMIN")
                .containsEntry("action", "UPDATE").containsEntry("target_id", staff.getId()).containsEntry("patient_id", null);
        assertThat(jdbc.queryForObject("SELECT occurred_at IS NOT NULL FROM audit_log WHERE target_type = 'USER_ROLE' "
                + "AND target_id = ?", Boolean.class, staff.getId())).isTrue();

        changeRole(bearer(admin), staff.getId(), "ADMIN").andExpect(status().isOk());
        assertThat(roleAudit(staff.getId())).hasSize(2);
    }

    @Test
    void refusedOrUnchangedRolesAreNotRecorded() throws Exception {
        UserAccount admin = activeUser(Role.ADMIN);
        String token = bearer(admin);
        UserAccount patient = activeUser(Role.PATIENT);
        UserAccount doctor = doctor();

        changeRole(token, admin.getId(), "SECRETARY").andExpect(status().isConflict());     // own role
        changeRole(token, patient.getId(), "SECRETARY").andExpect(status().isConflict());   // patient
        changeRole(token, doctor.getId(), "PATIENT").andExpect(status().isConflict());      // to patient
        changeRole(token, doctor.getId(), "DOCTOR").andExpect(status().isOk());             // no change
        for (Role role : List.of(Role.SECRETARY, Role.DOCTOR, Role.PATIENT)) {
            changeRole(bearer(activeUser(role)), doctor.getId(), "SECRETARY").andExpect(status().isForbidden());
        }
        assertThat(roleAudit(admin.getId())).isEmpty();
        assertThat(roleAudit(patient.getId())).isEmpty();
        assertThat(roleAudit(doctor.getId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT role FROM users WHERE id = ?", String.class, doctor.getId())).isEqualTo("DOCTOR");
    }
}
