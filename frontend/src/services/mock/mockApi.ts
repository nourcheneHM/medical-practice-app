import type { Api } from "../api";
import { ApiError } from "../http";
import { getUser, setSession } from "../session";
import { getDb, persist } from "./db";
import { generateSlots, conflicts } from "../scheduling";
import { noShowRate, occupancyRate, revenueByPeriod } from "../analytics";
import type {
  Appointment, AuditAction, Invoice, Patient, Role, Session, StaffAccount, User,
} from "../../types/domain";
import { addDays, isoWeekday, localDateKey, todayKey } from "../../utils/format";
import type { MockDb } from "./seed";
import { config } from "../../config";
import { decodeJwtClaims, toE164 } from "../phoneAuth";

/**
 * In-browser backend with the SAME rules as the real one: role checks, ownership checks, audit of every medical read
 * or write, 403 for secretaries and administrators on medical content, conflict on overlapping bookings.
 * Synthetic data only.
 */
const wait = (ms = 180) => new Promise((r) => setTimeout(r, ms + Math.random() * 120));
let n = 0;
const newId = (p: string) => `${p}-new-${Date.now().toString(36)}${(n++).toString(36)}`;
const nowIso = () => new Date().toISOString();

function me(): User {
  const u = getUser();
  if (!u) throw new ApiError(401, "NOT_AUTHENTICATED", "Authentication is required.");
  return u;
}

function audit(db: MockDb, action: AuditAction, entityType: string, entityId: string | null, patientId: string | null, success = true, details?: Record<string, string>) {
  const u = getUser();
  db.audit.unshift({
    id: newId("au"), occurredAt: nowIso(), actorId: u?.id ?? null, actorName: u ? `${u.role === "DOCTOR" ? "Dr. " : ""}${u.firstName} ${u.lastName}` : null,
    actorRole: u?.role ?? null, action, entityType, entityId, patientId, success, details,
  });
}

function requireRole(...roles: Role[]): User {
  const u = me();
  if (!roles.includes(u.role)) {
    const db = getDb();
    audit(db, "ACCESS_DENIED", "HTTP", null, null, false, { role: u.role });
    persist();
    throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
  }
  return u;
}

const doctorOf = (db: MockDb, u: User) => db.doctors.find((d) => d.userId === u.id);
const patientOf = (db: MockDb, u: User) => db.patients.find((p) => p.userId === u.id);

/** "Own patients" of a doctor: patients with at least one appointment with that doctor. */
function doctorFollows(db: MockDb, doctorId: string, patientId: string) {
  return db.appointments.some((a) => a.doctorId === doctorId && a.patientId === patientId);
}

/**
 * Medical content (FR-2.4): only a doctor who follows the patient. Everyone else gets 403 and the attempt is
 * written to the audit log (AC-4). A successful access is audited too (AC-7).
 */
function requireMedicalAccess(db: MockDb, patientId: string, action: AuditAction, entityType: string) {
  const u = me();
  const doctor = u.role === "DOCTOR" ? doctorOf(db, u) : undefined;
  if (!doctor || !doctorFollows(db, doctor.id, patientId)) {
    audit(db, "ACCESS_DENIED", entityType, patientId, patientId, false, { reason: u.role === "DOCTOR" ? "not_own_patient" : "role" });
    persist();
    throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
  }
  audit(db, action, entityType, patientId, patientId);
  return doctor;
}

/**
 * Reading medical content (CDC 3.4): the doctors who follow the patient, and the patient concerned for their own file.
 * Audited either way (AC-08).
 */
function requireMedicalRead(db: MockDb, patientId: string, entityType: string) {
  const u = me();
  if (u.role === "PATIENT" && patientOf(db, u)?.id === patientId) {
    audit(db, "READ", entityType, patientId, patientId);
    return;
  }
  requireMedicalAccess(db, patientId, "READ", entityType);
}

/** Patients and their doctors may read a patient file; secretaries all; administrators none. */
function requirePatientAccess(db: MockDb, patientId: string) {
  const u = me();
  if (u.role === "SECRETARY") return;
  if (u.role === "PATIENT" && patientOf(db, u)?.id === patientId) return;
  if (u.role === "DOCTOR") {
    const d = doctorOf(db, u);
    if (d && doctorFollows(db, d.id, patientId)) return;
  }
  throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
}

function toUser(a: StaffAccount): User {
  return { id: a.id, email: a.email, firstName: a.firstName, lastName: a.lastName, role: a.role };
}

