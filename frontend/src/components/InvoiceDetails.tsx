import { Download } from "lucide-react";
import { InvoiceChip, Modal, PaymentChip } from "./ui";
import type { Invoice } from "../types/domain";
import { openInvoicePdf } from "../utils/invoicePrint";
import { fmtDate, fmtDateTime, fmtMoney } from "../utils/format";
import { t } from "../i18n";

/** One invoice with its lines and the history of its payments (pending, paid, failed), CDC 3.6. */
export function InvoiceDetails({ inv, onClose, showPatient }: { inv: Invoice; onClose: () => void; showPatient?: boolean }) {
  const payments = [...inv.payments].sort((a, b) => (b.paidAt ?? "").localeCompare(a.paidAt ?? ""));
  return (
    <Modal title={inv.number ? `Invoice ${inv.number}` : "Draft invoice"} wide onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>Close</button><button className="btn" onClick={() => openInvoicePdf(inv)}><Download size={15} /> PDF</button></>
    }>
      <div className="form">
        <div className="row"><InvoiceChip status={inv.status} /><span className="muted small">{inv.issueDate ? `Issued ${fmtDate(`${inv.issueDate}T12:00:00Z`)}` : "Not issued"}{inv.dueDate ? ` · due ${fmtDate(`${inv.dueDate}T12:00:00Z`)}` : ""}</span></div>
        <dl className="kv narrow">
          {showPatient && <><dt>Patient</dt><dd>{inv.patientName}</dd></>}
          <dt>Doctor</dt><dd>{inv.doctorName}</dd>
          <dt>Total</dt><dd>{fmtMoney(inv.total)}</dd>
          <dt>Paid</dt><dd>{fmtMoney(inv.paid)}</dd>
          <dt>Balance</dt><dd className={inv.total - inv.paid > 0 ? "t-warn" : ""}>{fmtMoney(Math.max(0, inv.total - inv.paid))}</dd>
        </dl>
        <div className="table-wrap" style={{ padding: 0 }}>
          <table className="table">
            <thead><tr><th>Service</th><th className="num">Qty</th><th className="num">Unit price</th><th className="num">Amount</th></tr></thead>
            <tbody>{inv.lines.map((l, i) => <tr key={i}><td>{l.description}</td><td className="num">{l.quantity}</td><td className="num">{fmtMoney(l.unitPrice)}</td><td className="num">{fmtMoney(l.quantity * l.unitPrice)}</td></tr>)}</tbody>
          </table>
        </div>
        <h3>Payments</h3>
        {payments.length ? (
          <div className="table-wrap" style={{ padding: 0 }}>
            <table className="table">
              <thead><tr><th>Date</th><th>Method</th><th className="num">Amount</th><th>Status</th></tr></thead>
              <tbody>{payments.map((p) => <tr key={p.id}><td className="num">{p.paidAt ? fmtDateTime(p.paidAt) : "-"}</td><td>{t(`payment.${p.method}`)}</td><td className="num">{fmtMoney(p.amount)}</td><td><PaymentChip status={p.status} /></td></tr>)}</tbody>
            </table>
          </div>
        ) : <p className="muted small">No payment yet.</p>}
        <p className="small muted">A failed online payment changes nothing on the invoice: the balance stays due and the patient can try again.</p>
      </div>
    </Modal>
  );
}
