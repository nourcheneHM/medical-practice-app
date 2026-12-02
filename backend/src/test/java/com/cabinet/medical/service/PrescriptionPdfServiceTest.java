package com.cabinet.medical.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.cabinet.medical.api.MedicalViews.PrescriptionItem;
import com.cabinet.scheduling.api.AppointmentViews.DoctorRef;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Wording of the printable prescription: patient age, item details, doctor name. */
class PrescriptionPdfServiceTest {

    private static final LocalDate ISSUED = LocalDate.of(2026, 12, 2);

    @Test
    void ageOnTheIssueDateInYearsThenMonths() {
        assertThat(PrescriptionPdfService.age(LocalDate.of(1990, 12, 2), ISSUED)).isEqualTo(", 36 ans");
        assertThat(PrescriptionPdfService.age(LocalDate.of(1990, 12, 3), ISSUED)).isEqualTo(", 35 ans");
        assertThat(PrescriptionPdfService.age(LocalDate.of(2024, 12, 2), ISSUED)).isEqualTo(", 2 ans");
        assertThat(PrescriptionPdfService.age(LocalDate.of(2025, 3, 15), ISSUED)).isEqualTo(", 20 mois");
        assertThat(PrescriptionPdfService.age(LocalDate.of(2026, 11, 20), ISSUED)).isEqualTo(", moins d'un mois");
        assertThat(PrescriptionPdfService.age(null, ISSUED)).isEmpty();
        assertThat(PrescriptionPdfService.age(LocalDate.of(2027, 1, 1), ISSUED)).isEmpty();
    }

    @Test
    void detailsJoinOnlyTheFilledParts() {
        assertThat(PrescriptionPdfService.details(new PrescriptionItem("A", "1 cp", "2/j", "7 jours", null)))
                .isEqualTo("1 cp · 2/j · 7 jours");
        assertThat(PrescriptionPdfService.details(new PrescriptionItem("A", " ", "3/j", null, "x")))
                .isEqualTo("3/j");
        assertThat(PrescriptionPdfService.details(new PrescriptionItem("A", null, null, null, null))).isEmpty();
    }

    @Test
    void doctorNameWithTitle() {
        assertThat(PrescriptionPdfService.doctorName(new DoctorRef(UUID.randomUUID(), "Sami", "Ben Ali", null)))
                .isEqualTo("Dr Sami Ben Ali");
        assertThat(PrescriptionPdfService.doctorName(null)).isEqualTo("Médecin");
    }
}
