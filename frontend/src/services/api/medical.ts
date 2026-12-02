import { http } from "../http";
import type {
  AccessLogEntry, AddendumField, AuditPage, Consultation, ConsultationInput, ConsultationRevision, DocumentCategory, HistoryCategory, HistoryEntry,
  HistoryRevision, HistoryStatus, MedicalDocument, MedicalRecord, Page, PatientConsultation, PatientDocument, PatientHistoryEntry,
  PatientMedicalRecord, Prescription, PrescriptionItem,
} from "../../types/domain";

/** Largest upload accepted by the backend (413 DOCUMENT_TOO_LARGE above). */
export const MAX_DOCUMENT_BYTES = 10 * 1024 * 1024;
export const ALLOWED_DOCUMENT_TYPES = ["application/pdf", "image/jpeg", "image/png"];

function documentForm(file: File, category: DocumentCategory, title: string): FormData {
  const form = new FormData();
  form.append("file", file);
  form.append("category", category);
  form.append("title", title);
  return form;
}

/** Medical record of a patient, DOCTOR only (404 = not or no longer authorized). */
export const medicalApi = {
  record: (patientId: string) => http<MedicalRecord>(`/patients/${patientId}/medical-record`),
  history: (patientId: string) => http<HistoryEntry[]>(`/patients/${patientId}/history-entries`),
  addHistory: (patientId: string, category: HistoryCategory, content: string) => http<HistoryEntry>(`/patients/${patientId}/history-entries`, { body: { category, content } }),
  updateHistory: (id: string, input: { category: HistoryCategory; content: string; status: HistoryStatus }) => http<HistoryEntry>(`/history-entries/${id}`, { method: "PUT", body: input }),
  historyRevisions: (id: string) => http<HistoryRevision[]>(`/history-entries/${id}/revisions`),

  consultations: (patientId: string, page = 0, size = 20) => http<Page<Consultation>>(`/patients/${patientId}/consultations`, { query: { page, size } }),
  createConsultation: (patientId: string, input: ConsultationInput) => http<Consultation>(`/patients/${patientId}/consultations`, { body: input }),
  updateConsultation: (id: string, input: Omit<ConsultationInput, "appointmentId">) => http<Consultation>(`/consultations/${id}`, { method: "PUT", body: input }),
  finalize: (id: string) => http<Consultation>(`/consultations/${id}/finalize`, { method: "POST" }),
  addAddendum: (id: string, field: AddendumField, content: string) => http<Consultation>(`/consultations/${id}/addenda`, { body: { field, content } }),
  consultationRevisions: (id: string) => http<ConsultationRevision[]>(`/consultations/${id}/revisions`),

  prescriptions: (patientId: string, page = 0, size = 20) => http<Page<Prescription>>(`/patients/${patientId}/prescriptions`, { query: { page, size } }),
  prescribe: (consultationId: string, items: PrescriptionItem[]) => http<Prescription>(`/consultations/${consultationId}/prescriptions`, { body: { items } }),
  cancelPrescription: (id: string) => http<Prescription>(`/prescriptions/${id}/cancel`, { method: "PATCH" }),
  /** Printable prescription (PDF), for FilePreview; a cancelled one is watermarked « ANNULÉE ». */
  prescriptionPdfPath: (id: string) => `/prescriptions/${id}/pdf`,

  documents: (patientId: string, page = 0, size = 20) => http<Page<MedicalDocument>>(`/patients/${patientId}/documents`, { query: { page, size } }),
  upload: (patientId: string, file: File, category: DocumentCategory, title: string) =>
    http<MedicalDocument>(`/patients/${patientId}/documents`, { body: documentForm(file, category, title) }),
  withdraw: (id: string) => http<MedicalDocument>(`/documents/${id}/withdraw`, { method: "PATCH" }),
};

/** The patient's own record (`/patients/me/...`): finalized consultations only, no clinical notes. */
export const myRecordApi = {
  record: () => http<PatientMedicalRecord>("/patients/me/medical-record"),
  history: () => http<PatientHistoryEntry[]>("/patients/me/history-entries"),
  consultations: (page = 0, size = 20) => http<Page<PatientConsultation>>("/patients/me/consultations", { query: { page, size } }),
  prescriptions: (page = 0, size = 20) => http<Page<Prescription>>("/patients/me/prescriptions", { query: { page, size } }),
  /** Printable prescription (PDF), own active prescriptions only (404 for a cancelled one). */
  prescriptionPdfPath: (id: string) => `/patients/me/prescriptions/${id}/pdf`,
  documents: (page = 0, size = 20) => http<Page<PatientDocument>>("/patients/me/documents", { query: { page, size } }),
  upload: (file: File, category: DocumentCategory, title: string) => http<PatientDocument>("/patients/me/documents", { body: documentForm(file, category, title) }),
  withdraw: (id: string) => http<PatientDocument>(`/patients/me/documents/${id}/withdraw`, { method: "PATCH" }),
  /** Who accessed my record: range ≤ 366 days, size ≤ 200. */
  accessLog: (q: { from: string; to: string; page?: number; size?: number }) => http<AuditPage<AccessLogEntry>>("/patients/me/access-log", { query: q }),
};