function recalc(inv: Invoice) {
  inv.paid = inv.payments.filter((p) => p.status === "SUCCEEDED").reduce((s, p) => s + p.amount, 0);
  if (inv.status === "CANCELLED" || inv.status === "DRAFT") return;
  if (inv.paid >= inv.total) inv.status = "PAID";
  else if (inv.paid > 0) inv.status = "PARTIALLY_PAID";
  else inv.status = inv.dueDate && inv.dueDate < todayKey() ? "OVERDUE" : "SENT";
}

function invoiceScope(db: MockDb, u: User, list: Invoice[]) {
  if (u.role === "PATIENT") return list.filter((i) => i.patientId === patientOf(db, u)?.id);
  if (u.role === "DOCTOR") return list.filter((i) => i.doctorId === doctorOf(db, u)?.id);
  return list;
}

function issueNumber(db: MockDb, inv: Invoice) {
  db.invoiceCounter += 1;
  inv.number = `INV-${todayKey().slice(0, 4)}-${String(db.invoiceCounter).padStart(6, "0")}`;
  inv.issueDate = todayKey();
}

function notify(db: MockDb, a: Appointment, type: "CONFIRMATION" | "CANCELLATION") {
  const p = db.patients.find((x) => x.id === a.patientId);
  if (!p?.email) return;
  db.notifications.unshift({ id: newId("n"), patientId: p.id, patientName: a.patientName, appointmentId: a.id, type, channel: "EMAIL", status: "SENT", recipient: p.email, scheduledAt: nowIso(), sentAt: nowIso(), retryCount: 0 });
}

