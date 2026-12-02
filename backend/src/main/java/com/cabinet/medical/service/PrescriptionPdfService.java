package com.cabinet.medical.service;

import com.cabinet.common.pdf.PdfPage;
import com.cabinet.medical.api.MedicalViews.PrescriptionItem;
import com.cabinet.medical.domain.MedicalEnums.PrescriptionStatus;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import com.cabinet.settings.api.SettingsDto;
import com.cabinet.settings.stamp.PracticeStampService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * The printable prescription (approved 2 Dec. 2026), Apache PDFBox 3 through {@link PdfPage}: practice header, doctor,
 * issue date, patient name and age on the issue date (nothing else about the patient), the items, then the practice
 * stamp frozen at issue (V28) under « Signature et cachet du médecin ». A cancelled prescription is marked and
 * watermarked « ANNULÉE ». Same prescription and status: same bytes (fixed document id).
 */
@Service
public class PrescriptionPdfService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Room left for a handwritten signature when no stamp is printed. */
    static final float SIGNATURE_SPACE = 60;

    @Autowired
    private ZoneId zone;
    @Autowired
    private PracticeStampService stamps;

    /** What a prescription PDF prints. {@code practice}: live practice settings; {@code doctor}: the prescriber. */
    public record Content(UUID id, Instant issuedAt, PrescriptionStatus status, Instant cancelledAt, UUID stampId,
                          List<PrescriptionItem> items, DoctorRef doctor, String patientFirstName,
                          String patientLastName, LocalDate patientBirthDate, SettingsDto practice) {
    }

    public byte[] render(Content c) {
        LocalDate issued = c.issuedAt().atZone(zone).toLocalDate();
        boolean cancelled = c.status() == PrescriptionStatus.CANCELLED;
        PdfPage page = new PdfPage();
        SettingsDto practice = c.practice();
        page.practiceHeader(practice == null ? null : practice.practiceName(),
                practice == null ? null : practice.practiceAddress(),
                practice == null ? null : practice.practicePhone(), null);
        page.gap(4);
        page.rule();
        page.gap(6);
        page.rightLine("Le " + DATE.format(issued), PdfPage.REGULAR, 10);
        page.line(doctorName(c.doctor()), PdfPage.BOLD, 12);
        if (c.doctor() != null && c.doctor().specialty() != null && !c.doctor().specialty().isBlank()) {
            page.line(c.doctor().specialty(), PdfPage.REGULAR, 10);
        }
        page.gap(18);
        page.line("ORDONNANCE", PdfPage.BOLD, 18);
        page.gap(8);
        page.line("Patient : " + (c.patientFirstName() + " " + c.patientLastName()).strip()
                + age(c.patientBirthDate(), issued), PdfPage.REGULAR, 11);
        page.gap(16);
        int n = 1;
        for (PrescriptionItem item : c.items()) {
            page.keepTogether(48);
            page.line(n++ + ". " + item.medication(), PdfPage.BOLD, 11);
            String details = details(item);
            if (!details.isEmpty()) {
                page.wrapped(16, details, PdfPage.REGULAR, 10);
            }
            if (item.instructions() != null && !item.instructions().isBlank()) {
                for (String text : item.instructions().strip().split("\\R")) {
                    page.wrapped(16, text, PdfPage.REGULAR, 10);
                }
            }
            page.gap(8);
        }
        if (cancelled) {
            page.gap(6);
            page.line("Ordonnance annulée le " + date(c.cancelledAt()) + " : elle n'est plus valable.", PdfPage.BOLD, 11);
        }
        page.gap(18);
        page.keepTogether(PdfPage.STAMP_GAP + PdfPage.STAMP_MAX_HEIGHT + 20);
        page.rightLine("Signature et cachet du médecin", PdfPage.REGULAR, 10);
        byte[] stamp = c.stampId() == null ? null : stamps.content(c.stampId()).orElse(null);
        if (stamp != null) {
            page.stamp(stamp);   // the version active at issue, never the current one
        } else {
            page.gap(SIGNATURE_SPACE);
        }
        if (cancelled) {
            page.watermarkBehind("ANNULÉE");   // under the text: every word of the prescription stays readable
        }
        return page.save("prescription-" + c.id() + (cancelled ? "-cancelled" : ""));
    }

    /** « ordonnance-2026-12-02.pdf »: the issue date only, no name (the file may be shared with a pharmacy). */
    public String filename(Instant issuedAt) {
        return "ordonnance-" + issuedAt.atZone(zone).toLocalDate() + ".pdf";
    }

    static String doctorName(DoctorRef doctor) {
        if (doctor == null) {
            return "Médecin";
        }
        return ("Dr " + nullToEmpty(doctor.firstName()) + " " + nullToEmpty(doctor.lastName())).strip();
    }

    /** Dosage · frequency · duration, the parts that are filled in. */
    static String details(PrescriptionItem item) {
        List<String> parts = new ArrayList<>();
        for (String part : new String[] {item.dosage(), item.frequency(), item.duration()}) {
            if (part != null && !part.isBlank()) {
                parts.add(part.strip());
            }
        }
        return String.join(" · ", parts);
    }

    /** «, 34 ans » on the issue date; months under two years; nothing when the birth date is unknown. */
    static String age(LocalDate birthDate, LocalDate on) {
        if (birthDate == null || birthDate.isAfter(on)) {
            return "";
        }
        Period p = Period.between(birthDate, on);
        if (p.getYears() >= 2) {
            return ", " + p.getYears() + " ans";
        }
        int months = p.getYears() * 12 + p.getMonths();
        return months == 0 ? ", moins d'un mois" : ", " + months + " mois";
    }

    private String date(Instant instant) {
        return instant == null ? "" : DATE.format(instant.atZone(zone).toLocalDate());
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
