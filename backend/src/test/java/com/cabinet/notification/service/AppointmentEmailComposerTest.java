package com.cabinet.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.settings.api.SettingsDto;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class AppointmentEmailComposerTest {

    private final AppointmentEmailComposer composer = composer(ZoneId.of("Africa/Tunis"));
    private final Instant start = Instant.parse("2026-12-03T08:30:00Z");   // 09:30 in Tunis

    /** Field injection: set the dependency as Spring does. */
    private static AppointmentEmailComposer composer(ZoneId zone) {
        AppointmentEmailComposer composer = new AppointmentEmailComposer();
        ReflectionTestUtils.setField(composer, "zone", zone);
        return composer;
    }

    private AppointmentEmailComposer.Details details(String previousDoctor, Instant previousStart) {
        return new AppointmentEmailComposer.Details("amira@test.local", "Amira", "le Dr Mehdi Chaabane", start,
                previousDoctor, previousStart, new SettingsDto("Cabinet El Amal", "1 rue de Tunis", "+216 71 000 000", null, null));
    }

    @Test
    void confirmationIsInFrenchInTheLocalTimezoneWithPracticeDetails() {
        EmailMessage m = composer.compose(NotificationType.APPOINTMENT_BOOKED, details(null, null));
        assertThat(m.to()).isEqualTo("amira@test.local");
        assertThat(m.subject()).isEqualTo("Confirmation de votre rendez-vous");
        assertThat(m.body()).contains("Bonjour Amira", "le Dr Mehdi Chaabane", "jeudi 3 décembre 2026 à 09h30",
                "Heure de Tunis", "Cabinet El Amal", "1 rue de Tunis", "+216 71 000 000");
    }

    @Test
    void cancellationAndRescheduleSayWhatChanged() {
        assertThat(composer.compose(NotificationType.APPOINTMENT_CANCELLED, details(null, null)).body())
                .contains("a été annulé");
        EmailMessage moved = composer.compose(NotificationType.APPOINTMENT_RESCHEDULED,
                details("le Dr Sonia Ayari", Instant.parse("2026-12-02T09:00:00Z")));
        assertThat(moved.subject()).isEqualTo("Modification de votre rendez-vous");
        assertThat(moved.body()).contains("mercredi 2 décembre 2026 à 10h00", "avec le Dr Sonia Ayari", "a été déplacé",
                "jeudi 3 décembre 2026 à 09h30");
    }

    @Test
    void reminderSaysWhenAndHowToCancelWithoutLinksOrMedicalData() {
        EmailMessage m = composer.compose(NotificationType.APPOINTMENT_REMINDER, details(null, null));
        assertThat(m.subject()).isEqualTo("Rappel de votre rendez-vous");
        assertThat(m.body()).contains("Bonjour Amira", "le Dr Mehdi Chaabane", "jeudi 3 décembre 2026 à 09h30",
                "appeler le cabinet", "+216 71 000 000").doesNotContain("http", "token");
        assertThat(details(null, null).toString()).doesNotContain("amira@test.local");
    }

    @Test
    void withoutPracticeSettingsAGenericSignatureIsUsed() {
        EmailMessage m = composer.compose(NotificationType.APPOINTMENT_BOOKED,
                new AppointmentEmailComposer.Details("a@b.c", "A", "le Dr X Y", start, null, null, null));
        assertThat(m.body()).contains("Le cabinet médical").doesNotContain("null");
    }
}
