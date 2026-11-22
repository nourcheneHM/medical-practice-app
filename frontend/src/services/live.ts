import type { Api } from "./api";
import { http, refreshSession } from "./http";
import { getSession, setSession } from "./session";
import type { Session } from "../types/domain";

/**
 * Real backend. Authentication endpoints exist on main (PR #9). The others follow the contract in
 * docs/API-CONTRACT.md and are answered as soon as the backend modules are merged.
 */
const q = (params: Record<string, string | number | undefined>) => {
  const s = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== undefined && v !== "") s.set(k, String(v));
  const out = s.toString();
  return out ? `?${out}` : "";
};

type TokenResponse = { accessToken: string; expiresIn: number; user: Session["user"] };

export const liveApi: Api = {
  async login(email, password) {
    const r = await http<TokenResponse>("/api/auth/login", { body: { email, password }, auth: false });
    const s: Session = { accessToken: r.accessToken, expiresIn: r.expiresIn, user: r.user };
    setSession(s);
    return s;
  },
  async logout() {
    try {
      await http<void>("/api/auth/logout", { method: "POST", auth: false });
    } finally {
      setSession(null);
    }
  },
  async restoreSession() {
    return (await refreshSession()) ? getSession() : null;
  },
  register: (input) => http("/api/auth/register", { body: input, auth: false }),
  verifyEmail: (token) => http("/api/auth/verify-email", { body: { token }, auth: false }),
  forgotPassword: (email) => http("/api/auth/forgot-password", { body: { email }, auth: false }),
  resetPassword: (token, newPassword) => http("/api/auth/reset-password", { body: { token, newPassword }, auth: false }),
  // Firebase sends the SMS and checks the code in the browser; the backend verifies the ID token (Firebase Admin SDK).
  verifyPhone: (idToken) => http("/api/auth/phone/verify", { body: { idToken } }),

  listDoctors: () => http("/api/doctors"),
  listAppointmentTypes: () => http("/api/appointment-types"),
  getSlots: (doctorId, typeId, fromDate, days) => http(`/api/doctors/${doctorId}/slots${q({ typeId, from: fromDate, days })}`),
  book: (input) => http("/api/appointments", { body: input }),
  myAppointments: () => http("/api/appointments/mine"),
  agenda: ({ from, to, doctorId }) => http(`/api/appointments${q({ from, to, doctorId })}`),
  cancelAppointment: (id, reason) => http(`/api/appointments/${id}/cancel`, { body: { reason } }),
  rescheduleAppointment: (id, newStart) => http(`/api/appointments/${id}/reschedule`, { body: { start: newStart } }),
  setAppointmentStatus: (id, status) => http(`/api/appointments/${id}/status`, { method: "PATCH", body: { status } }),
  getAvailability: (doctorId) => http(`/api/doctors/${doctorId}/availability`),
  saveAvailability: (doctorId, rows) => http(`/api/doctors/${doctorId}/availability`, { method: "PUT", body: rows }),
  listTimeOff: (doctorId) => http(`/api/doctors/${doctorId}/time-off`),
  addTimeOff: (doctorId, input) => http(`/api/doctors/${doctorId}/time-off`, { body: input }),
  deleteTimeOff: (doctorId, id) => http(`/api/doctors/${doctorId}/time-off/${id}`, { method: "DELETE" }),

  searchPatients: (text) => http(`/api/patients${q({ q: text })}`),
  getPatient: (id) => http(`/api/patients/${id}`),
  createPatient: (input) => http("/api/patients", { body: input }),
  updatePatient: (id, input) => http(`/api/patients/${id}`, { method: "PUT", body: input }),
  myPatientFile: () => http("/api/patients/me"),
  getMedicalRecord: (patientId) => http(`/api/patients/${patientId}/medical-record`),
  updateMedicalRecord: (patientId, input) => http(`/api/patients/${patientId}/medical-record`, { method: "PUT", body: input }),
  listConsultations: (patientId) => http(`/api/patients/${patientId}/consultations`),
  addConsultation: (patientId, input) => http(`/api/patients/${patientId}/consultations`, { body: input }),
  listDocuments: (patientId) => http(`/api/patients/${patientId}/documents`),
  myDocuments: () => http("/api/documents/mine"),
  uploadDocument(patientId, file, category, shareWithPatient) {
    const form = new FormData();
    form.set("file", file);
    form.set("category", category);
    form.set("shareWithPatient", String(shareWithPatient));
    return http(`/api/patients/${patientId}/documents`, { body: form });
  },
  myConsents: () => http("/api/patients/me/consents"),
  setConsent: (type, granted) => http("/api/patients/me/consents", { method: "PUT", body: { type, granted } }),
  requestData: (type) => http("/api/patients/me/privacy-requests", { body: { type } }),
  myRequests: () => http("/api/patients/me/privacy-requests"),
  listRequests: () => http("/api/privacy-requests"),
  handleRequest: (id, outcome) => http(`/api/privacy-requests/${id}`, { method: "PATCH", body: { status: outcome } }),

  listInvoices: (f) => http(`/api/invoices${q({ status: f?.status, patientId: f?.patientId })}`),
  myInvoices: () => http("/api/invoices/mine"),
  createInvoice: (input) => http("/api/invoices", { body: input }),
  issueInvoice: (id) => http(`/api/invoices/${id}/issue`, { method: "POST" }),
  recordPayment: (id, amount, method) => http(`/api/invoices/${id}/payments`, { body: { amount, method } }),
  startOnlinePayment: (id) => http(`/api/invoices/${id}/checkout`, { method: "POST" }),
  confirmDemoPayment: (id) => http(`/api/invoices/${id}`),

  listNotifications: (status) => http(`/api/notifications${q({ status })}`),

  listUsers: () => http("/api/admin/users"),
  createUser: (input) => http("/api/admin/users", { body: input }),
  updateUser: (id, patch) => http(`/api/admin/users/${id}`, { method: "PATCH", body: patch }),
  unlockUser: (id) => http(`/api/admin/users/${id}/unlock`, { method: "POST" }),
  auditLog: (a) => http(`/api/admin/audit${q({ action: a.action, actor: a.actor, patientId: a.patientId, limit: a.limit })}`),
  getSettings: () => http("/api/admin/settings"),
  saveSettings: (s) => http("/api/admin/settings", { method: "PUT", body: s }),
  getReminderRules: () => http("/api/admin/reminder-rules"),
  saveReminderRules: (rules) => http("/api/admin/reminder-rules", { method: "PUT", body: rules }),

  kpis: () => http("/api/analytics/kpis"),
};
