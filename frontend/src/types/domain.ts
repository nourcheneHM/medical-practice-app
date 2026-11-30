// Shapes of the backend API (/api/v1), copied from its OpenAPI document. Ids are UUID strings; instants are ISO-8601
// UTC strings; dates (birth, service, export periods) are YYYY-MM-DD; money is a decimal STRING ("120.500"), never a number.

export type Role = "PATIENT" | "DOCTOR" | "SECRETARY" | "ADMIN";
export const STAFF_ROLES: Role[] = ["DOCTOR", "SECRETARY", "ADMIN"];

export interface User {
  id: string;
  email: string;
  firstName: string;
  lastName: string;
  role: Role;
  phone: string | null;
  phoneVerified: boolean;
  emailVerified: boolean;
  enabled: boolean;
  mustChangePassword: boolean;
  passwordSet: boolean;
  createdAt: string;
}

export interface LoginResponse {
  accessToken: string;
  tokenType: "Bearer";
  expiresAt: string;
  user: User;
}

export interface AccessTokenResponse {
  accessToken: string;
  tokenType: "Bearer";
  expiresAt: string;
}

/** Paged list (api-conventions.md): page from 0. */
export interface Page<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/** Audit page: no totalPages (compute it from totalElements). /audit and /patients/me/access-log. */
export interface AuditPage<T> {
  content: T[];
  page: number;
  size: number;
  totalElements: number;
}

/** OBS-30: the active practice stamp (metadata; the image is fetched separately, admin only). */
export interface PracticeStamp {
  id: string;
  widthPx: number;
  heightPx: number;
  sizeBytes: number;
  uploadedAt: string;
  uploadedById: string;
  uploadedByName: string;
}

export interface Settings {
  practiceName: string | null;
  practiceAddress: string | null;
  practicePhone: string | null;
  practiceTaxId: string | null;
  invoiceFooter: string | null;
}

// ---------------------------------------------------------------- doctors and patients (Phase 2)

export interface DoctorRef {
  id: string;
  firstName: string;
  lastName: string;
  specialty: string | null;
}

export interface Doctor extends DoctorRef {
  appointmentDurationMinutes: number;
}

export interface PatientBase {
  id: string;
  fileNumber: string;
  firstName: string;
  lastName: string;
  birthDate: string;
}

export interface PatientContact {
  phone: string | null;
  email: string | null;
  addressLine: string | null;
  city: string | null;
  postalCode: string | null;
}

