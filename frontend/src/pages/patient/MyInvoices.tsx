import { t } from "../../i18n";
import { useEffect, useRef, useState } from "react";
import { Link, useParams, useSearchParams } from "react-router-dom";
import { ArrowLeft, CreditCard, Download, Eye, Hourglass, Lock } from "lucide-react";
import { FilePreview } from "../../components/FilePreview";
import { myInvoicesApi } from "../../services/api/billing";
import { download } from "../../services/download";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { Empty, InvoiceChip, KeyValue, Loading, PaymentStateChip } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { PAYMENT_METHOD, PAYMENT_STATUS } from "../../i18n/labels";
import type { PatientInvoice } from "../../types/domain";
import { fmtDate, fmtDateTime, fmtLocalDate, fmtTnd, isZeroAmount } from "../../utils/format";

export function MyInvoices() {
  useDocumentTitle(t("Mes factures"));
  const list = useAsync(() => myInvoicesApi.list(), []);
  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>{t("Mes factures")}</h1><div className="sub">{t("Vos factures émises, vos reçus et le paiement en ligne. Les montants sont en dinars (TND).")}</div></div></div>
      {list.loading && <Loading />}
      {list.error && <PatientError error={list.error} onRetry={list.reload} />}
      {list.data && (
        <div className="card">
          {list.data.length ? (
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>{t("Numéro")}</th><th>{t("Date des soins")}</th><th>{t("Total")}</th><th>{t("Reste à payer")}</th><th>{t("État")}</th><th /></tr></thead>
                <tbody>
                  {list.data.map((i) => (
                    <tr key={i.id}>
                      <td className="strong num"><Link to={`/patient/invoices/${i.id}`}>{i.number}</Link></td>
                      <td>{fmtLocalDate(i.serviceDate)}</td>
                      <td className="num">{fmtTnd(i.total)}</td>
                      <td className="num">{i.status === "CANCELLED" ? "-" : fmtTnd(i.balance)}</td>
                      <td>{i.status === "ISSUED" ? <PaymentStateChip state={i.paymentState} /> : <InvoiceChip status={i.status} />}{i.paymentInProgress && <div className="small muted" style={{ marginTop: 3 }}>{t("Paiement en ligne non terminé")}</div>}</td>
                      <td style={{ textAlign: "right" }}><Link className="btn ghost small" to={`/patient/invoices/${i.id}`}>{t("Voir")}</Link></td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <Empty text={t("Aucune facture.")} />}
        </div>
      )}
      <p className="small muted" style={{ marginTop: 12 }}><Lock size={12} /> {t("Le paiement en ligne est traité par Stripe (mode test). Le cabinet ne voit et ne conserve jamais votre numéro de carte.")}</p>
    </div>
  );
}

const UNAVAILABLE: Record<string, string> = {
  BELOW_MINIMUM: "Ce solde est à régler au cabinet.",
  NOT_CENT_EXACT: "Ce solde est à régler au cabinet.",
  PAYMENT_UNDER_REVIEW: "Un paiement est en cours de vérification par le cabinet.",
};

const POLL_MS = 3000;
const MAX_POLLS = 20;

/**
 * /patient/invoices/:id[?checkout=success|cancel]: Stripe's return route. The redirect proves nothing, only the webhook
 * credits: after `success` only, the invoice is reloaded for about a minute. `paymentInProgress` alone is not a payment:
 * it also means an attempt the patient abandoned, which POST …/checkout resumes (same Stripe session while it is usable).
 */
export function MyInvoice() {
  const { id = "" } = useParams();
  const [params, setParams] = useSearchParams();
  const toast = useToast();
  const checkout = params.get("checkout");
  const inv = useAsync(() => myInvoicesApi.get(id), [id]);
  useDocumentTitle(inv.data ? t("Facture {number}", { number: inv.data.number }) : t("Facture"));
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [preview, setPreview] = useState<{ path: string; name: string; title: string } | null>(null);
  const balanceAtReturn = useRef<string | null>(null);
  const [polls, setPolls] = useState(0);

  // Back from Stripe with success: verify until the webhook has changed the invoice (or an alert blocks it).
  const d = inv.data;
  if (d && checkout === "success" && balanceAtReturn.current === null) balanceAtReturn.current = d.balance;
  const underReview = d?.onlinePaymentUnavailableReason === "PAYMENT_UNDER_REVIEW";
  const verifying = !!d && checkout === "success" && d.status === "ISSUED" && d.balance === balanceAtReturn.current && !underReview;
  const polling = verifying && polls < MAX_POLLS;
  const { loading, reload } = inv;
  useEffect(() => {
    if (!polling || loading) return;
    const t = setTimeout(() => { setPolls((n) => n + 1); reload(); }, POLL_MS);
    return () => clearTimeout(t);
  }, [polling, polls, loading, reload]);

  // Browser "back" from the Stripe page may restore this page as it was left (button still busy).
  useEffect(() => {
    const onShow = (e: PageTransitionEvent) => {
      if (!e.persisted) return;
      setBusy(false);
      reload();
    };
    window.addEventListener("pageshow", onShow);
    return () => window.removeEventListener("pageshow", onShow);
  }, [reload]);
  const cancelShown = useRef(false);
  useEffect(() => {
    if (checkout !== "cancel" || cancelShown.current) return;
    cancelShown.current = true;
    toast(t("Paiement abandonné : rien n'a été débité."));
    setParams({}, { replace: true });
  }, [checkout, toast, setParams]);
  useEffect(() => {
    if (!d || checkout !== "success" || verifying) return;
    if (d.status === "PAID" || (d.status === "ISSUED" && !underReview)) toast(t("Paiement reçu. Merci !"));
    setParams({}, { replace: true });
  }, [d, checkout, verifying, underReview, toast, setParams]);

  async function pay(invoice: PatientInvoice) {
    setBusy(true);
    setError(null);
    try {
      const { checkoutUrl } = await myInvoicesApi.checkout(invoice.id);
      window.location.assign(checkoutUrl);
    } catch (e) {
      setError(messageFor(e));
      setBusy(false);
      inv.reload();
    }
  }
  async function get(path: string, name: string) {
    try {
      await download(path, undefined, name);
    } catch (e) {
      toast(messageFor(e), true);
    }
  }

  return (
    <div className="pub-main" style={{ maxWidth: 900 }}>
      <Link to="/patient/invoices" className="small"><ArrowLeft size={14} /> {t("Mes factures")}</Link>
      {inv.loading && !d && <Loading />}
      {inv.error && <div style={{ marginTop: 12 }}><PatientError error={inv.error} onRetry={inv.reload} /></div>}
      {d && (
        <div className="card" style={{ marginTop: 12 }}>
          <div className="card-head">
            <h2>{t("Facture")} {d.number}</h2>
            {d.status === "ISSUED" ? <PaymentStateChip state={d.paymentState} /> : <InvoiceChip status={d.status} />}
            <div className="spacer" />
            <button className="btn secondary small" onClick={() => setPreview({ path: `/patients/me/invoices/${d.id}/pdf`, name: `${d.number}.pdf`, title: t("Facture {number}", { number: d.number }) })}><Eye size={14} /> {t("Aperçu")}</button>
            <button className="btn secondary small" onClick={() => get(`/patients/me/invoices/${d.id}/pdf`, `${d.number}.pdf`)}><Download size={14} /> {t("PDF")}</button>
          </div>
          <div className="pad form" style={{ paddingTop: 0 }}>
            {polling && <div className="alert info"><Hourglass size={16} />{t("Paiement en cours de vérification… Cette page se met à jour automatiquement.")}</div>}
            {verifying && !polling && (
              <div className="alert info">
                <Hourglass size={16} />
                <div style={{ flex: 1 }}>{t("La confirmation du paiement prend plus de temps que prévu. Elle apparaîtra ici dès sa réception.")}</div>
                <button className="btn secondary small" onClick={reload} disabled={loading}>{t("Actualiser")}</button>
              </div>
            )}
            {!verifying && d.paymentInProgress && d.onlinePaymentAvailable && <div className="alert info">{t("Un paiement en ligne a été commencé : vous pouvez le reprendre. Si vous venez de payer, la confirmation peut prendre quelques instants.")}</div>}
            {error && <div className="alert bad" role="alert">{error}</div>}
            <KeyValue items={[
              [t("Médecin"), d.doctorName],
              [t("Date des soins"), fmtLocalDate(d.serviceDate)],
              [t("Émise le"), fmtDate(d.issuedAt)],
              [t("Total"), fmtTnd(d.total)],
              [t("Déjà payé"), fmtTnd(d.paidTotal)],
              [t("Reste à payer"), <b key="b">{fmtTnd(d.balance)}</b>],
            ]} />
            {d.status === "CANCELLED" && <div className="alert warn">{t("Cette facture a été annulée")}{d.cancelledAt ? t(" le {date}", { date: fmtDate(d.cancelledAt) }) : ""}.</div>}
            {d.status === "ISSUED" && !isZeroAmount(d.balance) && (
              verifying ? null : d.onlinePaymentAvailable ? (
                <button className="btn" style={{ alignSelf: "flex-start" }} onClick={() => pay(d)} disabled={busy}>{busy ? <span className="spinner" /> : <CreditCard size={16} />} {d.paymentInProgress ? t("Reprendre le paiement en ligne") : t("Payer en ligne")} {fmtTnd(d.balance)}</button>
              ) : d.onlinePaymentUnavailableReason ? (
                <div className="alert info">{t(UNAVAILABLE[d.onlinePaymentUnavailableReason])}</div>
              ) : null
            )}
            <div className="table-wrap" style={{ padding: 0 }}>
              <table className="table">
                <thead><tr><th>{t("Prestation")}</th><th className="num">{t("Qté")}</th><th className="num">{t("Prix unitaire")}</th><th className="num">{t("Montant")}</th></tr></thead>
                <tbody>{d.lines.map((l) => <tr key={l.id}><td>{l.label}</td><td className="num">{l.quantity}</td><td className="num">{fmtTnd(l.unitPrice)}</td><td className="num">{fmtTnd(l.lineTotal)}</td></tr>)}</tbody>
              </table>
            </div>
            <h3>{t("Paiements")}</h3>
            {d.payments.length ? (
              <div className="table-wrap" style={{ padding: 0 }}>
                <table className="table">
                  <thead><tr><th>{t("Date")}</th><th>{t("Moyen")}</th><th className="num">{t("Montant")}</th><th>{t("État")}</th><th /></tr></thead>
                  <tbody>
                    {d.payments.map((p) => (
                      <tr key={p.id}>
                        <td className="num">{fmtDateTime(p.paidAt)}</td>
                        <td>{PAYMENT_METHOD[p.method]}</td>
                        <td className="num">{fmtTnd(p.amount, p.currency)}</td>
                        <td><span className={`chip ${p.status === "VALID" ? "c-ok" : "c-grey"}`}>{PAYMENT_STATUS[p.status]}</span></td>
                        <td className="cell-actions">{p.status === "VALID" && (
                          <>
                            <button className="btn ghost small" onClick={() => setPreview({ path: `/patients/me/payments/${p.id}/receipt`, name: "recu.pdf", title: t("Reçu de paiement") })}><Eye size={14} /> {t("Voir le reçu")}</button>
                            <button className="btn ghost small" onClick={() => get(`/patients/me/payments/${p.id}/receipt`, "recu.pdf")}><Download size={14} /> {t("Reçu")}</button>
                          </>
                        )}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : <p className="muted small" style={{ margin: 0 }}>{t("Aucun paiement pour le moment.")}</p>}
            <p className="small muted" style={{ margin: 0 }}>{t("La page de paiement Stripe affiche le même nombre en dollars (USD) : c'est une démonstration en mode test.")}</p>
          </div>
        </div>
      )}
      {preview && <FilePreview path={preview.path} fallbackName={preview.name} title={preview.title} onClose={() => setPreview(null)} />}
    </div>
  );
}
