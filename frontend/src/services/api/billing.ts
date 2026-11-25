import { http } from "../http";
import type {
  AdminAuditEntry, Alert, AuditPage, BillingItem, Dataset, DeskMethod, InvoiceDetail, InvoiceListItem, InvoiceStatus, LedgerEntry, LineInput,
  NotificationListItem, NotificationStatus, NotificationView, Page, PatientInvoice, PatientInvoiceListItem, Payment, PaymentMethod, PaymentState,
  PaymentStatus,
} from "../../types/domain";

/** Invoices and desk payments: SECRETARY. Money is always a decimal string. */
export const invoicesApi = {
  list: (q: { status?: InvoiceStatus; paymentState?: PaymentState; patientId?: string; from?: string; to?: string; alert?: boolean; page?: number; size?: number }) =>
    http<Page<InvoiceListItem>>("/invoices", { query: q }),
  get: (id: string) => http<InvoiceDetail>(`/invoices/${id}`),
  /** From a TERMINE appointment; `unitPrice` overrides the price list for a line. */
  create: (appointmentId: string, lines: LineInput[]) => http<InvoiceDetail>("/invoices", { body: { appointmentId, lines } }),
  replaceLines: (id: string, lines: LineInput[]) => http<InvoiceDetail>(`/invoices/${id}`, { method: "PUT", body: { lines } }),
  issue: (id: string) => http<InvoiceDetail>(`/invoices/${id}/issue`, { method: "POST" }),
  cancel: (id: string, reason: string) => http<InvoiceDetail>(`/invoices/${id}/cancel`, { body: { reason } }),
  /** `idempotencyKey`: one UUID per payment form, reused on retry (200 = already recorded with this key). */
  pay: (id: string, input: { method: DeskMethod; amount: string; paidAt?: string; reference?: string }, idempotencyKey: string) =>
    http<Payment>(`/invoices/${id}/payments`, { body: input, headers: { "Idempotency-Key": idempotencyKey } }),
};

/** Price list, ledger, corrections, alerts (ADMIN; alerts and items readable by SECRETARY). */
export const billingAdminApi = {
  items: (active?: boolean) => http<BillingItem[]>("/billing/items", { query: { active } }),
  createItem: (input: { label: string; unitPrice: string; active?: boolean }) => http<BillingItem>("/billing/items", { body: input }),
  updateItem: (id: string, input: { label: string; unitPrice: string; active: boolean }) => http<BillingItem>(`/billing/items/${id}`, { method: "PUT", body: input }),
  ledger: (q: { invoiceNumber?: string; from?: string; to?: string; method?: PaymentMethod; status?: PaymentStatus; page?: number; size?: number }) =>
    http<Page<LedgerEntry>>("/billing/payments", { query: q }),
  correct: (paymentId: string, reason: string) => http<Payment>(`/payments/${paymentId}/corrections`, { body: { reason } }),
  alerts: (resolved?: boolean) => http<Alert[]>("/billing/alerts", { query: { resolved } }),
  resolveAlert: (id: string, note: string) => http<Alert>(`/billing/alerts/${id}/resolve`, { body: { note } }),
};

/** The patient's own invoices. */
export const myInvoicesApi = {
  list: () => http<PatientInvoiceListItem[]>("/patients/me/invoices"),
  get: (id: string) => http<PatientInvoice>(`/patients/me/invoices/${id}`),
  checkout: (id: string) => http<{ checkoutUrl: string }>(`/patients/me/invoices/${id}/checkout`, { method: "POST" }),
};

/** E-mail follow-up (SECRETARY). */
export const notificationsApi = {
  list: (q: { status?: NotificationStatus; from?: string; to?: string; page?: number; size?: number }) => http<Page<NotificationListItem>>("/notifications", { query: q }),
  /** 201 new notification, 200 the same one on a double click, 409 NOTIFICATION_NOT_RESENDABLE. */
  resend: (id: string) => http<NotificationView>(`/notifications/${id}/resend`, { method: "POST" }),
};

/** Audit log (ADMIN, metadata only; consulting it is itself audited) and reporting datasets (ADMIN). */
export const auditApi = {
  list: (q: { from?: string; to?: string; patientId?: string; actorId?: string; action?: string; targetType?: string; page?: number; size?: number }) =>
    http<AuditPage<AdminAuditEntry>>("/audit", { query: q }),
};

export const reportingApi = {
  datasets: () => http<Dataset[]>("/reporting/datasets"),
};
