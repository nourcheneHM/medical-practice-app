import { config, isMock } from "../config";
import type { Invoice } from "../types/domain";
import { fmtDate, fmtMoney } from "./format";

const esc = (s: string) => s.replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[c]!);

/**
 * Live: the backend generates the PDF (HTML template to PDF, FR-4.1). Mock: a printable page the browser can save
 * as PDF. Every value is escaped. The invoice never shows a diagnosis.
 */
export function openInvoicePdf(inv: Invoice) {
  if (!isMock) {
    window.open(`${config.apiUrl}/api/invoices/${inv.id}/pdf`, "_blank", "noopener");
    return;
  }
  const lines = inv.lines.map((l) => `<tr><td>${esc(l.description)}</td><td class="n">${l.quantity}</td><td class="n">${fmtMoney(l.unitPrice)}</td><td class="n">${fmtMoney(l.quantity * l.unitPrice)}</td></tr>`).join("");
  const html = `<!doctype html><html lang="en"><head><meta charset="utf-8"><title>${esc(inv.number ?? "Draft invoice")}</title>
<style>body{font-family:"Segoe UI",Arial,sans-serif;color:#102231;margin:40px;font-size:14px}h1{color:#0E7C86;margin:0}table{width:100%;border-collapse:collapse;margin:24px 0}
td,th{border-bottom:1px solid #E2E8EE;padding:8px;text-align:left}.n{text-align:right}.tot td{font-weight:700;border:0}.muted{color:#5D6E7E}.head{display:flex;justify-content:space-between}
@media print{button{display:none}}</style></head><body>
<div class="head"><div><h1>CabinetCare</h1><div class="muted">Medical practice · Tunis</div></div><div style="text-align:right"><h2 style="margin:0">${esc(inv.number ?? "DRAFT")}</h2>
<div class="muted">Issued ${inv.issueDate ? fmtDate(`${inv.issueDate}T12:00:00Z`) : "-"} · Due ${inv.dueDate ? fmtDate(`${inv.dueDate}T12:00:00Z`) : "-"}</div></div></div>
<p><b>Patient:</b> ${esc(inv.patientName)}<br><b>Doctor:</b> ${esc(inv.doctorName)}</p>
<table><thead><tr><th>Description</th><th class="n">Qty</th><th class="n">Unit price</th><th class="n">Amount</th></tr></thead><tbody>${lines}</tbody>
<tfoot><tr class="tot"><td colspan="3" class="n">Total</td><td class="n">${fmtMoney(inv.total)}</td></tr><tr><td colspan="3" class="n">Paid</td><td class="n">${fmtMoney(inv.paid)}</td></tr>
<tr class="tot"><td colspan="3" class="n">Balance due</td><td class="n">${fmtMoney(inv.total - inv.paid)}</td></tr></tfoot></table>
<p class="muted">Synthetic demo invoice. Card details are handled only by the payment provider and never stored by the practice.</p>
<button onclick="print()">Print or save as PDF</button></body></html>`;
  const url = URL.createObjectURL(new Blob([html], { type: "text/html" }));
  window.open(url, "_blank", "noopener");
  setTimeout(() => URL.revokeObjectURL(url), 60_000);
}
