package com.cabinet.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.support.NotificationTestSupport;
import com.cabinet.user.domain.UserAccount;
import com.jayway.jsonpath.JsonPath;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** Staff API (approved plan §6, §10): access, metadata-only views, idempotent resend; database protections. */
class NotificationApiIT extends NotificationTestSupport {

    /** Turns the settled row of that type into a FAILED one (as after three failed attempts). */
    private String fail(String appointmentId, String type) {
        String nid = row(appointmentId, type).get("id").toString();
        jdbc.update("update notification set status = 'FAILED', attempts = 3, last_error = 'MailSendException', "
                + "sent_at = null, skip_reason = null, locked_until = null where id = ?::uuid", nid);
        return nid;
    }

    private MvcResult resend(String bearer, String notificationId) throws Exception {
        return mvc.perform(authed(post("/api/v1/notifications/" + notificationId + "/resend"), bearer)).andReturn();
    }

    @Test
    void accessMatrix() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        awaitSettled(id);
        String failed = fail(id, "APPOINTMENT_BOOKED");
        String path = "/api/v1/appointments/" + id + "/notifications";

        mvc.perform(authed(get(path), bearer(activeUser(Role.SECRETARY)))).andExpect(status().isOk());
        mvc.perform(authed(get(path), bearer(doctor))).andExpect(status().isOk());
        mvc.perform(authed(get(path), bearer(workingDoctor()))).andExpect(status().isNotFound());
        for (UserAccount user : List.of(patient, activeUser(Role.ADMIN))) {
            mvc.perform(authed(get(path), bearer(user))).andExpect(status().isForbidden());
        }
        for (UserAccount user : List.of(doctor, patient, activeUser(Role.ADMIN))) {
            mvc.perform(authed(get("/api/v1/notifications"), bearer(user))).andExpect(status().isForbidden());
            assertThat(resend(bearer(user), failed).getResponse().getStatus()).isEqualTo(403);
        }
        assertThat(rowById(java.util.UUID.fromString(failed))).containsEntry("status", "FAILED");
    }

    @Test
    void viewsCarryDeliveryMetadataOnly() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        awaitSettled(id);
        fail(id, "APPOINTMENT_BOOKED");
        String secretary = bearer(activeUser(Role.SECRETARY));

        String one = mvc.perform(authed(get("/api/v1/appointments/" + id + "/notifications"), secretary))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(one, "$[*].type"))   // created in the same instant: any order
                .containsExactlyInAnyOrder("APPOINTMENT_BOOKED", "APPOINTMENT_REMINDER");
        assertThat(JsonPath.<Map<String, Object>>read(one, "$[0]").keySet()).containsExactlyInAnyOrder("id", "type",
                "status", "attempts", "scheduledFor", "sentAt", "lastErrorType", "skipReason", "resendOf",
                "createdAt");
        assertThat(one).doesNotContain("@");

        String list = mvc.perform(authed(get("/api/v1/notifications?status=FAILED&size=100"), secretary))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(list, "$.content[*].appointmentId")).contains(id);
        assertThat(JsonPath.<List<String>>read(list, "$.content[*].status")).containsOnly("FAILED");
        assertThat(JsonPath.<Map<String, Object>>read(list, "$.content[0].patient").keySet())
                .containsExactlyInAnyOrder("id", "fileNumber", "firstName", "lastName");
        assertThat(list).doesNotContain("@");
    }

    @Test
    void resendCreatesOneNewDeliveryAndRepeatedRequestsReturnIt() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        awaitSettled(id);
        String failed = fail(id, "APPOINTMENT_BOOKED");
        int before = mail.sentTo(patient.getEmail()).size();
        String secretary = bearer(activeUser(Role.SECRETARY));

        MvcResult first = resend(secretary, failed);
        assertThat(first.getResponse().getStatus()).isEqualTo(201);
        String resendId = read(first, "$.id");
        assertThat((String) read(first, "$.resendOf")).isEqualTo(failed);
        MvcResult second = resend(secretary, failed);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat((String) read(second, "$.id")).isEqualTo(resendId);

        assertThat(jdbc.queryForObject("select count(*) from notification where resend_of = ?::uuid", Long.class,
                failed)).isEqualTo(1);
        assertThat(rowById(java.util.UUID.fromString(failed))).containsEntry("status", "FAILED");
        Map<String, Object> delivered = awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        assertThat(delivered.get("id").toString()).isEqualTo(resendId);
        assertThat(delivered.get("requested_by")).isNotNull();
        assertThat(mail.sentTo(patient.getEmail())).hasSize(before + 1);
    }

    @Test
    void concurrentResendRequestsProduceASingleResend() throws Exception {
        UserAccount doctor = workingDoctor();
        String id = bookAsSecretary(doctor, profileOf(linkedPatient()), at(3, "09:00"));
        awaitSettled(id);
        String failed = fail(id, "APPOINTMENT_BOOKED");
        String secretary = bearer(activeUser(Role.SECRETARY));

        // Own threads: on Java 25 with 2 CPUs the shared async pool has one thread, and the two calls would not overlap.
        Executor own = Thread::startVirtualThread;
        CompletableFuture<MvcResult> a = CompletableFuture.supplyAsync(() -> resendUnchecked(secretary, failed), own);
        CompletableFuture<MvcResult> b = CompletableFuture.supplyAsync(() -> resendUnchecked(secretary, failed), own);
        List<Integer> statuses = List.of(a.get(10, TimeUnit.SECONDS).getResponse().getStatus(),
                b.get(10, TimeUnit.SECONDS).getResponse().getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(201, 200);
        assertThat(jdbc.queryForObject("select count(*) from notification where resend_of = ?::uuid", Long.class,
                failed)).isEqualTo(1);
    }

    private MvcResult resendUnchecked(String bearer, String id) {
        try {
            return resend(bearer, id);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void expectNotResendable(String secretary, String notificationId) throws Exception {
        mvc.perform(authed(post("/api/v1/notifications/" + notificationId + "/resend"), secretary))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_RESENDABLE"));
        assertThat(jdbc.queryForObject("select count(*) from notification where resend_of = ?::uuid", Long.class,
                notificationId)).isZero();
    }

    private void expectResent(String secretary, String notificationId) throws Exception {
        assertThat(resend(secretary, notificationId).getResponse().getStatus()).isEqualTo(201);
    }

    /** Books, waits for the e-mails, and returns the appointment id. */
    private String booked(UserAccount doctor, String day, String time) throws Exception {
        String id = bookAsSecretary(doctor, profileOf(linkedPatient()), at(Integer.parseInt(day), time));
        awaitSettled(id);
        return id;
    }

    @Test
    void onlyFailedNotificationsCanBeResent() throws Exception {
        String id = booked(workingDoctor(), "3", "09:00");
        String secretary = bearer(activeUser(Role.SECRETARY));
        expectNotResendable(secretary, row(id, "APPOINTMENT_BOOKED").get("id").toString());   // SENT
        mvc.perform(authed(post("/api/v1/notifications/" + java.util.UUID.randomUUID() + "/resend"), secretary))
                .andExpect(status().isNotFound());
    }

    @Test
    void aConfirmationIsResentOnlyWhileTheAppointmentIsConfirmedWithTheSameTimeAndDoctor() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount otherDoctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));

        String unchanged = booked(doctor, "3", "09:00");
        expectResent(secretary, fail(unchanged, "APPOINTMENT_BOOKED"));

        String movedInTime = booked(doctor, "3", "10:00");
        String failedTime = fail(movedInTime, "APPOINTMENT_BOOKED");
        reschedule(secretary, movedInTime, at(3, "11:00"), null).andExpect(status().isOk());
        expectNotResendable(secretary, failedTime);

        String otherDoctorNow = booked(doctor, "3", "14:00");
        String failedDoctor = fail(otherDoctorNow, "APPOINTMENT_BOOKED");
        reschedule(secretary, otherDoctorNow, at(3, "14:00"), otherDoctor.getId()).andExpect(status().isOk());
        expectNotResendable(secretary, failedDoctor);

        String cancelled = booked(doctor, "3", "15:00");
        String failedCancelled = fail(cancelled, "APPOINTMENT_BOOKED");
        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        expectNotResendable(secretary, failedCancelled);
    }

    @Test
    void aRescheduleEmailIsResentOnlyWhileItStillMatchesTheAppointment() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount otherDoctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));

        String stillValid = booked(doctor, "3", "09:00");
        reschedule(secretary, stillValid, at(4, "09:00"), null).andExpect(status().isOk());
        awaitSettled(stillValid);
        expectResent(secretary, fail(stillValid, "APPOINTMENT_RESCHEDULED"));

        String movedAgain = booked(doctor, "3", "10:00");
        reschedule(secretary, movedAgain, at(4, "10:00"), null).andExpect(status().isOk());
        awaitSettled(movedAgain);
        String failedTime = fail(movedAgain, "APPOINTMENT_RESCHEDULED");
        reschedule(secretary, movedAgain, at(4, "11:00"), null).andExpect(status().isOk());
        expectNotResendable(secretary, failedTime);

        String backToFirstDoctor = booked(doctor, "3", "14:00");
        reschedule(secretary, backToFirstDoctor, at(4, "14:00"), otherDoctor.getId()).andExpect(status().isOk());
        awaitSettled(backToFirstDoctor);
        String failedDoctor = fail(backToFirstDoctor, "APPOINTMENT_RESCHEDULED");
        reschedule(secretary, backToFirstDoctor, at(4, "14:00"), doctor.getId()).andExpect(status().isOk());
        expectNotResendable(secretary, failedDoctor);

        String cancelled = booked(doctor, "3", "15:00");
        reschedule(secretary, cancelled, at(4, "15:00"), null).andExpect(status().isOk());
        awaitSettled(cancelled);
        String failedCancelled = fail(cancelled, "APPOINTMENT_RESCHEDULED");
        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        expectNotResendable(secretary, failedCancelled);
    }

    @Test
    void aCancellationIsResentOnlyWhileTheAppointmentIsStillCancelled() throws Exception {
        UserAccount doctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));

        String cancelled = booked(doctor, "3", "09:00");
        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        awaitSettled(cancelled);
        expectResent(secretary, fail(cancelled, "APPOINTMENT_CANCELLED"));

        // cancellation is terminal in the application; simulate a correction made directly in the database
        String reverted = booked(doctor, "3", "10:00");
        setStatus(secretary, reverted, "ANNULE").andExpect(status().isOk());
        awaitSettled(reverted);
        String failed = fail(reverted, "APPOINTMENT_CANCELLED");
        jdbc.update("update appointment set status = 'CONFIRME' where id = ?::uuid", reverted);
        expectNotResendable(secretary, failed);
    }

    @Test
    void aReminderIsResentOnlyWhileConfirmedAtTheSameTimeAndMoreThanTwoHoursAhead() throws Exception {
        UserAccount doctor = workingDoctor();
        String secretary = bearer(activeUser(Role.SECRETARY));
        String valid = booked(doctor, "3", "15:00");
        String cancelled = booked(doctor, "3", "14:00");
        String moved = booked(doctor, "3", "13:00");
        String tooClose = booked(doctor, "3", "10:00");
        moveClockTo(at(3, "08:30"));   // past every reminder time, as for a reminder that really failed

        expectResent(secretary, fail(valid, "APPOINTMENT_REMINDER"));

        String failedCancelled = fail(cancelled, "APPOINTMENT_REMINDER");
        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        expectNotResendable(secretary, failedCancelled);

        String failedMoved = fail(moved, "APPOINTMENT_REMINDER");
        jdbc.update("update appointment set start_at = start_at + interval '30 minutes', end_at = end_at + "
                + "interval '30 minutes' where id = ?::uuid", moved);
        expectNotResendable(secretary, failedMoved);

        expectNotResendable(secretary, fail(tooClose, "APPOINTMENT_REMINDER"));   // starts in 1 h 30
    }

    @Test
    void theApplicationRoleCannotDeleteTheDeliveryHistoryAndMetabaseCannotReadIt() throws SQLException {
        try (Connection c = connectAs(APP); Statement st = c.createStatement()) {
            for (String sql : List.of("delete from notification", "truncate notification")) {
                assertThatThrownBy(() -> st.execute(sql)).isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo("42501"));
            }
        }
        try (Connection c = connectAs(METABASE); Statement st = c.createStatement()) {
            assertThatThrownBy(() -> st.executeQuery("select * from public.notification"))
                    .isInstanceOf(SQLException.class);
        }
    }
}