export interface PatientSecretaryView extends PatientBase, PatientContact {
  active: boolean;
  linked: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface PatientOwnView extends PatientBase, PatientContact {
  active: boolean;
}

export type PatientDoctorView = PatientBase;

/** Assignments only (OBS-19, approved C5): no e-mail, not even masked, and no account-link flag. */
export interface PatientAssignmentView extends PatientBase {
  active: boolean;
}

export interface PatientAdminView extends PatientBase {
  maskedEmail: string | null;
  active: boolean;
  linked: boolean;
}

/** GET /patients/{id}: the fields depend on the caller's role. */
export type PatientView = PatientBase & Partial<PatientContact> & { active?: boolean; linked?: boolean; createdAt?: string; updatedAt?: string };

export interface PatientInput {
  firstName: string;
  lastName: string;
  birthDate: string;
  phone?: string | null;
  email?: string | null;
  addressLine?: string | null;
  city?: string | null;
  postalCode?: string | null;
  confirmDuplicate?: boolean;
}

export interface Assignment {
  id: string;
  doctor: DoctorRef;
  patient: PatientAssignmentView;
  active: boolean;
  assignedAt: string;
  assignedBy: string | null;
  revokedAt: string | null;
  revokedBy: string | null;
}

export interface PendingLink {
  requestId: string;
  reason: "AMBIGUOUS_MATCH" | "MISSING_BIRTH_DATE";
  createdAt: string;
  account: { userId: string; firstName: string; lastName: string; birthDate: string | null; maskedEmail: string | null };
  candidates: PatientAdminView[];
}

// ---------------------------------------------------------------- scheduling (Phase 3)

export type AppointmentStatus = "PLANIFIE" | "CONFIRME" | "TERMINE" | "ANNULE" | "ABSENT";

export interface AppointmentPatientRef {
  id: string;
  fileNumber: string;
  firstName: string;
  lastName: string;
  birthDate?: string;
}

/** View by role: `patient` is absent for patients. */
export interface Appointment {
  id: string;
  start: string;
  end: string;
  status: AppointmentStatus;
  doctor: DoctorRef;
  patient?: AppointmentPatientRef;
}

export interface Slot {
  start: string;
  end: string;
}

export interface WorkingInterval {
  dayOfWeek: number; // 1 = Monday … 7 = Sunday
  startTime: string; // "08:00"
  endTime: string;
}

export interface Unavailability {
  id: string;
  doctorId: string;
  startAt: string;
  endAt: string;
}

export interface AppointmentChange {
  changeType: "CREATED" | "RESCHEDULED" | "STATUS_CHANGED";
  changedAt: string;
  changedBy: string | null;
  previous: { doctorId: string; start: string; end: string; status: AppointmentStatus } | null;
  next: { doctorId: string; start: string; end: string; status: AppointmentStatus } | null;
}

// ---------------------------------------------------------------- medical (Phase 4)

export type HistoryCategory = "ALLERGY" | "MEDICAL_ANTECEDENT" | "SURGICAL_ANTECEDENT" | "FAMILY_ANTECEDENT" | "TREATMENT" | "OTHER";
export type HistoryStatus = "ACTIVE" | "INACTIVE";
export type AddendumField = "REASON" | "NOTES" | "DIAGNOSIS" | "PATIENT_SUMMARY" | "GENERAL";
export type DocumentCategory = "LAB_RESULT" | "IMAGING" | "REPORT" | "PRESCRIPTION_SCAN" | "OTHER";

export interface HistoryEntry {
  id: string;
  category: HistoryCategory;
  content: string;
  status: HistoryStatus;
  createdAt: string;
  createdBy: string | null;
  updatedAt: string;
  updatedBy: string | null;
}

export interface HistoryRevision {
  revision: number;
  category: HistoryCategory;
  content: string;
  status: HistoryStatus;
  changedBy: string | null;
  changedAt: string;
}

export interface Addendum {
  id: string;
  field: AddendumField;
  content: string;
  authorId: string;
  createdAt: string;
}

export interface Consultation {
  id: string;
  patientId: string;
  doctor: DoctorRef;
  appointmentId: string | null;
  consultedAt: string;
  reason: string | null;
  notes: string | null;
  diagnosis: string | null;
  patientSummary: string | null;
  status: "DRAFT" | "FINALIZED";
  finalizedAt: string | null;
  addenda: Addendum[];
  createdAt: string;
  updatedAt: string;
}

export interface ConsultationInput {
  appointmentId?: string | null;
  consultedAt?: string | null;
  reason?: string | null;
  notes?: string | null;
  diagnosis?: string | null;
  patientSummary?: string | null;
}

export interface ConsultationRevision {
  revision: number;
  reason: string | null;
  notes: string | null;
  diagnosis: string | null;
  patientSummary: string | null;
  changedBy: string | null;
  changedAt: string;
}

export interface PrescriptionItem {
  medication: string;
  dosage?: string | null;
  frequency?: string | null;
  duration?: string | null;
  instructions?: string | null;
}

export interface Prescription {
  id: string;
  consultationId: string;
  patientId: string;
  doctor: DoctorRef;
  issuedAt: string;
  items: PrescriptionItem[];
  status: "ACTIVE" | "CANCELLED";
  cancelledAt: string | null;
}

export interface MedicalDocument {
  id: string;
  patientId: string;
  category: DocumentCategory;
  title: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  uploadedAt: string;
  uploaderRole: "DOCTOR" | "PATIENT";
  uploadedBy: string | null;
  status: "AVAILABLE" | "WITHDRAWN";
  withdrawnAt: string | null;
}

export interface MedicalRecord {
  patientId: string;
  historyEntries: HistoryEntry[];
  consultations: Consultation[];
  prescriptions: Prescription[];
  documents: MedicalDocument[];
}

/** Patient views: no clinical notes, no drafts, no withdrawn documents. */
export interface PatientHistoryEntry {
  id: string;
  category: HistoryCategory;
  content: string;
  status: HistoryStatus;
  updatedAt: string;
}

export interface PatientConsultation {
  id: string;
  consultedAt: string;
  doctor: DoctorRef;
  reason: string | null;
  diagnosis: string | null;
  patientSummary: string | null;
  addenda: { field: AddendumField; content: string; createdAt: string }[];
}

export interface PatientDocument {
  id: string;
  category: DocumentCategory;
  title: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  uploadedAt: string;
  uploaderRole: "DOCTOR" | "PATIENT";
  uploadedByMe: boolean;
}

export interface PatientMedicalRecord {
  historyEntries: PatientHistoryEntry[];
  consultations: PatientConsultation[];
  prescriptions: Prescription[];
  documents: PatientDocument[];
}

export interface AccessLogEntry {
  occurredAt: string;
  action: string;
  targetType: string;
  actorRole: string;
  actorName: string;
}

export interface AdminAuditEntry {
  occurredAt: string;
  actorId: string | null;
  actorRole: string | null;
  action: string;
  targetType: string;
  targetId: string | null;
  patientId: string | null;
}

// ---------------------------------------------------------------- notifications (Phase 5)

export type NotificationType = "APPOINTMENT_BOOKED" | "APPOINTMENT_CANCELLED" | "APPOINTMENT_RESCHEDULED" | "APPOINTMENT_REMINDER";
export type NotificationStatus = "PENDING" | "SENDING" | "SENT" | "FAILED" | "SKIPPED" | "CANCELLED";
export type SkipReason = "NO_RECIPIENT" | "APPOINTMENT_CHANGED" | "TOO_LATE";

export interface NotificationView {
  id: string;
  type: NotificationType;
  status: NotificationStatus;
  attempts: number;
  scheduledFor: string | null;
  sentAt: string | null;
  lastErrorType: string | null;
  skipReason: SkipReason | null;
  resendOf: string | null;
  createdAt: string;
}

export interface NotificationListItem extends NotificationView {
  appointmentId: string;
  startAt: string;
  patient: AppointmentPatientRef;
}

// ---------------------------------------------------------------- billing (Phase 6)

export type InvoiceStatus = "DRAFT" | "ISSUED" | "PAID" | "CANCELLED";
export type PaymentState = "UNPAID" | "PARTIALLY_PAID" | "PAID";
export type PaymentMethod = "CASH" | "CHEQUE" | "CARD_TERMINAL" | "BANK_TRANSFER" | "STRIPE_CHECKOUT";
export type DeskMethod = Exclude<PaymentMethod, "STRIPE_CHECKOUT">;
export type PaymentStatus = "VALID" | "CORRECTED";

export interface BillingItem {
  id: string;
  label: string;
  unitPrice: string;
  active: boolean;
  updatedAt: string;
}

export interface LineInput {
  itemId: string;
  quantity: number;
  unitPrice?: string;
}

export interface Line {
  id: string;
  position: number;
  itemId: string | null;
  label: string;
  quantity: number;
  unitPrice: string;
  lineTotal: string;
}

export interface Correction {
  id: string;
  correctedAt: string;
  correctedBy: string | null;
  reason: string;
}

export interface Payment {
  id: string;
  method: PaymentMethod;
  amount: string;
  currency: string;
  paidAt: string;
  reference: string | null;
  balanceAfter: string | null;
  status: PaymentStatus;
  providerAmount: string | null;
  providerCurrency: string | null;
  conversionRule: string | null;
  stripeSessionId: string | null;
  stripePaymentIntentId: string | null;
  correction: Correction | null;
}

export type AlertType = "AMOUNT_MISMATCH" | "CURRENCY_MISMATCH" | "INVOICE_MISMATCH" | "LATE_PAYMENT" | "UNKNOWN_SESSION" | "REJECTED_INVALID" | "REJECTED_LIVE_MODE" | "WEBHOOK_MISSING";

export interface Alert {
  id: string;
  type: AlertType;
  invoiceId: string | null;
  invoiceNumber: string | null;
  patientFileNumber: string | null;
  attemptId: string | null;
  eventId: string | null;
  stripeSessionId: string | null;
  expectedAmount: string | null;
  expectedProviderAmount: string | null;
  createdAt: string;
  resolvedAt: string | null;
  resolvedBy: string | null;
  resolutionNote: string | null;
}

export interface Attempt {
  id: string;
  status: "CREATING" | "OPEN" | "EXPIRING" | "COMPLETED" | "EXPIRED" | "FAILED";
  expectedAmount: string;
  expectedProviderAmount: string;
  createdAt: string;
  expiresAt: string | null;
  closedBy: string | null;
  credited: boolean;
  stripeSessionId: string | null;
}

export interface InvoiceListItem {
  id: string;
  number: string | null;
  status: InvoiceStatus;
  paymentState: PaymentState;
  serviceDate: string;
  issuedAt: string | null;
  patient: AppointmentPatientRef;
  currency: string;
  total: string;
  paidTotal: string;
  balance: string;
  alertFlag: boolean;
  createdAt: string;
}

export interface InvoiceDetail extends InvoiceListItem {
  appointmentId: string;
  /** Billing's own doctor reference: {id, name} (OpenAPI schema InvoiceDoctorRef). */
  doctor: { id: string; name: string };
  cancelledAt: string | null;
  cancelReason: string | null;
  lines: Line[];
  payments: Payment[];
  attempts: Attempt[];
  alerts: Alert[];
}

export interface LedgerEntry {
  paymentId: string;
  invoiceId: string;
  invoiceNumber: string;
  patientFileNumber: string;
  paidAt: string;
  method: PaymentMethod;
  amount: string;
  currency: string;
  providerAmount: string | null;
  providerCurrency: string | null;
  conversionRule: string | null;
  reference: string | null;
  status: PaymentStatus;
  stripeSessionId: string | null;
  stripePaymentIntentId: string | null;
  correction: Correction | null;
}

export type UnavailableReason = "BELOW_MINIMUM" | "NOT_CENT_EXACT" | "PAYMENT_UNDER_REVIEW";

export interface PatientInvoiceListItem {
  id: string;
  number: string;
  status: InvoiceStatus;
  paymentState: PaymentState;
  serviceDate: string;
  issuedAt: string;
  currency: string;
  total: string;
  balance: string;
  paymentInProgress: boolean;
}

export interface PatientPayment {
  id: string;
  method: PaymentMethod;
  amount: string;
  currency: string;
  paidAt: string;
  status: PaymentStatus;
}

export interface PatientInvoice {
  id: string;
  number: string;
  status: InvoiceStatus;
  paymentState: PaymentState;
  serviceDate: string;
  issuedAt: string;
  doctorName: string;
  currency: string;
  total: string;
  paidTotal: string;
  balance: string;
  lines: Line[];
  payments: PatientPayment[];
  onlinePaymentAvailable: boolean;
  onlinePaymentUnavailableReason: UnavailableReason | null;
  paymentInProgress: boolean;
  cancelledAt: string | null;
}

// ---------------------------------------------------------------- reporting (Phase 7)

export interface Dataset {
  name: string;
  period: "NONE" | "DAY" | "WEEK" | "MONTH";
  description: string;
}
