package com.cabinet.notification.service;

import com.cabinet.common.mail.EmailMessage;
import com.cabinet.notification.domain.NotificationEnums.NotificationType;
import com.cabinet.settings.api.SettingsDto;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Plain-text French appointment e-mails: date and time in the practice timezone, doctor name, practice details when
 * set. No health information, no links, no other patient data.
 */
@Component
public class AppointmentEmailComposer {

    private static final DateTimeFormatter WHEN =
            DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'à' HH'h'mm", Locale.FRENCH);

    private final ZoneId zone;

    public AppointmentEmailComposer(ZoneId practiceZone) {
        this.zone = practiceZone;
    }

    /** {@code to} is resolved at send time and only used for this message (never stored). */
    public record Details(String to, String patientFirstName, String doctorName, Instant start,
                          String previousDoctorName, Instant previousStart, SettingsDto practice) {
        @Override
        public String toString() {
            return "Details[...]";
        }
    }

    public EmailMessage compose(NotificationType type, Details d) {
        String greeting = "Bonjour " + d.patientFirstName() + ",\n\n";
        String when = format(d.start());
        String body = switch (type) {
            case APPOINTMENT_BOOKED -> "Votre rendez-vous avec " + d.doctorName() + " est confirmé pour le " + when
                    + ".";
            case APPOINTMENT_CANCELLED -> "Votre rendez-vous avec " + d.doctorName() + " prévu le " + when
                    + " a été annulé.";
            case APPOINTMENT_RESCHEDULED -> "Votre rendez-vous prévu le " + format(d.previousStart())
                    + (d.previousDoctorName() != null && !d.previousDoctorName().equals(d.doctorName())
                    ? " avec " + d.previousDoctorName() : "")
                    + " a été déplacé. Nouveau rendez-vous : le " + when + " avec " + d.doctorName() + ".";
            case APPOINTMENT_REMINDER -> "Nous vous rappelons votre rendez-vous avec " + d.doctorName() + " demain, le "
                    + when + ".\n\nSi vous ne pouvez pas venir, merci d'appeler le cabinet pour annuler ou déplacer "
                    + "votre rendez-vous.";
        };
        String subject = switch (type) {
            case APPOINTMENT_BOOKED -> "Confirmation de votre rendez-vous";
            case APPOINTMENT_CANCELLED -> "Annulation de votre rendez-vous";
            case APPOINTMENT_RESCHEDULED -> "Modification de votre rendez-vous";
            case APPOINTMENT_REMINDER -> "Rappel de votre rendez-vous";
        };
        return new EmailMessage(d.to(), subject, greeting + body + "\n\nHeure de Tunis." + signature(d.practice())
                + "\n\nCe message a été envoyé automatiquement, merci de ne pas y répondre.");
    }

    private String format(Instant instant) {
        return instant == null ? "" : WHEN.format(instant.atZone(zone));
    }

    private static String signature(SettingsDto practice) {
        StringBuilder sb = new StringBuilder("\n\nCordialement,\n");
        String name = practice == null || practice.practiceName() == null ? "Le cabinet médical" : practice.practiceName();
        sb.append(name);
        if (practice != null && practice.practiceAddress() != null) {
            sb.append('\n').append(practice.practiceAddress());
        }
        if (practice != null && practice.practicePhone() != null) {
            sb.append("\nTél. : ").append(practice.practicePhone());
        }
        return sb.toString();
    }
}
