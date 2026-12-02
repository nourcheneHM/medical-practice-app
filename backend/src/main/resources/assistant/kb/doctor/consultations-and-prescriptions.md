---
id: doctor.consultations
title: Consultations, prescriptions, history and documents
module: records
audience: [doctor]
status: implemented
---

# Consultations, prescriptions, history and documents

In {{menu.patients}}, open a patient you follow. The medical tabs are only for doctors.

## Consultation
In {{tab.consultations}}, click {{btn.newConsultation}}: a draft is created (reason, diagnosis, clinical notes, summary for the patient). Only you see your drafts. Click {{btn.finalize}} when it is complete: colleagues and the patient can then see it (the patient never sees the clinical notes), and it can no longer be edited. To correct a finalized consultation, add an {{btn.addendum}}.
Saving a consultation does not change the appointment: mark it {{status.completed}} in the agenda.

## Prescription
On one of your consultations, click {{btn.prescription}}, add 1 to 30 medications (dosage, frequency, duration such as "7 days", instructions) and save. The patient sees it once the consultation is finalized. A prescription is never deleted: you can cancel your own.

## History and allergies
In {{tab.history}}, add history entries (allergy, medical, surgical or family history, current treatment). Allergies are shown in a red banner. An entry that no longer applies is set inactive; revisions are kept.

## Documents
In {{tab.documents}}, add a PDF, JPEG or PNG file (10 MB max.) with a category and a title. Documents are encrypted. You can withdraw the documents you added.
