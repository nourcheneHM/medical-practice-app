// Domain types. Enumerations match the CHECK constraints of the Flyway schema (backend/src/main/resources/db/migration).

export type Role = "PATIENT" | "DOCTOR" | "SECRETARY" | "ADMIN";
export const STAFF_ROLES: Role[] = ["DOCTOR", "SECRETARY", "ADMIN"];

/** Matches UserDto of the auth module. */
export interface User {
  id: string;
  email: string;
  firstName: string;
  lastName: string;
  role: Role;
}

export interface Session {
  accessToken: string;
  expiresIn: number;
  user: User;
}

export interface StaffAccount extends User {
  phone?: string;
  enabled: boolean;
  emailVerified: boolean;
  lockedUntil?: string | null;
  lastLoginAt?: string | null;
  createdAt: string;
}

export interface Doctor {
  id: string;
  userId: string;
  firstName: string;
  lastName: string;
  specialty: string;
  defaultFee: number;
  active: boolean;
}

export type Gender = "FEMALE" | "MALE" | "OTHER";

export interface Patient {
  id: string;
  userId?: string | null;
  firstName: string;
  lastName: string;
  dateOfBirth: string; // yyyy-mm-dd
  gender?: Gender;
  phone?: string;
  phoneVerified?: boolean;
  email?: string;
  address?: string;
  emergencyContact?: string;
  /** Never sent in clear by the API: masked, e.g. "•••• 4821". */
  nationalIdMasked?: string;
  anonymized: boolean;
  createdAt: string;
}

export interface AppointmentType {
  id: string;
  name: string;
  durationMinutes: number;
  price: number;
  color: string;
  active: boolean;
}

export type AppointmentStatus = "SCHEDULED" | "CONFIRMED" | "COMPLETED" | "CANCELLED" | "NO_SHOW";
export type Channel = "ONLINE" | "STAFF";

export interface Appointment {
  id: string;
  patientId: string;
  patientName: string;
  doctorId: string;
  doctorName: string;
  typeId: string;
  typeName: string;
  start: string; // ISO instant (UTC)
  end: string;
  status: AppointmentStatus;
  channel: Channel;
  cancellationReason?: string;
  tags?: string[];
}

export interface Slot {
  doctorId: string;
  start: string;
  end: string;
}

export interface Availability {
  id: string;
  doctorId: string;
  dayOfWeek: number; // ISO 1 = Monday
  startTime: string; // HH:mm
  endTime: string;
  breakStart?: string | null;
  breakEnd?: string | null;
}

export interface TimeOff {
  id: string;
  doctorId: string;
  start: string;
  end: string;
  reason?: string;
}

export interface MedicalRecord {
  patientId: string;
  bloodType?: string;
  allergies?: string;
  medicalHistory?: string;
  chronicConditions?: string;
  updatedAt: string;
}

export interface PrescriptionItem {
  medication: string;
  dosage?: string;
  frequency?: string;
  durationDays?: number;
}

export interface Consultation {
  id: string;
  patientId: string;
  doctorId: string;
  doctorName: string;
  appointmentId?: string | null;
  date: string;
  reason?: string;
  notes?: string;
  diagnosis?: string;
  prescription?: { instructions?: string; items: PrescriptionItem[] } | null;
}

export type DocumentCategory = "LAB_RESULT" | "SCAN" | "REPORT" | "OTHER";

export interface MedicalDocument {
  id: string;
  patientId: string;
  consultationId?: string | null;
  fileName: string;
  contentType: string;
  sizeBytes: number;
  category: DocumentCategory;
  uploadedBy: string;
  uploadedAt: string;
  sharedWithPatient: boolean;
}

export type InvoiceStatus = "DRAFT" | "SENT" | "PAID" | "PARTIALLY_PAID" | "OVERDUE" | "CANCELLED";
export type PaymentMethod = "CASH" | "CARD" | "TRANSFER" | "ONLINE";
export type PaymentStatus = "PENDING" | "SUCCEEDED" | "FAILED" | "REFUNDED";

export interface InvoiceLine {
  description: string;
  quantity: number;
  unitPrice: number;
}

export interface Payment {
  id: string;
  amount: number;
  method: PaymentMethod;
  status: PaymentStatus;
  paidAt?: string | null;
}

export interface Invoice {
  id: string;
  number?: string | null;
  patientId: string;
  patientName: string;
  doctorId: string;
  doctorName: string;
  consultationId?: string | null;
  issueDate?: string | null;
  dueDate?: string | null;
  status: InvoiceStatus;
  lines: InvoiceLine[];
  total: number;
  paid: number;
  currency: "TND";
  payments: Payment[];
}

export type NotificationType = "CONFIRMATION" | "REMINDER" | "FOLLOW_UP" | "CANCELLATION" | "WAITING_LIST" | "RECEIPT";
export type NotificationChannel = "EMAIL" | "SMS";
export type NotificationStatus = "PENDING" | "SENT" | "FAILED";

export interface NotificationItem {
  id: string;
  patientId: string;
  patientName: string;
  appointmentId?: string | null;
  type: NotificationType;
  channel: NotificationChannel;
  status: NotificationStatus;
  recipient: string;
  scheduledAt: string;
  sentAt?: string | null;
  retryCount: number;
  lastError?: string | null;
}

export type AuditAction = "READ" | "CREATE" | "UPDATE" | "DELETE" | "EXPORT" | "LOGIN" | "LOGIN_FAILED" | "ACCESS_DENIED" | "ANALYTICS_QUERY";

export interface AuditEntry {
  id: string;
  occurredAt: string;
  actorId?: string | null;
  actorName?: string | null;
  actorRole?: Role | null;
  action: AuditAction;
  entityType: string;
  entityId?: string | null;
  patientId?: string | null;
  success: boolean;
  details?: Record<string, string>;
}

export type ConsentType = "DATA_PROCESSING" | "EMAIL_REMINDERS" | "SMS_REMINDERS";

export interface Consent {
  type: ConsentType;
  granted: boolean;
  policyVersion: string;
  at: string;
}

export type DsrType = "EXPORT" | "ERASURE";
export type DsrStatus = "PENDING" | "COMPLETED" | "REJECTED";

export interface DataSubjectRequest {
  id: string;
  patientId: string;
  patientName: string;
  type: DsrType;
  status: DsrStatus;
  requestedAt: string;
  completedAt?: string | null;
}

export interface PracticeSettings {
  practiceName: string;
  timezone: string;
  cancellationDeadlineHours: number;
  retentionYears: number;
  sessionTimeoutMinutes: number;
}

export interface ReminderRule {
  id: string;
  offsetMinutes: number;
  channel: NotificationChannel;
  active: boolean;
}

/** Aggregated indicators only: no names, no medical content (FR-5.6, FR-6.4). */
export interface Kpis {
  appointmentsToday: number;
  slotsToday: number;
  noShowRate30: number;
  noShowRatePrev30: number;
  occupancyWeek: number;
  occupancyPrevWeek: number;
  revenueMonth: number;
  overdueInvoices: number;
  unpaidAmount: number;
}
