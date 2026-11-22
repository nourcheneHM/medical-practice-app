package com.cabinet.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.cabinet.common.security.Role;
import com.cabinet.patient.domain.Patient;
import com.cabinet.support.NotificationTestSupport;
import com.cabinet.user.domain.UserAccount;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The outbox (approved plan §2, §3, §9): rows written with the appointment change, never without it. */
class NotificationOutboxIT extends NotificationTestSupport {

    private static Instant ts(Object value) {
        return ((Timestamp) value).toInstant();
    }

    @Test
    void bookingMoreThan24HoursAheadQueuesConfirmationAndReminder() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        Instant start = at(3, "09:00");
        String id = bookAsSecretary(doctor, profileOf(patient), start);

        assertThat(mail.awaitFirst(patient.getEmail()).subject()).isEqualTo("Confirmation de votre rendez-vous");
        Map<String, Object> booked = awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");
        assertThat(((Number) booked.get("attempts")).intValue()).isEqualTo(1);
        Map<String, Object> reminder = row(id, "APPOINTMENT_REMINDER");
        assertThat(reminder.get("status")).isEqualTo("PENDING");
        assertThat(ts(reminder.get("scheduled_for"))).isEqualTo(start.minus(Duration.ofHours(24)));
        assertThat(ts(reminder.get("appointment_start_at"))).isEqualTo(start);
        assertThat(rows(id)).hasSize(2);
    }

    @Test
    void bookingLessThan24HoursAheadGetsTheConfirmationOnly() throws Exception {
        UserAccount doctor = workingDoctor();
        moveClockTo(at(2, "08:00"));
        String id = bookAsSecretary(doctor, patientProfile(), at(2, "15:00"));
        assertThat(rows(id)).extracting(r -> r.get("type")).containsExactly("APPOINTMENT_BOOKED");
    }

    @Test
    void cancellationCancelsTheReminderAndRescheduleReplacesIt() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String secretary = bearer(activeUser(Role.SECRETARY));
        String moved = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        String cancelled = bookAsSecretary(doctor, profileOf(patient), at(4, "09:00"));

        reschedule(secretary, moved, at(5, "10:00"), null).andExpect(status().isOk());
        List<Map<String, Object>> reminders = jdbc.queryForList("select * from notification where appointment_id = "
                + "?::uuid and type = 'APPOINTMENT_REMINDER' order by created_at", moved);
        assertThat(reminders).extracting(r -> r.get("status")).containsExactly("CANCELLED", "PENDING");
        assertThat(ts(reminders.get(1).get("appointment_start_at"))).isEqualTo(at(5, "10:00"));
        Map<String, Object> rescheduled = awaitStatus(moved, "APPOINTMENT_RESCHEDULED", "SENT");
        assertThat(ts(rescheduled.get("previous_start_at"))).isEqualTo(at(3, "09:00"));
        assertThat(rescheduled.get("previous_doctor_id")).isEqualTo(doctor.getId());

        setStatus(secretary, cancelled, "ANNULE").andExpect(status().isOk());
        assertThat(row(cancelled, "APPOINTMENT_REMINDER").get("status")).isEqualTo("CANCELLED");
        awaitStatus(cancelled, "APPOINTMENT_CANCELLED", "SENT");
        mail.awaitNth(patient.getEmail(), 4);
        assertThat(mail.sentTo(patient.getEmail())).extracting(m -> m.subject()).containsExactlyInAnyOrder(
                "Confirmation de votre rendez-vous", "Confirmation de votre rendez-vous",
                "Modification de votre rendez-vous", "Annulation de votre rendez-vous");
    }

    @Test
    void aRefusedOperationLeavesNoNotification() throws Exception {
        UserAccount doctor = workingDoctor();
        Patient patient = patientProfile();
        String id = bookAsSecretary(doctor, patient, at(3, "09:00"));
        long before = jdbc.queryForObject("select count(*) from notification where patient_id = ?", Long.class,
                patient.getId());

        // same slot again: the exclusion constraint rejects it, the transaction (and its outbox rows) rolls back
        book(bearer(activeUser(Role.SECRETARY)), doctor.getId(), patient.getId(), at(3, "09:00"))
                .andExpect(status().isConflict());
        setStatus(bearer(activeUser(Role.SECRETARY)), id, "TERMINE").andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("select count(*) from notification where patient_id = ?", Long.class,
                patient.getId())).isEqualTo(before);
    }

    @Test
    void noEmailAddressIsEverStored() throws Exception {
        UserAccount doctor = workingDoctor();
        UserAccount patient = linkedPatient();
        String id = bookAsSecretary(doctor, profileOf(patient), at(3, "09:00"));
        awaitStatus(id, "APPOINTMENT_BOOKED", "SENT");

        List<String> columns = jdbc.queryForList("select column_name from information_schema.columns "
                + "where table_name = 'notification'", String.class);
        assertThat(columns).noneMatch(c -> c.contains("mail") || c.contains("recipient") || c.contains("address"));
        List<String> rowsAsJson = jdbc.queryForList("select row_to_json(n)::text from notification n "
                + "where appointment_id = ?::uuid", String.class, id);
        assertThat(rowsAsJson).hasSize(2).noneMatch(json -> json.contains("@"));
    }
}
