import { http } from "../http";
import type { AppointmentStatus, NotificationStatus, NotificationType, PaymentMethod } from "../../types/domain";

/**
 * In-app statistics (OBS-25, backend/docs/api-obs-25.md). One endpoint per role; the backend takes the role and the
 * person from the token. The only parameter ever sent is `months` (staff pages); the patient endpoint takes none.
 * Amounts are decimal strings (TND "120.500", USD "12.00"); rates are fractions (0.25 = 25 %) or null.
 */

/** The periods offered by the page, all within the backend's 1–24 months. */
export const PERIODS = [3, 6, 12, 24] as const;
export type Months = (typeof PERIODS)[number];
export const DEFAULT_MONTHS: Months = 12;

/** First day of the first month and last day of the last month (YYYY-MM-DD, Africa/Tunis calendar). */
export interface StatsPeriod { from: string; to: string; months: number }

export interface AppointmentsByStatus { month: string; status: AppointmentStatus; appointments: number }
export interface Outcomes { month: string; booked: number; completed: number; noShow: number; cancelled: number; noShowRate: number | null; cancellationRate: number | null }
export interface LeadTime { month: string; appointments: number; medianLeadHours: number | null; p90LeadHours: number | null }
export interface Workload { week: string; bookedMinutes: number; workingMinutes: number; utilisationRate: number | null }
export interface Reschedules { month: string; reschedules: number; doctorChanges: number }
export interface PatientsMonthly { month: string; newFiles: number; withOnlineAccount: number; inactive: number }
export interface NotificationsMonthly { month: string; type: NotificationType; status: NotificationStatus; notifications: number; deliveryAttempts: number }

export interface DoctorRef { doctorId: string; displayName: string; specialty: string | null; enabled: boolean }
export type DoctorOutcomes = Outcomes & { doctorId: string };
export type DoctorLeadTime = LeadTime & { doctorId: string };
export type DoctorWorkload = Workload & { doctorId: string };
export type DoctorReschedules = Reschedules & { doctorId: string };
/** k = 5: `patients` is null and `suppressed` true for a hidden band. Never show a hidden band as 0. */
export interface AgeBand { bandOrder: number; ageBand: string; patients: number | null; suppressed: boolean }
export interface DoctorMedicalActivity {
  month: string; doctorId: string; consultationsFinalized: number; consultationDrafts: number; prescriptionsIssued: number; prescriptionsCancelled: number; documentsUploaded: number;
}
export interface DoctorInvoicing {
  month: string; doctorId: string; invoicesIssued: number; invoicesCancelled: number; invoicedTnd: string; paidTnd: string; outstandingTnd: string; cancelledTnd: string;
}
export interface PaymentsMonthly { month: string; method: PaymentMethod; payments: number; collectedTnd: string; correctedPayments: number; correctedTnd: string }
export interface ReceivablesBucket { bucketOrder: number; bucket: string; invoices: number; outstandingTnd: string }
export interface OnlinePaymentsMonthly {
  month: string; payments: number; amountTnd: string; providerAmountUsd: string; checkoutAttempts: number; attemptsCompleted: number; attemptsExpired: number; attemptsFailed: number; attemptsOpen: number;
}

export interface AdminStatistics {
  period: StatsPeriod;
  doctors: DoctorRef[];
  appointmentsByStatus: AppointmentsByStatus[];
  outcomes: DoctorOutcomes[];
  leadTimes: DoctorLeadTime[];
  workload: DoctorWorkload[];
  reschedules: DoctorReschedules[];
  patients: PatientsMonthly[];
  ageBands: AgeBand[];
  notifications: NotificationsMonthly[];
  medicalActivity: DoctorMedicalActivity[];
  invoicing: DoctorInvoicing[];
  payments: PaymentsMonthly[];
  receivables: ReceivablesBucket[];
  onlinePayments: OnlinePaymentsMonthly[];
}

export interface ClinicalActivity { month: string; consultationsFinalized: number; consultationDrafts: number; prescriptionsIssued: number; prescriptionsCancelled: number }

export interface DoctorStatistics {
  period: StatsPeriod;
  appointmentsByStatus: AppointmentsByStatus[];
  outcomes: Outcomes[];
  leadTimes: LeadTime[];
  workload: Workload[];
  clinicalActivity: ClinicalActivity[];
}

export interface SecretaryStatistics {
  period: StatsPeriod;
  appointmentsByStatus: AppointmentsByStatus[];
  outcomes: Outcomes[];
  leadTimes: LeadTime[];
  reschedules: Reschedules[];
  patients: PatientsMonthly[];
  notifications: NotificationsMonthly[];
}

export interface NextAppointment { start: string; end: string; status: AppointmentStatus; doctorName: string }
export interface AppointmentsByYear { year: number; status: AppointmentStatus; appointments: number }
export interface InvoiceTotals { invoices: number; cancelled: number; invoicedTnd: string; paidTnd: string; outstandingTnd: string }

export interface PatientStatistics {
  nextAppointment: NextAppointment | null;
  upcomingAppointments: number;
  totalAppointments: number;
  appointmentsByYear: AppointmentsByYear[];
  completedVisits: number;
  invoices: InvoiceTotals;
  documents: number;
}

export const statisticsApi = {
  admin: (months: Months) => http<AdminStatistics>("/statistics/admin", { query: { months } }),
  doctor: (months: Months) => http<DoctorStatistics>("/statistics/doctor", { query: { months } }),
  secretary: (months: Months) => http<SecretaryStatistics>("/statistics/secretary", { query: { months } }),
  patient: () => http<PatientStatistics>("/patients/me/statistics"),
};
