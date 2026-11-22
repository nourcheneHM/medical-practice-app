import { useEffect, useRef, useState } from "react";
import { useNavigate, useParams, useSearchParams, Link } from "react-router-dom";
import { CreditCard, Download, Eye, Lock, ShieldCheck, XCircle } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { Empty, ErrorBox, InvoiceChip, Loading } from "../../components/ui";
import { InvoiceDetails } from "../../components/InvoiceDetails";
import type { Invoice } from "../../types/domain";
import { openInvoicePdf } from "../../utils/invoicePrint";
import { fmtDate, fmtMoney } from "../../utils/format";
import { isMock } from "../../config";

export function MyInvoices() {
  useDocumentTitle("My invoices");
  const toast = useToast();
  const navigate = useNavigate();
  const list = useAsync(() => api.myInvoices(), []);
  const [busy, setBusy] = useState<string | null>(null);
  const [open, setOpen] = useState<Invoice | null>(null);
  const [params, setParams] = useSearchParams();
  const announced = useRef<string | null>(null);

  // Back from Stripe Checkout (success_url / cancel_url). The status itself comes from Stripe's webhook to the backend.
  useEffect(() => {
    const r = params.get("payment");
    if (!r || announced.current === r) return;
    announced.current = r;
    if (r === "success") toast("Payment sent. Its status updates as soon as Stripe confirms it.");
    else if (r === "failed") toast("The payment was declined. Nothing was charged; you can try again.", true);
    else toast("Payment cancelled. Nothing was charged.");
    setParams({}, { replace: true });
  }, [params, setParams, toast]);

  async function pay(id: string) {
    setBusy(id);
    try {
      const { checkoutUrl } = await api.startOnlinePayment(id);
      // Live: Stripe Checkout (hosted page). Demo: the in-app test checkout.
      if (checkoutUrl.startsWith("/")) navigate(checkoutUrl);
      else window.location.assign(checkoutUrl);
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Payment could not start.", true);
      setBusy(null);
    }
  }

  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>My invoices</h1><div className="sub">Download your invoices and pay online. Card details go only to the payment provider.</div></div></div>
      {list.loading && <Loading />}
      {list.error && <ErrorBox error={list.error} onRetry={list.reload} />}
      {list.data && (
        <div className="card">
          {list.data.length ? (
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>Number</th><th>Date</th><th>Doctor</th><th>Total</th><th>Balance</th><th>Status</th><th /></tr></thead>
                <tbody>
                  {list.data.map((i) => (
                    <tr key={i.id}>
                      <td className="strong num">{i.number}</td>
                      <td>{i.issueDate ? fmtDate(`${i.issueDate}T12:00:00Z`) : "-"}</td>
                      <td>{i.doctorName}</td>
                      <td className="num">{fmtMoney(i.total)}</td>
                      <td className="num">{fmtMoney(i.total - i.paid)}</td>
                      <td><InvoiceChip status={i.status} />{lastFailed(i) && <div className="small t-bad" style={{ marginTop: 3 }}>Last payment failed</div>}{i.payments.some((p) => p.status === "PENDING") && <div className="small muted" style={{ marginTop: 3 }}>Payment pending</div>}</td>
                      <td style={{ textAlign: "right" }}>
                        <div className="row" style={{ justifyContent: "flex-end" }}>
                          <button className="btn ghost small" onClick={() => setOpen(i)}><Eye size={14} /> Details</button>
                          <button className="btn ghost small" onClick={() => openInvoicePdf(i)}><Download size={14} /> PDF</button>
                          {["SENT", "PARTIALLY_PAID", "OVERDUE"].includes(i.status) && (
                            <button className="btn small" disabled={busy === i.id} onClick={() => pay(i.id)}><CreditCard size={14} /> Pay {fmtMoney(i.total - i.paid)}</button>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <Empty text="No invoice yet." />}
        </div>
      )}
      {open && <InvoiceDetails inv={open} onClose={() => setOpen(null)} />}
      <p className="small muted" style={{ marginTop: 12 }}><Lock size={12} /> Payments are processed by Stripe{isMock ? " (test mode in this demo)" : ""}. The practice never stores card numbers.</p>
    </div>
  );
}

function lastFailed(i: Invoice) {
  const last = [...i.payments].sort((a, b) => (b.paidAt ?? "").localeCompare(a.paidAt ?? ""))[0];
  return last?.status === "FAILED" && i.status !== "PAID";
}

/** Demo of the hosted checkout. In live mode the patient is on Stripe's own page instead, never on ours. */
export function CheckoutDemo() {
  useDocumentTitle("Test payment");
  const { id = "" } = useParams();
  const navigate = useNavigate();
  const toast = useToast();
  const list = useAsync(() => api.myInvoices(), []);
  const inv = list.data?.find((i) => i.id === id);
  const [busy, setBusy] = useState(false);

  async function pay(outcome: "SUCCEEDED" | "FAILED") {
    setBusy(true);
    try {
      await api.confirmDemoPayment(id, outcome);
      if (outcome === "FAILED") {
        navigate("/patient/invoices?payment=failed");
        return;
      }
      toast("Payment received. A receipt has been sent by email.");
      navigate("/patient/invoices");
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Payment failed.", true);
      setBusy(false);
    }
  }

  return (
    <div className="pub-main">
      <div className="card pad form" style={{ maxWidth: 480, margin: "30px auto" }}>
        <div className="row"><ShieldCheck color="var(--ok)" /><h1 style={{ fontSize: 20 }}>Test payment page</h1><span className="chip c-warn right">TEST MODE</span></div>
        <p className="muted small">This page stands in for the payment provider's hosted checkout. In production you are redirected to Stripe and enter your card there; nothing is typed into the practice's application.</p>
        {list.loading && <Loading />}
        {inv && (
          <>
            <dl className="kv" style={{ gridTemplateColumns: "110px 1fr" }}>
              <dt>Invoice</dt><dd>{inv.number}</dd>
              <dt>Doctor</dt><dd>{inv.doctorName}</dd>
              <dt>Amount</dt><dd style={{ fontSize: 20 }}>{fmtMoney(inv.total - inv.paid)}</dd>
            </dl>
            <button className="btn block" onClick={() => pay("SUCCEEDED")} disabled={busy}>{busy && <span className="spinner" />}Simulate a successful payment</button>
            <button className="btn secondary block" onClick={() => pay("FAILED")} disabled={busy}><XCircle size={16} color="var(--bad)" /> Simulate a declined card</button>
            <Link to="/patient/invoices" className="btn secondary block">Cancel and go back</Link>
          </>
        )}
      </div>
    </div>
  );
}