export const mockApi: Api = {
  // ------------------------------------------------------------------ authentication
  async login(email, password) {
    await wait(300);
    const db = getDb();
    const acc = db.users.find((u) => u.email.toLowerCase() === email.trim().toLowerCase());
    if (!acc || !password) {
      audit(db, "LOGIN_FAILED", "User", acc?.id ?? null, null, false, { reason: acc ? "bad_password" : "unknown_account" });
      persist();
      throw new ApiError(401, "INVALID_CREDENTIALS", "Email or password is incorrect.");
    }
    if (acc.lockedUntil && Date.parse(acc.lockedUntil) > Date.now()) throw new ApiError(423, "ACCOUNT_LOCKED", "Too many failed attempts. Try again in a few minutes, or reset your password.");
    if (!acc.enabled) throw new ApiError(401, "INVALID_CREDENTIALS", "Email or password is incorrect.");
    if (!acc.emailVerified) throw new ApiError(403, "EMAIL_NOT_VERIFIED", "Please confirm your email address first. Check your inbox.");
    acc.lastLoginAt = nowIso();
    const s: Session = { accessToken: `mock-${acc.id}`, expiresIn: 900, user: toUser(acc) };
    setSession(s);
    audit(db, "LOGIN", "User", acc.id, null);
    persist();
    return s;
  },
  async logout() {
    setSession(null);
  },
  async restoreSession() {
    return null; // the session is restored from sessionStorage by session.ts
  },
  async register(input) {
    await wait(350);
    const db = getDb();
    if (!input.consentAccepted) throw new ApiError(400, "VALIDATION_FAILED", "The request contains invalid values.", { consentAccepted: "You must accept the privacy notice." });
    if (input.password.length < 8) throw new ApiError(400, "WEAK_PASSWORD", "The password must have at least 8 characters.");
    if (db.users.some((u) => u.email.toLowerCase() === input.email.toLowerCase())) return; // same answer, for privacy
    const userId = newId("u");
    const patientId = newId("p");
    db.users.push({ id: userId, email: input.email.toLowerCase(), firstName: input.firstName, lastName: input.lastName, role: "PATIENT", phone: input.phone, enabled: true, emailVerified: false, createdAt: nowIso(), lastLoginAt: null, lockedUntil: null });
    db.patients.push({ id: patientId, userId, firstName: input.firstName, lastName: input.lastName, dateOfBirth: input.dateOfBirth, phone: input.phone, email: input.email.toLowerCase(), anonymized: false, createdAt: nowIso(), phoneVerified: false });
    db.consents[patientId] = [{ type: "DATA_PROCESSING", granted: true, policyVersion: "v1", at: nowIso() }, { type: "EMAIL_REMINDERS", granted: true, policyVersion: "v1", at: nowIso() }];
    db.pendingRegistrations.push({ email: input.email.toLowerCase(), token: `verify-${userId}` });
    persist();
  },
  async verifyEmail(token) {
    await wait();
    const db = getDb();
    const reg = db.pendingRegistrations.find((r) => r.token === token);
    const acc = reg && db.users.find((u) => u.email === reg.email);
    if (!acc) throw new ApiError(400, "INVALID_TOKEN", "This link is invalid or has expired.");
    acc.emailVerified = true;
    db.pendingRegistrations = db.pendingRegistrations.filter((r) => r !== reg);
    persist();
  },
  async forgotPassword() {
    await wait(300);
  },
  async resetPassword(token, newPassword) {
    await wait();
    if (!token) throw new ApiError(400, "INVALID_TOKEN", "This link is invalid or has expired.");
    if (newPassword.length < 8) throw new ApiError(400, "WEAK_PASSWORD", "The password must have at least 8 characters.");
  },
  async verifyPhone(idToken) {
    // Same checks as the backend, except the signature (the backend verifies it with the Firebase Admin SDK):
    // the token is for OUR Firebase project and proves the number on the patient file.
    await wait(300);
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"));
    if (!p) throw new ApiError(404, "PATIENT_NOT_FOUND", "Your patient file is not created yet.");
    let phone: string | undefined;
    if (idToken.startsWith("demo:")) phone = idToken.slice(5);
    else {
      const claims = decodeJwtClaims(idToken);
      if (!claims || claims.aud !== config.firebase.projectId) throw new ApiError(401, "INVALID_PHONE_TOKEN", "The phone verification could not be confirmed.");
      phone = typeof claims.phone_number === "string" ? claims.phone_number : undefined;
    }
    if (!phone || !p.phone || toE164(p.phone) !== phone) throw new ApiError(422, "PHONE_MISMATCH", "The verified number is not the one on your file. Update your profile first.");
    p.phoneVerified = true;
    audit(db, "UPDATE", "Patient", p.id, p.id, true, { field: "phone_verified" });
    persist();
  },

  // ------------------------------------------------------------------ scheduling
  async listDoctors() {
    await wait(100);
    return getDb().doctors.filter((d) => d.active);
  },
  async listAppointmentTypes() {
    await wait(100);
    return getDb().types.filter((t) => t.active);
  },
  async getSlots(doctorId, typeId, fromDate, days) {
    await wait(200);
    const db = getDb();
    const type = db.types.find((t) => t.id === typeId);
    if (!type) throw new ApiError(404, "TYPE_NOT_FOUND", "Appointment type not found.");
    const out = [];
    for (let i = 0; i < days; i++) {
      out.push(...generateSlots({ doctorId, dateKey: addDays(fromDate, i), durationMinutes: type.durationMinutes, availability: db.availability, timeOff: db.timeOff, appointments: db.appointments, now: new Date() }));
    }
    return out;
  },
  async book({ doctorId, typeId, start, patientId }) {
    await wait(300);
    const db = getDb();
    const u = requireRole("PATIENT", "SECRETARY", "DOCTOR");
    const patient = u.role === "PATIENT" ? patientOf(db, u) : db.patients.find((p) => p.id === patientId);
    if (!patient) throw new ApiError(400, "PATIENT_REQUIRED", "Select a patient.");
    const type = db.types.find((t) => t.id === typeId)!;
    const doctor = db.doctors.find((d) => d.id === doctorId)!;
    const end = new Date(Date.parse(start) + type.durationMinutes * 60_000).toISOString();
    if (Date.parse(start) <= Date.now()) throw new ApiError(422, "SLOT_IN_PAST", "This time is in the past.");
    if (conflicts({ doctorId, start, end }, db.appointments)) throw new ApiError(409, "CONFLICT", "Slot just taken, choose another.");
    const a: Appointment = {
      id: newId("a"), patientId: patient.id, patientName: `${patient.firstName} ${patient.lastName}`, doctorId, doctorName: `Dr. ${doctor.firstName} ${doctor.lastName}`,
      typeId, typeName: type.name, start, end, status: u.role === "PATIENT" ? "CONFIRMED" : "SCHEDULED", channel: u.role === "PATIENT" ? "ONLINE" : "STAFF",
    };
    db.appointments.push(a);
    if (a.status === "CONFIRMED") notify(db, a, "CONFIRMATION");
    persist();
    return a;
  },
  async myAppointments() {
    await wait();
    const db = getDb();
    const u = requireRole("PATIENT");
    const p = patientOf(db, u);
    return db.appointments.filter((a) => a.patientId === p?.id).sort((a, b) => b.start.localeCompare(a.start));
  },
  async agenda({ from, to, doctorId }) {
    await wait();
    const db = getDb();
    const u = requireRole("DOCTOR", "SECRETARY", "ADMIN");
    const own = u.role === "DOCTOR" ? doctorOf(db, u)?.id : doctorId;
    const list = db.appointments.filter((a) => (!own || a.doctorId === own) && localDateKey(a.start) >= from && localDateKey(a.start) <= to).sort((a, b) => a.start.localeCompare(b.start));
    // The administrator sees the agenda but no patient data (permission matrix): names and tags are removed server-side.
    return u.role === "ADMIN" ? list.map((a) => ({ ...a, patientId: "", patientName: "Patient", tags: undefined })) : list;
  },
  async cancelAppointment(id, reason) {
    await wait();
    const db = getDb();
    const u = requireRole("PATIENT", "SECRETARY", "DOCTOR");
    const a = db.appointments.find((x) => x.id === id);
    if (!a) throw new ApiError(404, "NOT_FOUND", "Appointment not found.");
    if (u.role === "PATIENT") {
      if (a.patientId !== patientOf(db, u)?.id) throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
      if (Date.parse(a.start) - Date.now() < db.settings.cancellationDeadlineHours * 3_600_000) throw new ApiError(422, "DEADLINE_PASSED", `Appointments can be cancelled online until ${db.settings.cancellationDeadlineHours} hours before. Please call the practice.`);
    }
    if (a.status === "COMPLETED" || a.status === "NO_SHOW" || a.status === "CANCELLED") throw new ApiError(422, "INVALID_STATUS", "This appointment can no longer be cancelled.");
    a.status = "CANCELLED";
    a.cancellationReason = reason || (u.role === "PATIENT" ? "Cancelled by the patient" : "Cancelled by the practice");
    notify(db, a, "CANCELLATION");
    persist();
    return a;
  },
  async rescheduleAppointment(id, newStart) {
    await wait();
    const db = getDb();
    const u = requireRole("PATIENT", "SECRETARY", "DOCTOR");
    const a = db.appointments.find((x) => x.id === id);
    if (!a) throw new ApiError(404, "NOT_FOUND", "Appointment not found.");
    if (u.role === "PATIENT" && Date.parse(a.start) - Date.now() < db.settings.cancellationDeadlineHours * 3_600_000) throw new ApiError(422, "DEADLINE_PASSED", "The rescheduling deadline has passed. Please call the practice.");
    const end = new Date(Date.parse(newStart) + (Date.parse(a.end) - Date.parse(a.start))).toISOString();
    if (conflicts({ doctorId: a.doctorId, start: newStart, end }, db.appointments, a.id)) throw new ApiError(409, "CONFLICT", "Slot just taken, choose another.");
    a.start = newStart;
    a.end = end;
    persist();
    return a;
  },
  async setAppointmentStatus(id, status) {
    await wait();
    const db = getDb();
    requireRole("DOCTOR", "SECRETARY");
    const a = db.appointments.find((x) => x.id === id);
    if (!a) throw new ApiError(404, "NOT_FOUND", "Appointment not found.");
    if (status === "NO_SHOW" && Date.parse(a.start) > Date.now()) throw new ApiError(422, "TOO_EARLY", "An appointment can be marked as no-show only after its start time.");
    a.status = status;
    persist();
    return a;
  },
  async getAvailability(doctorId) {
    await wait(120);
    return getDb().availability.filter((a) => a.doctorId === doctorId).sort((a, b) => a.dayOfWeek - b.dayOfWeek);
  },
  async saveAvailability(doctorId, rows) {
    await wait();
    const db = getDb();
    const u = requireRole("DOCTOR", "SECRETARY");
    if (u.role === "DOCTOR" && doctorOf(db, u)?.id !== doctorId) throw new ApiError(403, "ACCESS_DENIED", "You can only change your own availability.");
    for (const r of rows) {
      if (r.endTime <= r.startTime) throw new ApiError(400, "CONSTRAINT_VIOLATION", "The end time must be after the start time.");
      if (r.breakStart && r.breakEnd && (r.breakStart < r.startTime || r.breakEnd > r.endTime || r.breakEnd <= r.breakStart)) throw new ApiError(400, "CONSTRAINT_VIOLATION", "The break must be inside the working hours.");
    }
    db.availability = db.availability.filter((a) => a.doctorId !== doctorId).concat(rows.map((r) => ({ ...r, id: newId("av"), doctorId })));
    persist();
    return db.availability.filter((a) => a.doctorId === doctorId);
  },
  async listTimeOff(doctorId) {
    await wait(120);
    return getDb().timeOff.filter((t) => t.doctorId === doctorId).sort((a, b) => a.start.localeCompare(b.start));
  },
  async addTimeOff(doctorId, input) {
    await wait();
    const db = getDb();
    requireRole("DOCTOR", "SECRETARY");
    if (Date.parse(input.end) <= Date.parse(input.start)) throw new ApiError(400, "CONSTRAINT_VIOLATION", "The end must be after the start.");
    const t = { ...input, id: newId("off"), doctorId };
    db.timeOff.push(t);
    persist();
    return t;
  },
  async deleteTimeOff(_doctorId, id) {
    await wait();
    const db = getDb();
    requireRole("DOCTOR", "SECRETARY");
    db.timeOff = db.timeOff.filter((t) => t.id !== id);
    persist();
  },

  // ------------------------------------------------------------------ patients and records
  async searchPatients(text) {
    await wait();
    const db = getDb();
    const u = requireRole("DOCTOR", "SECRETARY");
    const doctor = u.role === "DOCTOR" ? doctorOf(db, u) : undefined;
    const s = text.trim().toLowerCase().replace(/\s+/g, "");
    return db.patients
      .filter((p) => !p.anonymized && (!doctor || doctorFollows(db, doctor.id, p.id)))
      .filter((p) => !s || `${p.firstName}${p.lastName}`.toLowerCase().replace(/\s+/g, "").includes(s) || `${p.lastName}${p.firstName}`.toLowerCase().replace(/\s+/g, "").includes(s) || (p.phone ?? "").replace(/\s+/g, "").includes(s))
      .sort((a, b) => a.lastName.localeCompare(b.lastName));
  },
  async getPatient(id) {
    await wait(120);
    const db = getDb();
    requirePatientAccess(db, id);
    const p = db.patients.find((x) => x.id === id);
    if (!p) throw new ApiError(404, "PATIENT_NOT_FOUND", "Patient not found.");
    return p;
  },
  async createPatient(input) {
    await wait();
    const db = getDb();
    requireRole("SECRETARY", "DOCTOR");
    const p: Patient = { ...input, id: newId("p"), userId: null, anonymized: false, createdAt: nowIso() };
    db.patients.push(p);
    audit(db, "CREATE", "Patient", p.id, p.id);
    persist();
    return p;
  },
  async updatePatient(id, input) {
    await wait();
    const db = getDb();
    requirePatientAccess(db, id);
    const p = db.patients.find((x) => x.id === id);
    if (!p) throw new ApiError(404, "PATIENT_NOT_FOUND", "Patient not found.");
    const u = me();
    // A patient changes their contact details; identity (name, date of birth) is corrected by the practice.
    const patch = u.role === "PATIENT" ? { phone: input.phone, address: input.address, emergencyContact: input.emergencyContact } : input;
    if (patch.phone !== undefined && !patch.phone?.trim()) patch.phone = undefined;
    const phoneChanged = (patch.phone ?? "") !== (p.phone ?? "");
    Object.assign(p, patch);
    if (phoneChanged) p.phoneVerified = false;
    const account = p.userId ? db.users.find((x) => x.id === p.userId) : undefined;
    if (account) account.phone = p.phone;
    audit(db, "UPDATE", "Patient", p.id, p.id);
    persist();
    return p;
  },
  async myPatientFile() {
    await wait(120);
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"));
    if (!p) throw new ApiError(404, "PATIENT_NOT_FOUND", "Your patient file is not created yet.");
    return p;
  },
  async getMedicalRecord(patientId) {
    await wait();
    const db = getDb();
    requireMedicalRead(db, patientId, "MedicalRecord");
    persist();
    return db.records.find((r) => r.patientId === patientId) ?? { patientId, updatedAt: nowIso() };
  },
  async updateMedicalRecord(patientId, input) {
    await wait();
    const db = getDb();
    requireMedicalAccess(db, patientId, "UPDATE", "MedicalRecord");
    const r = { ...input, patientId, updatedAt: nowIso() };
    db.records = db.records.filter((x) => x.patientId !== patientId).concat(r);
    persist();
    return r;
  },
  async listConsultations(patientId) {
    await wait();
    const db = getDb();
    requireMedicalRead(db, patientId, "Consultation");
    persist();
    return db.consultations.filter((c) => c.patientId === patientId).sort((a, b) => b.date.localeCompare(a.date));
  },
  async addConsultation(patientId, input) {
    await wait();
    const db = getDb();
    const doctor = requireMedicalAccess(db, patientId, "CREATE", "Consultation");
    const c = { ...input, id: newId("c"), patientId, doctorId: doctor.id, doctorName: `Dr. ${doctor.firstName} ${doctor.lastName}`, date: nowIso() };
    db.consultations.push(c);
    if (input.appointmentId) {
      const a = db.appointments.find((x) => x.id === input.appointmentId);
      if (a) a.status = "COMPLETED";
    }
    persist();
    return c;
  },
  async listDocuments(patientId) {
    await wait();
    const db = getDb();
    requireMedicalAccess(db, patientId, "READ", "Document");
    persist();
    return db.documents.filter((d) => d.patientId === patientId).sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt));
  },
  async myDocuments() {
    await wait();
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"));
    return db.documents.filter((d) => d.patientId === p?.id && d.sharedWithPatient).sort((a, b) => b.uploadedAt.localeCompare(a.uploadedAt));
  },
  async uploadDocument(patientId, file, category, sharedWithPatient) {
    await wait(500);
    const db = getDb();
    const doctor = requireMedicalAccess(db, patientId, "CREATE", "Document");
    const d = { id: newId("doc"), patientId, fileName: file.name, contentType: file.type || "application/octet-stream", sizeBytes: file.size, category, uploadedBy: `Dr. ${doctor.firstName} ${doctor.lastName}`, uploadedAt: nowIso(), sharedWithPatient };
    db.documents.push(d);
    persist();
    return d;
  },
  async myConsents() {
    await wait(120);
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"));
    return db.consents[p?.id ?? ""] ?? [];
  },
  async setConsent(type, granted) {
    await wait();
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"))!;
    const list = (db.consents[p.id] ??= []);
    const existing = list.find((c) => c.type === type);
    if (existing) Object.assign(existing, { granted, at: nowIso() });
    else list.push({ type, granted, policyVersion: "v1", at: nowIso() });
    persist();
    return list;
  },
  async requestData(type) {
    await wait();
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"))!;
    if (db.requests.some((r) => r.patientId === p.id && r.type === type && r.status === "PENDING")) throw new ApiError(409, "DUPLICATE", "You already have a pending request of this type.");
    const r = { id: newId("dsr"), patientId: p.id, patientName: `${p.firstName} ${p.lastName}`, type, status: "PENDING" as const, requestedAt: nowIso() };
    db.requests.unshift(r);
    persist();
    return r;
  },
  async myRequests() {
    await wait(120);
    const db = getDb();
    const p = patientOf(db, requireRole("PATIENT"));
    return db.requests.filter((r) => r.patientId === p?.id);
  },
  async listRequests() {
    await wait();
    requireRole("SECRETARY", "ADMIN");
    return getDb().requests;
  },
  async handleRequest(id, outcome) {
    await wait();
    const db = getDb();
    requireRole("SECRETARY", "ADMIN");
    const r = db.requests.find((x) => x.id === id);
    if (!r) throw new ApiError(404, "NOT_FOUND", "Request not found.");
    Object.assign(r, { status: outcome, completedAt: nowIso() });
    if (outcome === "COMPLETED") audit(db, r.type === "EXPORT" ? "EXPORT" : "DELETE", "DataSubjectRequest", r.id, r.patientId);
    persist();
    return r;
  },

  // ------------------------------------------------------------------ billing
  async listInvoices(f) {
    await wait();
    const db = getDb();
    const u = requireRole("DOCTOR", "SECRETARY", "ADMIN");
    return invoiceScope(db, u, db.invoices)
      .filter((i) => (!f?.status || i.status === f.status) && (!f?.patientId || i.patientId === f.patientId))
      .sort((a, b) => (b.issueDate ?? "9").localeCompare(a.issueDate ?? "9"));
  },
  async myInvoices() {
    await wait();
    const db = getDb();
    return invoiceScope(db, requireRole("PATIENT"), db.invoices).sort((a, b) => (b.issueDate ?? "").localeCompare(a.issueDate ?? "")).filter((i) => i.status !== "DRAFT");
  },
  async createInvoice({ patientId, doctorId, consultationId, lines, dueInDays }) {
    await wait();
    const db = getDb();
    requireRole("SECRETARY", "DOCTOR");
    const p = db.patients.find((x) => x.id === patientId)!;
    const d = db.doctors.find((x) => x.id === doctorId)!;
    if (!lines.length || lines.some((l) => l.quantity <= 0 || l.unitPrice < 0)) throw new ApiError(400, "VALIDATION_FAILED", "Each line needs a positive quantity and a price.");
    const inv: Invoice = {
      id: newId("inv"), number: null, patientId, patientName: `${p.firstName} ${p.lastName}`, doctorId, doctorName: `Dr. ${d.firstName} ${d.lastName}`, consultationId: consultationId ?? null,
      issueDate: null, dueDate: addDays(todayKey(), dueInDays), status: "DRAFT", lines, total: lines.reduce((s, l) => s + l.quantity * l.unitPrice, 0), paid: 0, currency: "TND", payments: [],
    };
    db.invoices.push(inv);
    persist();
    return inv;
  },
  async issueInvoice(id) {
    await wait();
    const db = getDb();
    requireRole("SECRETARY", "DOCTOR");
    const inv = db.invoices.find((x) => x.id === id);
    if (!inv || inv.status !== "DRAFT") throw new ApiError(422, "INVALID_STATUS", "Only a draft invoice can be issued.");
    issueNumber(db, inv);
    inv.status = "SENT";
    recalc(inv);
    persist();
    return inv;
  },
  async recordPayment(id, amount, method) {
    await wait();
    const db = getDb();
    requireRole("SECRETARY");
    const inv = db.invoices.find((x) => x.id === id);
    if (!inv) throw new ApiError(404, "NOT_FOUND", "Invoice not found.");
    if (inv.status === "DRAFT" || inv.status === "CANCELLED" || inv.status === "PAID") throw new ApiError(422, "INVALID_STATUS", "Payments can only be recorded on an issued invoice with a balance.");
    if (amount <= 0 || amount > inv.total - inv.paid + 1e-9) throw new ApiError(400, "CONSTRAINT_VIOLATION", "The amount must be positive and not exceed the balance.");
    inv.payments.push({ id: newId("pay"), amount, method, status: "SUCCEEDED", paidAt: nowIso() });
    recalc(inv);
    persist();
    return inv;
  },
  async startOnlinePayment(id) {
    await wait(300);
    const db = getDb();
    const u = requireRole("PATIENT");
    const inv = db.invoices.find((x) => x.id === id);
    if (!inv || inv.patientId !== patientOf(db, u)?.id) throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
    // Live: the backend creates a Stripe Checkout session and returns its URL. Demo: an in-app test checkout page.
    return { checkoutUrl: `/patient/invoices/${id}/checkout-demo` };
  },
  async confirmDemoPayment(id, outcome = "SUCCEEDED") {
    await wait(600);
    const db = getDb();
    const u = requireRole("PATIENT");
    const inv = db.invoices.find((x) => x.id === id);
    if (!inv || inv.patientId !== patientOf(db, u)?.id) throw new ApiError(403, "ACCESS_DENIED", "You do not have access to this resource.");
    const balance = inv.total - inv.paid;
    if (balance > 0) inv.payments.push({ id: newId("pay"), amount: balance, method: "ONLINE", status: outcome, paidAt: nowIso() });
    recalc(inv);
    persist();
    return inv;
  },

  // ------------------------------------------------------------------ notifications
  async listNotifications(status) {
    await wait();
    requireRole("SECRETARY", "ADMIN");
    return getDb().notifications.filter((x) => !status || x.status === status).sort((a, b) => b.scheduledAt.localeCompare(a.scheduledAt)).slice(0, 300);
  },

  // ------------------------------------------------------------------ administration
  async listUsers() {
    await wait();
    requireRole("ADMIN");
    return getDb().users.filter((u) => u.role !== "PATIENT");
  },
  async createUser(input) {
    await wait();
    const db = getDb();
    requireRole("ADMIN");
    if (db.users.some((u) => u.email.toLowerCase() === input.email.toLowerCase())) throw new ApiError(409, "DUPLICATE", "A record with the same unique value already exists.");
    const acc: StaffAccount = { id: newId("u"), email: input.email.toLowerCase(), firstName: input.firstName, lastName: input.lastName, phone: input.phone, role: input.role, enabled: true, emailVerified: false, createdAt: nowIso(), lastLoginAt: null, lockedUntil: null };
    db.users.push(acc);
    if (input.role === "DOCTOR") db.doctors.push({ id: newId("d"), userId: acc.id, firstName: acc.firstName, lastName: acc.lastName, specialty: input.specialty || "General practitioner", defaultFee: 50, active: true });
    audit(db, "CREATE", "User", acc.id, null);
    persist();
    return acc;
  },
  async updateUser(id, patch) {
    await wait();
    const db = getDb();
    requireRole("ADMIN");
    const acc = db.users.find((u) => u.id === id);
    if (!acc) throw new ApiError(404, "NOT_FOUND", "User not found.");
    const admins = db.users.filter((u) => u.role === "ADMIN" && u.enabled);
    const losesAdmin = acc.role === "ADMIN" && ((patch.role && patch.role !== "ADMIN") || patch.enabled === false);
    if (losesAdmin && admins.length <= 1) throw new ApiError(422, "LAST_ADMIN", "The last administrator cannot be disabled or demoted.");
    Object.assign(acc, patch);
    audit(db, "UPDATE", "User", acc.id, null, true, { change: Object.keys(patch).join(",") });
    persist();
    return acc;
  },
  async unlockUser(id) {
    await wait();
    const db = getDb();
    requireRole("ADMIN");
    const acc = db.users.find((u) => u.id === id)!;
    acc.lockedUntil = null;
    persist();
    return acc;
  },
  async auditLog({ action, actor, patientId, limit = 200 }) {
    await wait();
    requireRole("ADMIN");
    const s = actor?.toLowerCase();
    return getDb().audit.filter((e) => (!action || e.action === action) && (!s || (e.actorName ?? "").toLowerCase().includes(s)) && (!patientId || e.patientId === patientId)).slice(0, limit);
  },
  async getSettings() {
    await wait(100);
    return getDb().settings;
  },
  async saveSettings(s) {
    await wait();
    const db = getDb();
    requireRole("ADMIN");
    if (s.cancellationDeadlineHours < 0 || s.retentionYears < 1 || s.sessionTimeoutMinutes < 1) throw new ApiError(400, "CONSTRAINT_VIOLATION", "A value breaks a rule of the database.");
    db.settings = s;
    audit(db, "UPDATE", "PracticeSettings", null, null);
    persist();
    return s;
  },
  async getReminderRules() {
    await wait(100);
    return getDb().reminderRules;
  },
  async saveReminderRules(rules) {
    await wait();
    const db = getDb();
    requireRole("ADMIN");
    const keys = rules.map((r) => `${r.offsetMinutes}-${r.channel}`);
    if (new Set(keys).size !== keys.length) throw new ApiError(409, "DUPLICATE", "There can be only one rule per delay and channel.");
    db.reminderRules = rules.map((r) => ({ ...r, id: newId("rr") }));
    persist();
    return db.reminderRules;
  },

  // ------------------------------------------------------------------ analytics (aggregates only)
  async kpis() {
    await wait();
    const db = getDb();
    const u = requireRole("DOCTOR", "ADMIN", "SECRETARY");
    const doctor = u.role === "DOCTOR" ? doctorOf(db, u) : undefined;
    const doctorIds = doctor ? [doctor.id] : db.doctors.map((d) => d.id);
    const appts = db.appointments.filter((a) => doctorIds.includes(a.doctorId));
    const today = todayKey();
    const monday = addDays(today, 1 - isoWeekday(today));
    const todays = appts.filter((a) => localDateKey(a.start) === today && a.status !== "CANCELLED");
    const slotsToday = Math.round(occupancyRate([], db.availability, db.timeOff, { from: today, to: today, label: "" }, doctorIds).availableMinutes / 30);
    const invoices = invoiceScope(db, u, db.invoices);
    return {
      appointmentsToday: todays.length,
      slotsToday: Math.max(slotsToday, todays.length),
      noShowRate30: noShowRate(appts, { from: addDays(today, -29), to: today, label: "" }).rate,
      noShowRatePrev30: noShowRate(appts, { from: addDays(today, -59), to: addDays(today, -30), label: "" }).rate,
      occupancyWeek: occupancyRate(appts, db.availability, db.timeOff, { from: monday, to: addDays(monday, 6), label: "" }, doctorIds).rate,
      occupancyPrevWeek: occupancyRate(appts, db.availability, db.timeOff, { from: addDays(monday, -7), to: addDays(monday, -1), label: "" }, doctorIds).rate,
      revenueMonth: revenueByPeriod(invoices, { from: `${today.slice(0, 8)}01`, to: today, label: "" }).total,
      overdueInvoices: invoices.filter((i) => i.status === "OVERDUE").length,
      unpaidAmount: invoices.filter((i) => ["SENT", "PARTIALLY_PAID", "OVERDUE"].includes(i.status)).reduce((s, i) => s + i.total - i.paid, 0),
    };
  },
};
