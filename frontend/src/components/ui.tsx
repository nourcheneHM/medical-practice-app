import { useEffect, useRef, type ReactNode } from "react";
import { AlertTriangle, Inbox, X } from "lucide-react";
import type { ApiError } from "../services/http";
import type { AppointmentStatus, InvoiceStatus, NotificationStatus, PaymentStatus } from "../types/domain";
import { t } from "../i18n";
import { initials } from "../utils/format";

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

export function PageHeader({ title, sub, actions }: { title: string; sub?: ReactNode; actions?: ReactNode }) {
  return (
    <div className="page-head">
      <div>
        <h1>{title}</h1>
        {sub && <div className="sub">{sub}</div>}
      </div>
      <div className="spacer" />
      {actions && <div className="row">{actions}</div>}
    </div>
  );
}

export function Kpi({ label, value, unit, trend, trendTone, progress }: { label: string; value: ReactNode; unit?: string; trend?: string; trendTone?: "good" | "bad" | "warn"; progress?: number }) {
  return (
    <div className="card kpi">
      <div className="l">{label}</div>
      <div className="v">
        {value} {unit && <small>{unit}</small>}
      </div>
      {trend && <div className={`t t-${trendTone ?? "good"}`}>{trend}</div>}
      {progress !== undefined && (
        <div className="bar" role="progressbar" aria-valuenow={Math.round(progress * 100)} aria-valuemin={0} aria-valuemax={100}>
          <i style={{ width: `${Math.min(100, progress * 100)}%` }} />
        </div>
      )}
    </div>
  );
}

const APPT_CHIP: Record<AppointmentStatus, string> = { SCHEDULED: "c-blue", CONFIRMED: "c-ok", COMPLETED: "c-grey", CANCELLED: "c-grey", NO_SHOW: "c-bad" };
export function AppointmentChip({ status, inProgress }: { status: AppointmentStatus; inProgress?: boolean }) {
  if (inProgress) return <span className="chip c-teal">In progress</span>;
  return <span className={`chip ${APPT_CHIP[status]}`}>{t(`status.${status}`)}</span>;
}

const INV_CHIP: Record<InvoiceStatus, string> = { DRAFT: "c-grey", SENT: "c-blue", PAID: "c-ok", PARTIALLY_PAID: "c-warn", OVERDUE: "c-bad", CANCELLED: "c-grey" };
export const InvoiceChip = ({ status }: { status: InvoiceStatus }) => <span className={`chip ${INV_CHIP[status]}`}>{t(`invoice.${status}`)}</span>;

const PAY_CHIP: Record<PaymentStatus, string> = { PENDING: "c-blue", SUCCEEDED: "c-ok", FAILED: "c-bad", REFUNDED: "c-grey" };
export const PaymentChip = ({ status }: { status: PaymentStatus }) => <span className={`chip ${PAY_CHIP[status]}`}>{t(`paystatus.${status}`)}</span>;

const NOTIF_CHIP: Record<NotificationStatus, string> = { PENDING: "c-blue", SENT: "c-ok", FAILED: "c-bad" };
export const NotificationChip = ({ status }: { status: NotificationStatus }) => <span className={`chip ${NOTIF_CHIP[status]}`}>{t(`notif.${status}`)}</span>;

export function Avatar({ first, last, large, light }: { first?: string; last?: string; large?: boolean; light?: boolean }) {
  return <div className={`avatar${large ? " lg" : ""}`} style={light ? { background: "#fff" } : undefined} aria-hidden="true">{initials(first, last)}</div>;
}

export function Loading({ label = t("common.loading") }: { label?: string }) {
  return (
    <div className="loading" role="status">
      <span className="spinner" /> {label}
    </div>
  );
}

export function ErrorBox({ error, onRetry }: { error: ApiError; onRetry?: () => void }) {
  return (
    <div className="alert bad" role="alert">
      <AlertTriangle size={18} />
      <div style={{ flex: 1 }}>
        <b>{error.status === 403 ? "Access denied" : error.status === 0 ? "No connection" : "Something went wrong"}</b>
        <div>{error.message}</div>
        {error.status === 403 && <div className="small">This attempt has been recorded in the audit log.</div>}
      </div>
      {onRetry && error.status !== 403 && <button className="btn secondary small" onClick={onRetry}>{t("common.retry")}</button>}
    </div>
  );
}

export function Empty({ text = t("common.none"), children }: { text?: string; children?: ReactNode }) {
  return (
    <div className="empty">
      <Inbox size={30} />
      <div>{text}</div>
      {children}
    </div>
  );
}

export function Modal({ title, onClose, children, footer, wide }: { title: string; onClose: () => void; children: ReactNode; footer?: ReactNode; wide?: boolean }) {
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onClose();
    document.addEventListener("keydown", onKey);
    ref.current?.querySelector<HTMLElement>("input, select, textarea, button")?.focus();
    return () => document.removeEventListener("keydown", onKey);
  }, [onClose]);
  return (
    <div className="modal-back" onMouseDown={(e) => e.target === e.currentTarget && onClose()}>
      <div className="card modal" role="dialog" aria-modal="true" aria-label={title} ref={ref} style={wide ? { maxWidth: 760 } : undefined}>
        <div className="card-head">
          <h2>{title}</h2>
          <div className="spacer" />
          <button className="iconbtn" onClick={onClose} aria-label={t("common.close")}><X size={16} /></button>
        </div>
        <div className="pad">{children}</div>
        {footer && <div className="foot">{footer}</div>}
      </div>
    </div>
  );
}

/** Asks before any destructive action (spec: "confirmation before destructive actions"). */
export function ConfirmDialog({ title, message, confirmLabel, danger, busy, onConfirm, onCancel, children }: { title: string; message: ReactNode; confirmLabel: string; danger?: boolean; busy?: boolean; onConfirm: () => void; onCancel: () => void; children?: ReactNode }) {
  return (
    <Modal title={title} onClose={onCancel} footer={
      <>
        <button className="btn secondary" onClick={onCancel}>{t("common.cancel")}</button>
        <button className={`btn${danger ? " danger" : ""}`} onClick={onConfirm} disabled={busy}>{busy ? <span className="spinner" /> : null}{confirmLabel}</button>
      </>
    }>
      <p>{message}</p>
      {children}
    </Modal>
  );
}

/** Renders **bold** without innerHTML: the text of an answer can never inject markup. */
export function RichText({ text }: { text: string }) {
  return (
    <>
      {text.split("\n").map((line, li) => (
        <span key={li}>
          {li > 0 && <br />}
          {line.split(/\*\*(.+?)\*\*/g).map((part, i) => (i % 2 ? <b key={i}>{part}</b> : <span key={i}>{part}</span>))}
        </span>
      ))}
    </>
  );
}
