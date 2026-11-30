import { http } from "../http";
import type {
  Assignment, Doctor, Page, PatientAdminView, PatientAssignmentView, PatientDoctorView, PatientInput, PatientOwnView, PatientSecretaryView, PatientView, PendingLink,
} from "../../types/domain";

/** Doctors. `{doctor}` path parameters accept an id or `me`. */
export const doctorsApi = {
  list: () => http<Doctor[]>("/doctors"),
  get: (id: string) => http<Doctor>(`/doctors/${id}`),
  me: () => http<Doctor>("/doctors/me"),
  /** DOCTOR: own specialty only (the appointment duration is set by an admin); null or blank clears it. */
  updateMe: (specialty: string | null) => http<Doctor>("/doctors/me", { method: "PUT", body: { specialty } }),
  /** ADMIN: duration 10–120, multiple of 5. */
  update: (id: string, input: { specialty?: string | null; appointmentDurationMinutes: number }) => http<Doctor>(`/doctors/${id}`, { method: "PUT", body: input }),
  /** DOCTOR: authorized, active patients only. */
  myPatients: (q: { q?: string; page?: number; size?: number }) => http<Page<PatientDoctorView>>("/doctors/me/patients", { query: q }),
};

/** Patient files. The view returned depends on the caller's role (api-phase2.md). */
export const patientsApi = {
  /** SECRETARY: `active` true by default; false = archived files. */
  list: (q: { q?: string; active?: boolean; page?: number; size?: number }) => http<Page<PatientSecretaryView>>("/patients", { query: q }),
  get: (id: string) => http<PatientView>(`/patients/${id}`),
  create: (input: PatientInput & { consentRecorded: true }) => http<PatientSecretaryView>("/patients", { body: input }),
  update: (id: string, input: PatientInput) => http<PatientSecretaryView>(`/patients/${id}`, { method: "PUT", body: input }),
  setActive: (id: string, active: boolean) => http<PatientSecretaryView>(`/patients/${id}/active`, { method: "PATCH", body: { active } }),
  /** PATIENT: 409 PATIENT_PROFILE_PENDING while the account waits for the practice. */
  me: () => http<PatientOwnView>("/patients/me"),
  updateMe: (input: { phone: string | null; addressLine: string | null; city: string | null; postalCode: string | null }) => http<PatientOwnView>("/patients/me", { method: "PUT", body: input }),
};

/** ADMIN: patient search, doctor–patient assignments, account-link queue. */
export const adminPeopleApi = {
  /** Account linking: includes the masked e-mail (helps avoid a wrong link). */
  patients: (q: { q?: string; active?: boolean; page?: number; size?: number }) => http<Page<PatientAdminView>>("/admin/patients", { query: q }),
  /** Assignments (OBS-19): the same search, without any e-mail. */
  assignmentPatients: (q: { q?: string; active?: boolean; page?: number; size?: number }) => http<Page<PatientAssignmentView>>("/assignments/patients", { query: q }),
  assignments: (q: { doctorId?: string; patientId?: string; active?: boolean; page?: number; size?: number }) => http<Page<Assignment>>("/assignments", { query: q }),
  assign: (doctorId: string, patientId: string) => http<Assignment>("/assignments", { body: { doctorId, patientId } }),
  revoke: (id: string) => http<Assignment>(`/assignments/${id}/revoke`, { method: "PATCH" }),
  pendingLinks: (q: { page?: number; size?: number }) => http<Page<PendingLink>>("/patient-links", { query: q }),
  link: (userId: string, patientId: string) => http<PatientAdminView>(`/patient-links/${userId}/link`, { body: { patientId } }),
  createProfile: (userId: string, confirmDuplicate = false) => http<PatientAdminView>(`/patient-links/${userId}/create-profile`, { body: { confirmDuplicate } }),
};
