import { isMock } from "../config";
import type {
  Appointment, AppointmentStatus, AppointmentType, AuditEntry, Availability, Consent, ConsentType, Consultation,
  DataSubjectRequest, Doctor, DocumentCategory, DsrType, Invoice, InvoiceLine, InvoiceStatus, Kpis, MedicalDocument,
  MedicalRecord, NotificationItem, NotificationStatus, Patient, PaymentMethod, PracticeSettings, ReminderRule, Role,
  Session, Slot, StaffAccount, TimeOff, User,
} from "../types/domain";
import { liveApi } from "./live";
import { mockApi } from "./mock/mockApi";

export interface RegisterInput {
  firstName: string;
  lastName: string;
  email: string;
  password: string;
  phone?: string;
  dateOfBirth: string;
  consentAccepted: boolean;
}

export interface PatientInput {
  firstName: string;
  lastName: string;
  dateOfBirth: string;
  gender?: Patient["gender"];
  phone?: string;
  email?: string;
  address?: string;
  emergencyContact?: string;
}

export interface ConsultationInput {
  appointmentId?: string | null;
  reason?: string;
  notes?: string;
  diagnosis?: string;
  prescription?: Consultation["prescription"];
}

export interface AgendaQuery {
  from: string;
  to: string;
  doctorId?: string;
}

export interface AuditQuery {
  action?: string;
  actor?: string;
  patientId?: string;
  limit?: number;
}

export interface StaffInput {
  firstName: string;
  lastName: string;
  email: string;
  phone?: string;
  role: Exclude<Role, "PATIENT">;
  specialty?: string;
}

/**
 * Everything the pages need from the backend. Two implementations:
 * - liveApi: REST calls to the Spring Boot backend (endpoints listed in docs/API-CONTRACT.md);
 * - mockApi: synthetic data in the browser, with the same access rules as the backend.
 * Pages never know which one they use.
 */
export interface Api {
  // authentication (FR-5)
  login(email: string, password: string): Promise<Session>;
  logout(): Promise<void>;
  restoreSession(): Promise<Session | null>;
  register(input: RegisterInput): Promise<void>;
  verifyEmail(token: string): Promise<void>;
  forgotPassword(email: string): Promise<void>;
  resetPassword(token: string, newPassword: string): Promise<void>;
  /** Sends the Firebase ID token obtained after the OTP (services/phoneAuth.ts); the backend verifies it with Firebase. */
  verifyPhone(firebaseIdToken: string): Promise<void>;

  // scheduling (FR-1)
  listDoctors(): Promise<Doctor[]>;
  listAppointmentTypes(): Promise<AppointmentType[]>;
  getSlots(doctorId: string, typeId: string, fromDate: string, days: number): Promise<Slot[]>;
  book(input: { doctorId: string; typeId: string; start: string; patientId?: string }): Promise<Appointment>;
  myAppointments(): Promise<Appointment[]>;
  agenda(q: AgendaQuery): Promise<Appointment[]>;
  cancelAppointment(id: string, reason?: string): Promise<Appointment>;
  rescheduleAppointment(id: string, newStart: string): Promise<Appointment>;
  setAppointmentStatus(id: string, status: AppointmentStatus): Promise<Appointment>;
  getAvailability(doctorId: string): Promise<Availability[]>;
  saveAvailability(doctorId: string, rows: Omit<Availability, "id" | "doctorId">[]): Promise<Availability[]>;
  listTimeOff(doctorId: string): Promise<TimeOff[]>;
  addTimeOff(doctorId: string, input: Omit<TimeOff, "id" | "doctorId">): Promise<TimeOff>;
  deleteTimeOff(doctorId: string, id: string): Promise<void>;

  // patients and records (FR-2)
  searchPatients(q: string): Promise<Patient[]>;
  getPatient(id: string): Promise<Patient>;
  createPatient(input: PatientInput): Promise<Patient>;
  updatePatient(id: string, input: PatientInput): Promise<Patient>;
  myPatientFile(): Promise<Patient>;
  getMedicalRecord(patientId: string): Promise<MedicalRecord>;
  updateMedicalRecord(patientId: string, input: Omit<MedicalRecord, "patientId" | "updatedAt">): Promise<MedicalRecord>;
  listConsultations(patientId: string): Promise<Consultation[]>;
  addConsultation(patientId: string, input: ConsultationInput): Promise<Consultation>;
  listDocuments(patientId: string): Promise<MedicalDocument[]>;
  myDocuments(): Promise<MedicalDocument[]>;
  uploadDocument(patientId: string, file: File, category: DocumentCategory, shareWithPatient: boolean): Promise<MedicalDocument>;
  myConsents(): Promise<Consent[]>;
  setConsent(type: ConsentType, granted: boolean): Promise<Consent[]>;
  requestData(type: DsrType): Promise<DataSubjectRequest>;
  myRequests(): Promise<DataSubjectRequest[]>;
  listRequests(): Promise<DataSubjectRequest[]>;
  handleRequest(id: string, outcome: "COMPLETED" | "REJECTED"): Promise<DataSubjectRequest>;

  // billing (FR-4)
  listInvoices(filter?: { status?: InvoiceStatus; patientId?: string }): Promise<Invoice[]>;
  myInvoices(): Promise<Invoice[]>;
  createInvoice(input: { patientId: string; doctorId: string; consultationId?: string | null; lines: InvoiceLine[]; dueInDays: number }): Promise<Invoice>;
  issueInvoice(id: string): Promise<Invoice>;
  recordPayment(id: string, amount: number, method: Exclude<PaymentMethod, "ONLINE">): Promise<Invoice>;
  startOnlinePayment(id: string): Promise<{ checkoutUrl: string }>;
  /** Mock only: stands in for Stripe's hosted checkout and its webhook (a test card that succeeds or is declined). */
  confirmDemoPayment(id: string, outcome?: "SUCCEEDED" | "FAILED"): Promise<Invoice>;

  // notifications (FR-3)
  listNotifications(status?: NotificationStatus): Promise<NotificationItem[]>;

  // administration (FR-5)
  listUsers(): Promise<StaffAccount[]>;
  createUser(input: StaffInput): Promise<StaffAccount>;
  updateUser(id: string, patch: { role?: Role; enabled?: boolean }): Promise<StaffAccount>;
  unlockUser(id: string): Promise<StaffAccount>;
  auditLog(q: AuditQuery): Promise<AuditEntry[]>;
  getSettings(): Promise<PracticeSettings>;
  saveSettings(s: PracticeSettings): Promise<PracticeSettings>;
  getReminderRules(): Promise<ReminderRule[]>;
  saveReminderRules(rules: Omit<ReminderRule, "id">[]): Promise<ReminderRule[]>;

  // analytics (FR-5.6): aggregates only
  kpis(): Promise<Kpis>;
}

export const api: Api = isMock ? mockApi : liveApi;
export type { User };
