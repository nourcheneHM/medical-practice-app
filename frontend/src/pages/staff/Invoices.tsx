import { useState } from "react";
import { useSearchParams } from "react-router-dom";
import { Download, Eye, FilePlus2, Plus, Send, Trash2, Wallet } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, InvoiceChip, Loading, Modal, PageHeader } from "../../components/ui";
import { InvoiceDetails } from "../../components/InvoiceDetails";
import type { Invoice, InvoiceLine, InvoiceStatus, Patient } from "../../types/domain";
import { fmtDate, fmtMoney } from "../../utils/format";
import { openInvoicePdf } from "../../utils/invoicePrint";
import { t } from "../../i18n";

const STATUSES: InvoiceStatus[] = ["DRAFT", "SENT", "PARTIALLY_PAID", "OVERDUE", "PAID", "CANCELLED"];

export function Invoices() {
  useDocumentTitle("Invoices");
  const { user } = useAuth();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const status = (params.get("status") as InvoiceStatus | null) ?? undefined;
  const patientId = params.get("patient") ?? undefined;
  const list = useAsync(() => api.listInvoices({ status, patientId }), [status, patientId]);
  const [creating, setCreating] = useState(false);
  const [paying, setPaying] = useState<Invoice | null>(null);
  const [issuing, setIssuing] = useState<Invoice | null>(null);
  const [open, setOpen] = useState<Invoice | null>(null);
  const [busy, setBusy] = useState(false);
  const canEdit = user?.role === "SECRETARY" || user?.role === "DOCTOR";
  const isSecretary = user?.role === "SECRETARY";
  const totals = (list.data ?? []).reduce((s, i) => ({ total: s.total + i.total, due: s.due + (["SENT", "PARTIALLY_PAID", "OVERDUE"].includes(i.status) ? i.total - i.paid : 0) }), { total: 0, due: 0 });

  async function issue(inv: Invoice) {
    setBusy(true);
    try {
      const r = await api.issueInvoice(inv.id);
      toast(`Invoice ${r.number} issued. The patient can now see and pay it.`);
      setIssuing(null);
      list.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Issue failed.", true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <PageHeader title="Invoices" sub={user?.role === "DOCTOR" ? "Invoices of your consultations." : user?.role === "ADMIN" ? "Read only." : "Create, issue and record payments. Card data is never stored."}
        actions={canEdit && <button className="btn" onClick={() => setCreating(true)}><FilePlus2 size={16} /> New invoice</button>} />
      <div className="card">
        <div className="card-head">
          <div className="tabs" role="tablist" style={{ flexWrap: "wrap" }}>
            <button className={!status ? "on" : ""} onClick={() => setParams(patientId ? { patient: patientId } : {})}>All</button>
            {STATUSES.map((s) => <button key={s} className={status === s ? "on" : ""} onClick={() => setParams({ status: s, ...(patientId ? { patient: patientId } : {}) })}>{t(`invoice.${s}`)}</button>)}
          </div>
          {patientId && <button className="btn ghost small" onClick={() => setParams(status ? { status } : {})}>Clear patient filter</button>}
          <span className="small muted right">{list.data?.length ?? 0} invoices · {fmtMoney(totals.total)} · still due {fmtMoney(totals.due)}</span>
        </div>
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Number</th><th>Patient</th><th>Doctor</th><th>Issued</th><th>Due</th><th>Total</th><th>Paid</th><th>Status</th><th /></tr></thead>
              <tbody>
                {list.data.slice(0, 200).map((i) => (
                  <tr key={i.id}>
                    <td className="strong num">{i.number ?? <span className="muted">Draft</span>}</td>
                    <td>{i.patientName}</td>
                    <td className="muted">{i.doctorName}</td>
                    <td>{i.issueDate ? fmtDate(`${i.issueDate}T12:00:00Z`) : "-"}</td>
                    <td>{i.dueDate ? fmtDate(`${i.dueDate}T12:00:00Z`) : "-"}</td>
                    <td className="num">{fmtMoney(i.total)}</td>
                    <td className="num">{fmtMoney(i.paid)}</td>
                    <td><InvoiceChip status={i.status} />{i.status !== "PAID" && i.payments.some((p) => p.status === "FAILED") && <span className="small t-bad" title="An online payment failed"> · failed attempt</span>}</td>
                    <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                      <button className="btn ghost small" onClick={() => setOpen(i)} aria-label="Details and payments" title="Details and payments"><Eye size={14} /></button>
                      <button className="btn ghost small" onClick={() => openInvoicePdf(i)} aria-label="Download PDF" title="Download PDF"><Download size={14} /></button>
                      {canEdit && i.status === "DRAFT" && <button className="btn ghost small" onClick={() => setIssuing(i)}><Send size={14} /> Issue</button>}
                      {isSecretary && ["SENT", "PARTIALLY_PAID", "OVERDUE"].includes(i.status) && <button className="btn ghost small" onClick={() => setPaying(i)}><Wallet size={14} /> Payment</button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
            {list.data.length > 200 && <p className="small muted pad">Showing the 200 most recent. Filter by status to see more.</p>}
          </div>
        ) : <Empty text="No invoice for this filter." />)}
      </div>
      {creating && <CreateInvoice onClose={() => setCreating(false)} onCreated={() => { setCreating(false); list.reload(); }} presetPatient={patientId} />}
      {open && <InvoiceDetails inv={open} showPatient onClose={() => setOpen(null)} />}
      {paying && <PaymentModal inv={paying} onClose={() => setPaying(null)} onDone={() => { setPaying(null); list.reload(); }} />}
      {issuing && (
        <ConfirmDialog title="Issue this invoice?" confirmLabel="Issue" busy={busy} onCancel={() => setIssuing(null)} onConfirm={() => issue(issuing)}
          message={`Issuing gives the invoice its final sequential number (it can never be reused) and makes it visible to ${issuing.patientName}. Total: ${fmtMoney(issuing.total)}.`} />
      )}
    </div>
  );
}

function CreateInvoice({ onClose, onCreated, presetPatient }: { onClose: () => void; onCreated: () => void; presetPatient?: string }) {
  const toast = useToast();
  const { user } = useAuth();
  const doctors = useAsync(() => api.listDoctors(), []);
  const types = useAsync(() => api.listAppointmentTypes(), []);
  const preset = useAsync(() => (presetPatient ? api.getPatient(presetPatient) : Promise.resolve(null)), [presetPatient]);
  const [q, setQ] = useState("");
  const [patient, setPatient] = useState<Patient | null>(null);
  const [doctorId, setDoctorId] = useState("");
  const [lines, setLines] = useState<InvoiceLine[]>([{ description: "Consultation", quantity: 1, unitPrice: 50 }]);
  const [due, setDue] = useState(15);
  const [busy, setBusy] = useState(false);
  const found = useAsync(() => (q.trim().length >= 2 ? api.searchPatients(q) : Promise.resolve([])), [q]);
  const chosen = patient ?? preset.data ?? null;
  const myDoctor = user?.role === "DOCTOR" ? doctors.data?.find((d) => d.userId === user.id)?.id : undefined;
  const doctor = myDoctor ?? (doctorId || doctors.data?.[0]?.id || "");
  const total = lines.reduce((s, l) => s + l.quantity * l.unitPrice, 0);

  async function create() {
    if (!chosen) return;
    setBusy(true);
    try {
      await api.createInvoice({ patientId: chosen.id, doctorId: doctor, lines, dueInDays: due });
      toast("Draft invoice created. Issue it to give it a number.");
      onCreated();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Creation failed.", true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title="New invoice (draft)" wide onClose={onClose} footer={
      <><span className="muted" style={{ marginRight: "auto" }}>Total <b>{fmtMoney(total)}</b></span><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" disabled={!chosen || busy || !lines.length} onClick={create}>Create draft</button></>
    }>
      <div className="form">
        {chosen ? (
          <div className="row"><b>{chosen.firstName} {chosen.lastName}</b><span className="muted small">{chosen.phone}</span>{!presetPatient && <button className="btn ghost small" onClick={() => { setPatient(null); setQ(""); }}>Change</button>}</div>
        ) : (
          <>
            <label className="field">Patient<input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search by name or phone" autoFocus /></label>
            {(found.data ?? []).slice(0, 5).map((p) => <button key={p.id} className="btn secondary" style={{ justifyContent: "flex-start" }} onClick={() => setPatient(p)}>{p.firstName} {p.lastName} <span className="small muted">· {p.phone}</span></button>)}
          </>
        )}
        <div className="form-grid">
          {!myDoctor && (
            <label className="field">Doctor<select value={doctor} onChange={(e) => setDoctorId(e.target.value)}>{(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>Dr. {d.firstName} {d.lastName}</option>)}</select></label>
          )}
          <label className="field">Payment due in (days)<input type="number" min={0} max={90} value={due} onChange={(e) => setDue(Number(e.target.value))} /></label>
        </div>
        <h3>Lines</h3>
        {lines.map((l, i) => (
          <div key={i} className="row" style={{ alignItems: "flex-end" }}>
            <label className="field" style={{ flex: 3 }}>Description
              <input list="service-names" value={l.description} onChange={(e) => {
                const type = types.data?.find((x) => x.name === e.target.value);
                setLines(lines.map((x, k) => (k === i ? { ...x, description: e.target.value, unitPrice: type ? type.price : x.unitPrice } : x)));
              }} />
            </label>
            <label className="field" style={{ width: 80 }}>Qty<input type="number" min={1} value={l.quantity} onChange={(e) => setLines(lines.map((x, k) => (k === i ? { ...x, quantity: Number(e.target.value) } : x)))} /></label>
            <label className="field" style={{ width: 130 }}>Unit price (TND)<input type="number" min={0} step="0.001" value={l.unitPrice} onChange={(e) => setLines(lines.map((x, k) => (k === i ? { ...x, unitPrice: Number(e.target.value) } : x)))} /></label>
            <button className="iconbtn" aria-label="Remove line" onClick={() => setLines(lines.filter((_, k) => k !== i))}><Trash2 size={15} /></button>
          </div>
        ))}
        <datalist id="service-names">{(types.data ?? []).map((x) => <option key={x.id} value={x.name} />)}</datalist>
        <button className="btn ghost small" style={{ alignSelf: "flex-start" }} onClick={() => setLines([...lines, { description: "", quantity: 1, unitPrice: 0 }])}><Plus size={14} /> Add a line</button>
        <p className="small muted">Never put a diagnosis on an invoice: describe the service only.</p>
      </div>
    </Modal>
  );
}

function PaymentModal({ inv, onClose, onDone }: { inv: Invoice; onClose: () => void; onDone: () => void }) {
  const toast = useToast();
  const balance = Math.round((inv.total - inv.paid) * 1000) / 1000;
  const [amount, setAmount] = useState(balance);
  const [method, setMethod] = useState<"CASH" | "CARD" | "TRANSFER">("CASH");
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true);
    try {
      const r = await api.recordPayment(inv.id, amount, method);
      toast(`Payment recorded. Invoice ${r.number} is now ${t(`invoice.${r.status}`).toLowerCase()}.`);
      onDone();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Payment failed.", true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={`Record a payment · ${inv.number}`} onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" disabled={busy || amount <= 0 || amount > balance} onClick={save}>Record {fmtMoney(amount || 0)}</button></>
    }>
      <div className="form">
        <p>{inv.patientName} · balance due <b>{fmtMoney(balance)}</b></p>
        <div className="form-grid">
          <label className="field">Amount (TND)<input type="number" min={0.001} max={balance} step="0.001" value={amount} onChange={(e) => setAmount(Number(e.target.value))} aria-invalid={amount > balance} /></label>
          <label className="field">Method<select value={method} onChange={(e) => setMethod(e.target.value as typeof method)}><option value="CASH">Cash</option><option value="CARD">Card (terminal)</option><option value="TRANSFER">Transfer</option></select></label>
        </div>
        {amount > balance && <span className="error-text">The amount cannot exceed the balance.</span>}
        <p className="small muted">Below the balance, the invoice becomes partially paid. Card numbers are never typed into the application.</p>
      </div>
    </Modal>
  );
}
