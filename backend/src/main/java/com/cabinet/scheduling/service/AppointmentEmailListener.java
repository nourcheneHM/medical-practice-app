package com.cabinet.scheduling.service;

import com.cabinet.common.mail.EmailSender;
import com.cabinet.patient.domain.Patient;
import com.cabinet.patient.domain.PatientRepository;
import com.cabinet.scheduling.api.AppointmentViews;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import com.cabinet.scheduling.domain.Appointment;
import com.cabinet.scheduling.domain.AppointmentRepository;
import com.cabinet.settings.service.SettingsService;
import com.cabinet.user.domain.UserAccount;
import com.cabinet.user.domain.UserAccountRepository;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends appointment confirmation e-mails after the operation has committed, off the request thread: an e-mail problem
 * can never roll back or change the result of the appointment operation. Failures are logged with the appointment id
 * and the error type only (no address, no names). No retries until the Phase 5 notification system.
 */
@Component
public class AppointmentEmailListener {

    private static final Logger log = LoggerFactory.getLogger(AppointmentEmailListener.class);

    private final AppointmentRepository appointments;
    private final PatientRepository patients;
    private final UserAccountRepository users;
    private final AppointmentViews views;
    private final SettingsService settings;
    private final AppointmentEmailComposer composer;
    private final EmailSender sender;
    private final TransactionTemplate tx;

    public AppointmentEmailListener(AppointmentRepository appointments, PatientRepository patients,
                                    UserAccountRepository users, AppointmentViews views, SettingsService settings,
                                    AppointmentEmailComposer composer, EmailSender sender, TransactionTemplate tx) {
        this.appointments = appointments;
        this.patients = patients;
        this.users = users;
        this.views = views;
        this.settings = settings;
        this.composer = composer;
        this.sender = sender;
        this.tx = tx;
    }

    @Async
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAppointmentChange(AppointmentEmailEvent event) {
        try {
            AppointmentEmailComposer.Details details = tx.execute(status -> details(event));
            if (details == null) {
                log.debug("Appointment {}: no e-mail address, nothing sent", event.appointmentId());
                return;
            }
            sender.send(composer.compose(event.kind(), details));
        } catch (RuntimeException e) {
            log.warn("Appointment e-mail {} for appointment {} could not be sent: {}", event.kind(),
                    event.appointmentId(), e.getClass().getSimpleName());
        }
    }

    private AppointmentEmailComposer.Details details(AppointmentEmailEvent event) {
        Appointment a = appointments.findById(event.appointmentId()).orElseThrow();
        Patient patient = patients.findById(a.getPatientId()).orElseThrow();
        String to = patient.getEmail();
        if (to == null && patient.getUserId() != null) {
            to = users.findById(patient.getUserId()).map(UserAccount::getEmail).orElse(null);
        }
        if (to == null) {
            return null;
        }
        Set<UUID> doctorIds = new HashSet<>();
        doctorIds.add(a.getDoctorId());
        if (event.previousDoctorId() != null) {
            doctorIds.add(event.previousDoctorId());
        }
        Map<UUID, DoctorRef> doctors = views.doctors(doctorIds);
        return new AppointmentEmailComposer.Details(to, patient.getFirstName(), name(doctors.get(a.getDoctorId())),
                a.getStartAt(), event.previousDoctorId() == null ? null : name(doctors.get(event.previousDoctorId())),
                event.previousStartAt(), settings.get());
    }

    private static String name(DoctorRef doctor) {
        return doctor == null ? "votre médecin" : "le Dr " + doctor.firstName() + " " + doctor.lastName();
    }
}
