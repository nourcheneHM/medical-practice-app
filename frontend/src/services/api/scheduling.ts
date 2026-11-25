import { http } from "../http";
import { addDays, toInstantParam } from "../../utils/format";
import type { Appointment, AppointmentChange, AppointmentStatus, NotificationView, Slot, Unavailability, WorkingInterval } from "../../types/domain";

/** Instants are sent with their offset (toInstantParam); ranges: slots ≤ 31 days, appointments ≤ 62 days. */
export const schedulingApi = {
  slots: (doctor: string, from: string, to: string) => http<Slot[]>(`/doctors/${doctor}/slots`, { query: { from, to } }),
  workingHours: (doctor: string) => http<WorkingInterval[]>(`/doctors/${doctor}/working-hours`),
  /** Replaces the whole week. */
  saveWorkingHours: (doctor: string, week: WorkingInterval[]) => http<WorkingInterval[]>(`/doctors/${doctor}/working-hours`, { method: "PUT", body: week }),
  unavailabilities: (doctor: string, from: string, to: string) => http<Unavailability[]>(`/doctors/${doctor}/unavailabilities`, { query: { from, to } }),
  previewUnavailability: (doctor: string, startAt: string, endAt: string) =>
    http<{ conflictingAppointments: Appointment[] }>(`/doctors/${doctor}/unavailabilities/preview`, { body: { startAt, endAt } }),
  /** 409 UNAVAILABILITY_CONFLICT (+ conflictingAppointments) while an appointment overlaps. */
  addUnavailability: (doctor: string, startAt: string, endAt: string) => http<Unavailability>(`/doctors/${doctor}/unavailabilities`, { body: { startAt, endAt } }),
  deleteUnavailability: (doctor: string, id: string) => http<void>(`/doctors/${doctor}/unavailabilities/${id}`, { method: "DELETE" }),
};

export const appointmentsApi = {
  /** Patient: {doctorId, startAt}; secretary: {doctorId, patientId, startAt}; doctor: {patientId, startAt}. startAt = a slot start, as received. */
  book: (input: { doctorId?: string; patientId?: string; startAt: string }) => http<Appointment>("/appointments", { body: input }),
  list: (q: { from: string; to: string; doctorId?: string; patientId?: string; status?: AppointmentStatus }) => http<Appointment[]>("/appointments", { query: q }),
  get: (id: string) => http<Appointment>(`/appointments/${id}`),
  /** Staff: ANNULE before the start, TERMINE/ABSENT after. Patient: ANNULE only, until 24 h before (409 CANCELLATION_TOO_LATE). */
  setStatus: (id: string, status: Exclude<AppointmentStatus, "PLANIFIE" | "CONFIRME">) => http<Appointment>(`/appointments/${id}/status`, { method: "PATCH", body: { status } }),
  /** Secretary (time and doctor) or doctor (own, time only). Patients cannot reschedule. */
  reschedule: (id: string, startAt: string, doctorId?: string) => http<Appointment>(`/appointments/${id}/reschedule`, { method: "PATCH", body: { startAt, doctorId } }),
  history: (id: string) => http<AppointmentChange[]>(`/appointments/${id}/history`),
  notifications: (id: string) => http<NotificationView[]>(`/appointments/${id}/notifications`),
};

/**
 * Visibility, not a booking limit: patients book up to 90 days ahead, but staff may book for them up to 365 days ahead,
 * and a patient sees (and may cancel) all their appointments. The backend alone enforces the booking windows.
 */
export const PATIENT_VISIBLE_DAYS = 365;
/** Longest range of one GET /appointments call. */
const MAX_RANGE_DAYS = 62;

/**
 * The patient's appointments from `today` (Tunis date) to 365 days ahead included, in 62-day calls sent one after the
 * other: the first error stops everything (409 PATIENT_PROFILE_PENDING: nothing else is sent), and parallel calls of a
 * patient whose file is not linked yet would each hold an extra database connection. Overlapping results are kept once.
 */
export async function listPatientUpcoming(today: string, status?: AppointmentStatus): Promise<Appointment[]> {
  const end = PATIENT_VISIBLE_DAYS + 1; // exclusive
  const found = new Map<string, Appointment>();
  for (let from = 0; from < end; from += MAX_RANGE_DAYS) {
    const to = Math.min(from + MAX_RANGE_DAYS, end);
    const part = await appointmentsApi.list({ from: toInstantParam(addDays(today, from)), to: toInstantParam(addDays(today, to)), status });
    for (const a of part) found.set(a.id, a);
  }
  return [...found.values()];
}
