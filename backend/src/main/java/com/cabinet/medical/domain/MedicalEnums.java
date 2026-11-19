package com.cabinet.medical.domain;

/** Enumerations of the medical module (stored as text, checked by the database). */
public final class MedicalEnums {

    private MedicalEnums() {
    }

    public enum HistoryCategory { ALLERGY, MEDICAL_ANTECEDENT, SURGICAL_ANTECEDENT, FAMILY_ANTECEDENT, TREATMENT, OTHER }

    public enum EntryStatus { ACTIVE, INACTIVE }

    public enum ConsultationStatus { DRAFT, FINALIZED }

    /** The field an addendum corrects; patients only see addenda on patient-visible fields. */
    public enum AddendumField {
        REASON(true), NOTES(false), DIAGNOSIS(true), PATIENT_SUMMARY(true), GENERAL(false);

        private final boolean patientVisible;

        AddendumField(boolean patientVisible) {
            this.patientVisible = patientVisible;
        }

        public boolean isPatientVisible() {
            return patientVisible;
        }
    }

    public enum PrescriptionStatus { ACTIVE, CANCELLED }

    public enum DocumentCategory { LAB_RESULT, IMAGING, REPORT, PRESCRIPTION_SCAN, OTHER }

    public enum DocumentStatus { AVAILABLE, WITHDRAWN }

    public enum UploaderRole { DOCTOR, PATIENT }
}
