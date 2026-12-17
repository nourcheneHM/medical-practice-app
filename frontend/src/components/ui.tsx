import { useEffect, useRef, type ReactNode } from "react";
import { AlertTriangle, ChevronLeft, ChevronRight, Inbox, Phone, X } from "lucide-react";
import type { ApiError } from "../services/http";
import { messageFor } from "../services/errors";
import type { AppointmentStatus, InvoiceStatus, NotificationStatus, PaymentState } from "../types/domain";
import { APPOINTMENT_STATUS, INVOICE_STATUS, NOTIFICATION_STATUS, PAYMENT_STATE } from "../i18n/labels";
import { initials } from "../utils/format";
import { config } from "../config";
import { t } from "../i18n";

export function Card({ title, actions, children, className = "", pad = false }: { title?: ReactNode; actions?: ReactNode; children: ReactNode; className?: string; pad?: boolean }) {
  return (
    <section className={`card ${className}`}>
      {(title || actions) && (
        <div className="card-head">
          {title && <h2>{title}</h2>}
          <div className="spacer" />
          {actions}
        </div>
      )}
      <div className={pad ? "pad" : undefined}>{children}</div>
    </section>
  );
}

/** `hello`: the larger title of the home pages. */
export function PageHeader({ title, sub, actions, hello }: { title: string; sub?: ReactNode; actions?: ReactNode; hello?: boolean }) {
  return (
    <div className={`page-head${hello ? " hello" : ""}`}>
      <div>
        <h1>{title}</h1>
        {sub && <div className="sub">{sub}</div>}
      </div>
      <div className="spacer" />
      {actions && <div className="row">{actions}</div>}
    </div>
  );
}

const APPT_CHIP: Record<AppointmentStatus, string> = { PLANIFIE: "c-blue", CONFIRME: "c-ok", TERMINE: "c-grey", ANNULE: "c-grey", ABSENT: "c-bad" };
export const AppointmentChip = ({ status }: { status: AppointmentStatus }) => <span className={`chip ${APPT_CHIP[status]}`}>{APPOINTMENT_STATUS[status]}</span>;

const INV_CHIP: Record<InvoiceStatus, string> = { DRAFT: "c-grey", ISSUED: "c-blue", PAID: "c-ok", CANCELLED: "c-grey" };
export const InvoiceChip = ({ status }: { status: InvoiceStatus }) => <span className={`chip ${INV_CHIP[status]}`}>{INVOICE_STATUS[status]}</span>;

const STATE_CHIP: Record<PaymentState, string> = { UNPAID: "c-warn", PARTIALLY_PAID: "c-blue", PAID: "c-ok" };
export const PaymentStateChip = ({ state }: { state: PaymentState }) => <span className={`chip ${STATE_CHIP[state]}`}>{PAYMENT_STATE[state]}</span>;

const NOTIF_CHIP: Record<NotificationStatus, string> = { PENDING: "c-blue", SENDING: "c-blue", SENT: "c-ok", FAILED: "c-bad", SKIPPED: "c-warn", CANCELLED: "c-grey" };
export const NotificationChip = ({ status }: { status: NotificationStatus }) => <span className={`chip ${NOTIF_CHIP[status]}`}>{NOTIFICATION_STATUS[status]}</span>;

export function Avatar({ first, last, large }: { first?: string | null; last?: string | null; large?: boolean }) {
  return <div className={`avatar${large ? " lg" : ""}`} aria-hidden="true">{initials(first, last)}</div>;
}

/** Placeholder lines while a request runs. */
export function Loading({ label = t("Chargement…") }: { label?: string }) {
  return (
    <div className="loading" role="status">
      <span className="skel" /><span className="skel" /><span className="skel" />
      <span className="sr-only">{label}</span>
    </div>
  );
}

/** Error of a page or a list, with the message of the central mapping (G-38). */
export function ErrorBox({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  return (
    <div className="alert bad" role="alert">
      <AlertTriangle size={18} />
      <div style={{ flex: 1 }}>{messageFor(error)}</div>
      {onRetry && error.status !== 403 && error.status !== 404 && <button className="btn secondary small" onClick={onRetry}>{t("Réessayer")}</button>}
    </div>
  );
}

export function Empty({ text = t("Rien à afficher."), children }: { text?: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <Inbox size={30} />
      <div>{text}</div>
      {children}
    </div>
  );
}

export function Modal({ title, onClose, children, footer, wide, xl }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode; wide?: boolean; xl?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  const close = useRef(onClose);
  close.current = onClose;
  useEffect(() => {
    // Escape closes only the topmost dialog (a preview or a confirmation opened over another dialog).
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== "Escape") return;
      const dialogs = document.querySelectorAll(".modal-back > .modal");
      if (dialogs[dialogs.length - 1] === ref.current) close.current();
    };
    document.addEventListener("keydown", onKey);
    ref.current?.querySelector<HTMLElement>("input, select, textarea")?.focus();
    return () => document.removeEventListener("keydown", onKey);
  }, []);
  return (
    <div className="modal-back" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="card modal" role="dialog" aria-modal="true" aria-label={title} ref={ref} style={xl ? { maxWidth: 1080 } : wide ? { maxWidth: 780 } : undefined}>
        <div className="card-head">
          <h2>{title}</h2>
          <div className="spacer" />
          <button className="iconbtn" onClick={onClose} aria-label={t("Fermer")}><X size={16} /></button>
        </div>
        <div className="pad">{children}</div>
        {footer && <div className="foot">{footer}</div>}
      </div>
    </div>
  );
}

/** Asks before any definitive action. The confirm button is disabled while the request runs (no double submission). */
export function ConfirmDialog({ title, message, confirmLabel, cancelLabel = t("Retour"), danger, busy, confirmDisabled, onConfirm, onCancel, children }: {
  title: string; message: ReactNode; confirmLabel: string; cancelLabel?: string; danger?: boolean; busy?: boolean; confirmDisabled?: boolean; onConfirm: () => void; onCancel: () => void; children?: ReactNode;
}) {
  return (
    <Modal title={title} onClose={onCancel} footer={
      <>
        <button className="btn secondary" onClick={onCancel} disabled={busy}>{cancelLabel}</button>
        <button className={`btn${danger ? " danger" : ""}`} onClick={onConfirm} disabled={busy || confirmDisabled} data-testid="confirm-action">{busy ? <span className="spinner" /> : null}{confirmLabel}</button>
      </>
    }>
      <div className="form">
        <div>{message}</div>
        {children}
      </div>
    </Modal>
  );
}

/** Previous / next for paged lists. `totalPages` may be absent (audit pages): it is computed from totalElements. */
export function Pager({ page, size, totalElements, totalPages, onPage }: { page: number; size: number; totalElements: number; totalPages?: number; onPage: (p: number) => void }) {
  const pages = totalPages ?? Math.max(1, Math.ceil(totalElements / Math.max(1, size)));
  if (totalElements <= size && page === 0) return null;
  return (
    <div className="pager">
      <span className="small muted">{t(totalElements > 1 ? "{n} résultats · page {page} sur {pages}" : "{n} résultat · page {page} sur {pages}", { n: totalElements, page: page + 1, pages: Math.max(1, pages) })}</span>
      <div className="spacer" />
      <button className="iconbtn" onClick={() => onPage(page - 1)} disabled={page <= 0} aria-label={t("Page précédente")}><ChevronLeft size={16} /></button>
      <button className="iconbtn" onClick={() => onPage(page + 1)} disabled={page + 1 >= pages} aria-label={t("Page suivante")}><ChevronRight size={16} /></button>
    </div>
  );
}

/** The practice phone (VITE_PRACTICE_PHONE) as a tel: link, or nothing when it is not configured (decision B-03). */
export function PracticePhone({ prefix }: { prefix?: string }) {
  if (!config.practicePhone) return null;
  return <>{prefix ?? t(" au ")}<a href={`tel:${config.practicePhone.replace(/\s+/g, "")}`} className="nowrap"><Phone size={13} /> {config.practicePhone}</a></>;
}

/** Labelled form field with the field error of a 400 VALIDATION_FAILED. */
export function Field({ label, hint, error, children }: { label: string; hint?: ReactNode; error?: string; children: ReactNode }) {
  return (
    <label className="field">
      {label}
      {hint && <span className="hint">{hint}</span>}
      {children}
      {error && <span className="error-text">{error}</span>}
    </label>
  );
}

export function KeyValue({ items }: { items: [string, ReactNode][] }) {
  return (
    <dl className="kv">
      {items.map(([k, v]) => (
        <div className="kv-row" key={k}>
          <dt>{k}</dt>
          <dd>{v ?? "-"}</dd>
        </div>
      ))}
    </dl>
  );
}
