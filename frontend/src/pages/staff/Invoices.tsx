import { t } from "../../i18n";
import { useEffect, useMemo, useRef, useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { AlertTriangle, Ban, CheckCircle2, Download, Eye, FilePlus2, FileSpreadsheet, Plus, Send, Trash2, Wallet } from "lucide-react";
import { FilePreview } from "../../components/FilePreview";
import { DateField } from "../../components/DateField";
import { billingAdminApi, invoicesApi } from "../../services/api/billing";
import { appointmentsApi } from "../../services/api/scheduling";
import { download } from "../../services/download";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, InvoiceChip, KeyValue, Loading, Modal, PageHeader, Pager, PaymentStateChip } from "../../components/ui";
import { ALERT_TYPE, INVOICE_STATUS, PAYMENT_METHOD, PAYMENT_STATE, PAYMENT_STATUS } from "../../i18n/labels";
import type { Appointment, DeskMethod, InvoiceDetail, InvoiceStatus, LineInput, PaymentState } from "../../types/domain";
import { addDays, compareAmounts, doctorName, fmtDate, fmtDateTime, fmtLocalDate, fmtTnd, fullName, isZeroAmount, multiplyAmount, normalizeAmount, sumAmounts, toInstantParam, todayKey } from "../../utils/format";

type Tab = "invoices" | "alerts" | "export";

/** SECRETARY: invoices, desk payments, alerts (read), CSV export. Doctors and admins have no invoice access. */
export function Invoices() {
  useDocumentTitle(t("Factures"));
  const location = useLocation();
  const navigate = useNavigate();
  const navState = location.state as { invoiceFor?: Appointment; tab?: Tab } | null;
  const [tab, setTab] = useState<Tab>(navState?.tab ?? "invoices");
  const [creatingFor, setCreatingFor] = useState<Appointment | "pick" | null>(navState?.invoiceFor ?? null);
  useEffect(() => {
    if (navState) navigate(location.pathname, { replace: true, state: null });
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  return (
    <div>
      <PageHeader title={t("Factures")} sub={t("Une facture se crée depuis un rendez-vous terminé. Les numéros sont attribués à l'émission (F-AAAA-NNNNNN).")}
        actions={<button className="btn" onClick={() => setCreatingFor("pick")}><FilePlus2 size={16} /> {t("Nouvelle facture")}</button>} />
      <div className="underline-tabs">
        <button className={tab === "invoices" ? "on" : ""} onClick={() => setTab("invoices")}>{t("Factures")}</button>
        <button className={tab === "alerts" ? "on" : ""} onClick={() => setTab("alerts")}><AlertTriangle size={14} /> {t("Alertes de paiement")}</button>
        <button className={tab === "export" ? "on" : ""} onClick={() => setTab("export")}><FileSpreadsheet size={14} /> {t("Export CSV")}</button>
      </div>
      {tab === "invoices" && <InvoiceList />}
      {tab === "alerts" && <AlertsReadOnly />}
      {tab === "export" && <BillingExport />}
      {creatingFor && <CreateInvoice appointment={creatingFor === "pick" ? null : creatingFor} onClose={() => setCreatingFor(null)} onCreated={() => setCreatingFor(null)} />}
    </div>
  );
}

function InvoiceList() {
  const [status, setStatus] = useState<InvoiceStatus | "">("");
  const [paymentState, setPaymentState] = useState<PaymentState | "">("");
  const [alertOnly, setAlertOnly] = useState(false);
  const list = usePaged((page) => invoicesApi.list({ status: status || undefined, paymentState: paymentState || undefined, alert: alertOnly || undefined, page, size: 20 }), [status, paymentState, alertOnly]);
  const [open, setOpen] = useState<string | null>(null);
  return (
    <div className="card">
      <div className="card-head">
        <label className="field inline">{t("Statut")}<select value={status} onChange={(e) => setStatus(e.target.value as InvoiceStatus | "")}><option value="">{t("Tous")}</option>{Object.entries(INVOICE_STATUS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
        <label className="field inline">{t("Paiement")}<select value={paymentState} onChange={(e) => setPaymentState(e.target.value as PaymentState | "")}><option value="">{t("Tous")}</option>{Object.entries(PAYMENT_STATE).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></label>
        <label className="check small" style={{ alignItems: "center" }}><input type="checkbox" checked={alertOnly} onChange={(e) => setAlertOnly(e.target.checked)} /> {t("Avec alerte")}</label>
      </div>
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.content.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Numéro")}</th><th>{t("Patient")}</th><th>{t("Soins du")}</th><th className="num">{t("Total")}</th><th className="num">{t("Payé")}</th><th className="num">{t("Solde")}</th><th>{t("État")}</th></tr></thead>
            <tbody>
              {list.data.content.map((i) => (
                <tr key={i.id} className="clickable" onClick={() => setOpen(i.id)}>
                  <td className="strong num">{i.number ?? <span className="muted">{t("Brouillon")}</span>}{i.alertFlag && <AlertTriangle size={13} color="var(--warn)" style={{ marginLeft: 6 }} />}</td>
                  <td>{fullName(i.patient)}<div className="small muted">{i.patient.fileNumber}</div></td>
                  <td>{fmtLocalDate(i.serviceDate)}</td>
                  <td className="num">{fmtTnd(i.total)}</td>
                  <td className="num">{fmtTnd(i.paidTotal)}</td>
                  <td className="num">{fmtTnd(i.balance)}</td>
                  <td>{i.status === "ISSUED" ? <PaymentStateChip state={i.paymentState} /> : <InvoiceChip status={i.status} />}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucune facture pour ce filtre.")} />)}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
      {open && <InvoiceDetailModal id={open} onClose={() => setOpen(null)} onChanged={list.reload} />}
    </div>
  );
}

export type LineDraft = { itemId: string; quantity: number; unitPrice: string };

/**
 * Invoice lines (OBS-22): one column header, aligned rows, the amount of each line and the total right under the rows,
 * and « Ajouter une ligne » attached to the list, the new row receiving the focus. Same data as before: item, quantity
 * and an optional price that overrides the tariff; amounts are computed exactly for display, the backend computes the
 * invoice.
 */
export function LinesEditor({ lines, setLines }: { lines: LineDraft[]; setLines: (l: LineDraft[]) => void }) {
  const items = useAsync(() => billingAdminApi.items(true), []);
  const boxRef = useRef<HTMLDivElement>(null);
  const [focusLast, setFocusLast] = useState(false);
  useEffect(() => {
    if (!focusLast) return;
    setFocusLast(false);
    const selects = boxRef.current?.querySelectorAll<HTMLSelectElement>("select[data-line-item]");
    selects?.[selects.length - 1]?.focus();
  }, [focusLast]);
  if (items.loading) return <Loading />;
  if (items.error) return <ErrorBox error={items.error} />;
  if (!items.data?.length) return <div className="alert warn">{t("La liste des tarifs est vide : l'administrateur doit d'abord ajouter des prestations.")}</div>;
  const set = (i: number, patch: Partial<LineDraft>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)));
  const priceOf = (l: LineDraft) => {
    if (l.unitPrice.trim()) return normalizeAmount(l.unitPrice);
    return items.data!.find((x) => x.id === l.itemId)?.unitPrice ?? null;
  };
  const amounts = lines.map((l) => (l.itemId && priceOf(l) ? multiplyAmount(priceOf(l)!, l.quantity) : null));
  const complete = amounts.every((a) => a !== null);
  return (
    <div className="form" ref={boxRef}>
      <div className="lines" role="group" aria-label={t("Lignes de la facture")}>
        <div className="line-row head" aria-hidden="true"><span>{t("Prestation")}</span><span>{t("Qté")}</span><span>{t("Prix unitaire (TND)")}</span><span style={{ textAlign: "right" }}>{t("Montant")}</span><span /></div>
        {lines.map((l, i) => {
          const item = items.data!.find((x) => x.id === l.itemId);
          const badPrice = !!l.unitPrice && !normalizeAmount(l.unitPrice);
          return (
            <div key={i} className="line-row" data-testid="invoice-line">
              <div className="cell item">
                <span className="cell-label" aria-hidden="true">{t("Prestation")}</span>
                <select data-line-item value={l.itemId} onChange={(e) => set(i, { itemId: e.target.value })} aria-label={t("Prestation, ligne {n}", { n: i + 1 })}>
                  <option value="">{t("Choisir une prestation…")}</option>
                  {items.data!.map((x) => <option key={x.id} value={x.id}>{x.label} · {fmtTnd(x.unitPrice)}</option>)}
                </select>
              </div>
              <div className="cell">
                <span className="cell-label" aria-hidden="true">{t("Qté")}</span>
                <input type="number" min={1} max={99} value={l.quantity} onChange={(e) => set(i, { quantity: Math.min(99, Math.max(1, Number(e.target.value) || 1)) })} aria-label={t("Quantité, ligne {n}", { n: i + 1 })} />
              </div>
              <div className="cell">
                <span className="cell-label" aria-hidden="true">{t("Prix unitaire (TND)")}</span>
                <input inputMode="decimal" placeholder={item?.unitPrice ?? t("Tarif")} value={l.unitPrice} onChange={(e) => set(i, { unitPrice: e.target.value })}
                  aria-label={t("Prix unitaire en TND, ligne {n} (vide = tarif)", { n: i + 1 })} aria-invalid={badPrice} />
                {badPrice ? <span className="error-text">{t("3 décimales max.")}</span> : item && !l.unitPrice.trim() ? <span className="hint">{t("Tarif appliqué")}</span> : null}
              </div>
              <div className="amount"><span className="cell-label" aria-hidden="true">{t("Montant")} </span>{amounts[i] ? fmtTnd(amounts[i]) : "-"}</div>
              <button type="button" className="iconbtn" onClick={() => setLines(lines.filter((_, j) => j !== i))} disabled={lines.length === 1} aria-label={t("Retirer la ligne {n}", { n: i + 1 })}><Trash2 size={15} /></button>
            </div>
          );
        })}
        <div className="lines-foot">
          <button type="button" className="btn ghost small" disabled={lines.length >= 50} onClick={() => { setLines([...lines, { itemId: "", quantity: 1, unitPrice: "" }]); setFocusLast(true); }}><Plus size={14} /> {t("Ajouter une ligne")}</button>
          <span className="total" data-testid="lines-total">{t("Total :")} {complete ? fmtTnd(sumAmounts(amounts as string[])) : "-"}</span>
        </div>
      </div>
      <p className="small muted" style={{ margin: 0 }}>{t("Laissez le prix vide pour appliquer le tarif. Ne mentionnez jamais de diagnostic sur une facture.")}</p>
    </div>
  );
}

const toLineInputs = (lines: LineDraft[]): LineInput[] | null => {
  if (lines.some((l) => !l.itemId || (l.unitPrice.trim() && !normalizeAmount(l.unitPrice)))) return null;
  return lines.map((l) => ({ itemId: l.itemId, quantity: l.quantity, ...(l.unitPrice.trim() ? { unitPrice: normalizeAmount(l.unitPrice)! } : {}) }));
};

/** Draft from a TERMINE appointment (POST /invoices {appointmentId, lines}). */
function CreateInvoice({ appointment, onClose, onCreated }: { appointment: Appointment | null; onClose: () => void; onCreated: () => void }) {
  const toast = useToast();
  const today = todayKey();
  const done = useAsync(() => (appointment ? Promise.resolve([]) : appointmentsApi.list({ status: "TERMINE", from: toInstantParam(addDays(today, -61)), to: toInstantParam(addDays(today, 1)) })), [appointment, today]);
  const [picked, setPicked] = useState<Appointment | null>(appointment);
  const [lines, setLines] = useState<LineDraft[]>([{ itemId: "", quantity: 1, unitPrice: "" }]);
  const [busy, setBusy] = useState(false);
  const [created, setCreated] = useState<string | null>(null);
  const inputs = toLineInputs(lines);

  async function create() {
    if (!picked || !inputs) return;
    setBusy(true);
    try {
      const inv = await invoicesApi.create(picked.id, inputs);
      toast(t("Brouillon créé. Émettez-le pour lui attribuer un numéro."));
      setCreated(inv.id);
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  if (created) return <InvoiceDetailModal id={created} onClose={onCreated} onChanged={() => undefined} />;

  return (
    <Modal title={t("Nouvelle facture (brouillon)")} wide onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" disabled={!picked || !inputs || busy} onClick={create}>{busy && <span className="spinner" />}{t("Créer le brouillon")}</button></>}>
      <div className="form">
        {picked ? (
          <div className="row"><b>{picked.patient ? fullName(picked.patient) : t("Patient")}</b><span className="small muted">{picked.patient?.fileNumber} · {fmtDateTime(picked.start)} · {doctorName(picked.doctor)}</span>{!appointment && <button className="btn ghost small" onClick={() => setPicked(null)}>{t("Changer")}</button>}</div>
        ) : (
          <>
            <h3>{t("Rendez-vous terminé (60 derniers jours)")}</h3>
            {done.loading && <Loading />}
            {done.error && <ErrorBox error={done.error} />}
            {done.data && (done.data.length ? (
              <div className="pick-list">
                {[...done.data].sort((a, b) => b.start.localeCompare(a.start)).map((a) => (
                  <button key={a.id} type="button" onClick={() => setPicked(a)}><b>{a.patient ? `${a.patient.lastName.toUpperCase()} ${a.patient.firstName}` : t("Patient")}</b><span className="small muted">{fmtDateTime(a.start)} · {doctorName(a.doctor)}</span></button>
                ))}
              </div>
            ) : <p className="muted small">{t("Aucun rendez-vous terminé. Marquez d'abord le rendez-vous « Terminé » dans l'agenda.")}</p>)}
          </>
        )}
        {picked && <><h3>{t("Lignes")}</h3><LinesEditor lines={lines} setLines={setLines} /></>}
      </div>
    </Modal>
  );
}

/** GET /invoices/{id}: lines, payments, online attempts and alerts; issue, cancel, desk payment, PDF and receipts. */
export function InvoiceDetailModal({ id, onClose, onChanged }: { id: string; onClose: () => void; onChanged: () => void }) {
  const toast = useToast();
  const inv = useAsync(() => invoicesApi.get(id), [id]);
  const [action, setAction] = useState<"issue" | "cancel" | "pay" | "lines" | null>(null);
  const [busy, setBusy] = useState(false);
  const [reason, setReason] = useState("");
  const [preview, setPreview] = useState<{ path: string; name: string; title: string } | null>(null);
  const [recorded, setRecorded] = useState<string | null>(null);
  const d = inv.data;
  const changed = () => { inv.reload(); onChanged(); };
  const receiptPreview = (paymentId: string) => ({ path: `/payments/${paymentId}/receipt`, name: "recu.pdf", title: t("Reçu de paiement") });

  async function run(fn: () => Promise<unknown>, ok: string) {
    setBusy(true);
    try {
      await fn();
      toast(ok);
      setAction(null);
      changed();
    } catch (e) {
      toast(messageFor(e), true);
      inv.reload();
    } finally {
      setBusy(false);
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
    <Modal title={d ? (d.number ? t("Facture {number}", { number: d.number }) : t("Facture (brouillon)")) : t("Facture")} wide onClose={onClose} footer={d && (
      <>
        <div className="row" style={{ marginRight: "auto" }}>
          <button className="btn secondary" onClick={() => setPreview({ path: `/invoices/${d.id}/pdf`, name: `${d.number ?? "brouillon"}.pdf`, title: d.number ? t("Facture {number}", { number: d.number }) : t("Facture (brouillon)") })}><Eye size={15} /> {t("Aperçu")}</button>
          <button className="btn secondary" onClick={() => get(`/invoices/${d.id}/pdf`, `${d.number ?? "brouillon"}.pdf`)}><Download size={15} /> {t("PDF")}</button>
        </div>
        {d.status === "DRAFT" && <><button className="btn secondary" onClick={() => setAction("lines")}>{t("Modifier les lignes")}</button><button className="btn secondary" onClick={() => setAction("cancel")}><Trash2 size={15} /> {t("Abandonner")}</button><button className="btn" onClick={() => setAction("issue")}><Send size={15} /> {t("Émettre")}</button></>}
        {d.status === "ISSUED" && isZeroAmount(d.paidTotal) && <button className="btn secondary" onClick={() => setAction("cancel")}><Ban size={15} /> {t("Annuler la facture")}</button>}
        {d.status === "ISSUED" && !isZeroAmount(d.balance) && <button className="btn" onClick={() => setAction("pay")}><Wallet size={15} /> {t("Enregistrer un paiement")}</button>}
      </>
    )}>
      {inv.loading && !d && <Loading />}
      {inv.error && <ErrorBox error={inv.error} onRetry={inv.reload} />}
      {d && (
        <div className="form">
          <div className="row">{d.status === "ISSUED" ? <PaymentStateChip state={d.paymentState} /> : <InvoiceChip status={d.status} />}{d.alertFlag && <span className="chip c-warn"><AlertTriangle size={12} /> {t("Alerte de paiement")}</span>}</div>
          {recorded && d.payments.some((p) => p.id === recorded) && (
            <div className="alert ok" role="status">
              <CheckCircle2 size={16} />
              <div style={{ flex: 1 }}>{t("Paiement enregistré. Son reçu est disponible.")}</div>
              <button className="btn secondary small" onClick={() => setPreview(receiptPreview(recorded))}><Eye size={14} /> {t("Voir le reçu")}</button>
            </div>
          )}
          <KeyValue items={[
            [t("Patient"), `${fullName(d.patient)} (${d.patient.fileNumber})`],
            [t("Médecin"), d.doctor?.name ? `Dr ${d.doctor.name}` : "-"],
            [t("Soins du"), fmtLocalDate(d.serviceDate)],
            [t("Émise le"), d.issuedAt ? fmtDate(d.issuedAt) : "-"],
            [t("Total"), fmtTnd(d.total)],
            [t("Payé"), fmtTnd(d.paidTotal)],
            [t("Solde"), <b key="b">{fmtTnd(d.balance)}</b>],
            ...(d.status === "CANCELLED" ? ([[t("Annulée"), `${d.cancelledAt ? fmtDate(d.cancelledAt) : ""}${d.cancelReason ? ` · ${d.cancelReason}` : ""}`]] as [string, string][]) : []),
          ]} />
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
                <thead><tr><th>{t("Date")}</th><th>{t("Moyen")}</th><th>{t("Référence")}</th><th className="num">{t("Montant")}</th><th>{t("État")}</th><th /></tr></thead>
                <tbody>
                  {d.payments.map((p) => (
                    <tr key={p.id}>
                      <td className="num">{fmtDateTime(p.paidAt)}</td><td>{PAYMENT_METHOD[p.method]}</td><td className="muted">{p.reference ?? "-"}</td>
                      <td className="num">{fmtTnd(p.amount, p.currency)}{p.providerAmount && <div className="small muted">{p.providerAmount} {p.providerCurrency}</div>}</td>
                      <td><span className={`chip ${p.status === "VALID" ? "c-ok" : "c-grey"}`}>{PAYMENT_STATUS[p.status]}</span>{p.correction && <div className="small muted">{p.correction.reason}</div>}</td>
                      <td className="cell-actions">
                        <button className="btn ghost small" onClick={() => setPreview(receiptPreview(p.id))}><Eye size={14} /> {t("Voir le reçu")}</button>
                        <button className="btn ghost small" onClick={() => get(`/payments/${p.id}/receipt`, "recu.pdf")}><Download size={14} /> {t("Reçu")}</button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          ) : <p className="small muted" style={{ margin: 0 }}>{t("Aucun paiement.")}</p>}
          {d.attempts.length > 0 && <p className="small muted" style={{ margin: 0 }}>{t("Paiements en ligne tentés :")} {d.attempts.length} ({t(d.attempts.filter((a) => a.credited).length > 1 ? "{n} crédités" : "{n} crédité", { n: d.attempts.filter((a) => a.credited).length })}).</p>}
          {d.alerts.filter((a) => !a.resolvedAt).map((a) => <div key={a.id} className="alert warn"><AlertTriangle size={16} />{ALERT_TYPE[a.type]} {t("· à traiter par l'administrateur.")}</div>)}
        </div>
      )}
      {d && action === "issue" && <ConfirmDialog title={t("Émettre cette facture ?")} busy={busy} confirmLabel={t("Émettre")} onCancel={() => setAction(null)} onConfirm={() => run(() => invoicesApi.issue(d.id), t("Facture émise. Le patient peut la voir et la régler."))}
        message={t("Elle reçoit son numéro définitif (F-AAAA-NNNNNN) et ne pourra plus être modifiée. Total : {total}.", { total: fmtTnd(d.total) })} />}
      {d && action === "cancel" && (
        <ConfirmDialog title={d.status === "DRAFT" ? t("Abandonner ce brouillon ?") : t("Annuler cette facture ?")} danger busy={busy} confirmDisabled={!reason.trim()} confirmLabel={t("Confirmer")} onCancel={() => setAction(null)}
          onConfirm={() => run(() => invoicesApi.cancel(d.id, reason.trim()), d.status === "DRAFT" ? t("Brouillon abandonné.") : t("Facture annulée (elle garde son numéro)."))}
          message={d.status === "DRAFT" ? t("Le brouillon sera abandonné.") : t("Une facture émise sans paiement peut être annulée ; elle garde son numéro.")}>
          <Field label={t("Motif (obligatoire)")}><input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} /></Field>
        </ConfirmDialog>
      )}
      {d && action === "pay" && <PaymentForm inv={d} onClose={() => setAction(null)} onDone={(paymentId) => { setAction(null); setRecorded(paymentId); changed(); }} />}
      {preview && <FilePreview path={preview.path} fallbackName={preview.name} title={preview.title} onClose={() => setPreview(null)} />}
      {d && action === "lines" && <EditLines inv={d} onClose={() => setAction(null)} onDone={() => { setAction(null); changed(); }} />}
    </Modal>
  );
}

function EditLines({ inv, onClose, onDone }: { inv: InvoiceDetail; onClose: () => void; onDone: () => void }) {
  const toast = useToast();
  const [lines, setLines] = useState<LineDraft[]>(inv.lines.map((l) => ({ itemId: l.itemId ?? "", quantity: l.quantity, unitPrice: l.unitPrice })));
  const [busy, setBusy] = useState(false);
  const inputs = toLineInputs(lines);
  async function save() {
    if (!inputs) return;
    setBusy(true);
    try {
      await invoicesApi.replaceLines(inv.id, inputs);
      toast(t("Lignes enregistrées."));
      onDone();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={t("Lignes du brouillon")} wide onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={save} disabled={!inputs || busy}>{busy && <span className="spinner" />}{t("Enregistrer")}</button></>}>
      <LinesEditor lines={lines} setLines={setLines} />
    </Modal>
  );
}

/** Desk payment: one Idempotency-Key per form (generated when it opens, reused on retry); amount sent as typed (string). */
function PaymentForm({ inv, onClose, onDone }: { inv: InvoiceDetail; onClose: () => void; onDone: (paymentId: string) => void }) {
  const toast = useToast();
  const key = useMemo(() => crypto.randomUUID(), []);
  const [amount, setAmount] = useState(inv.balance);
  const [method, setMethod] = useState<DeskMethod>("CASH");
  const [reference, setReference] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const normalized = normalizeAmount(amount);
  const tooMuch = normalized ? compareAmounts(normalized, inv.balance) > 0 : false;
  const invalid = !normalized || isZeroAmount(normalized);

  async function save() {
    if (!normalized || tooMuch) return;
    setBusy(true);
    setError(null);
    try {
      const payment = await invoicesApi.pay(inv.id, { method, amount: normalized, reference: reference.trim() || undefined }, key);
      toast(t("Paiement enregistré. Le reçu est disponible."));
      onDone(payment.id);
    } catch (e) {
      setError(e instanceof ApiError && e.fieldErrors.amount ? messageFor(new ApiError(400, "INVALID_AMOUNT", "")) : messageFor(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={`Paiement · ${inv.number}`} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" disabled={busy || invalid || tooMuch} onClick={save} data-testid="record-payment">{busy && <span className="spinner" />}{t("Enregistrer")} {normalized ? fmtTnd(normalized) : ""}</button></>}>
      <div className="form">
        {error && <div className="alert bad" role="alert">{error}</div>}
        <p style={{ margin: 0 }}>{fullName(inv.patient)} {t("· solde")} <b>{fmtTnd(inv.balance)}</b></p>
        <div className="form-grid">
          <Field label={t("Montant (TND)")} error={amount && invalid ? t("Montant invalide (3 décimales max.).") : tooMuch ? t("Le montant dépasse le solde.") : undefined}>
            <input inputMode="decimal" value={amount} onChange={(e) => setAmount(e.target.value)} />
          </Field>
          <Field label={t("Moyen de paiement")}>
            <select value={method} onChange={(e) => setMethod(e.target.value as DeskMethod)}>{(["CASH", "CHEQUE", "CARD_TERMINAL", "BANK_TRANSFER"] as DeskMethod[]).map((m) => <option key={m} value={m}>{PAYMENT_METHOD[m]}</option>)}</select>
          </Field>
        </div>
        <Field label={t("N° de chèque / référence du virement (jamais de numéro de carte)")}><input value={reference} maxLength={100} onChange={(e) => setReference(e.target.value)} /></Field>
        <p className="small muted" style={{ margin: 0 }}>{t("Un montant inférieur au solde laisse la facture partiellement payée.")}</p>
      </div>
    </Modal>
  );
}

function AlertsReadOnly() {
  const list = useAsync(() => billingAdminApi.alerts(false), []);
  return (
    <div className="card">
      <div className="card-head"><h2>{t("Alertes de paiement non traitées")}</h2><span className="small muted">{t("Elles sont traitées par l'administrateur ; elles bloquent les paiements de la facture concernée.")}</span></div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Date")}</th><th>{t("Type")}</th><th>{t("Facture")}</th><th>{t("Dossier")}</th></tr></thead>
            <tbody>{list.data.map((a) => <tr key={a.id}><td className="num">{fmtDateTime(a.createdAt)}</td><td>{ALERT_TYPE[a.type]}</td><td className="num">{a.invoiceNumber ?? "-"}</td><td className="num">{a.patientFileNumber ?? "-"}</td></tr>)}</tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucune alerte en cours.")} />)}
    </div>
  );
}

/** GET /billing/export?type=INVOICES|PAYMENTS&from&to (≤ 366 days), downloaded with the token. Shared with the admin billing page. */
export function BillingExport() {
  const toast = useToast();
  const today = todayKey();
  const [type, setType] = useState<"INVOICES" | "PAYMENTS">("INVOICES");
  const [from, setFrom] = useState(`${today.slice(0, 8)}01`);
  const [to, setTo] = useState(today);
  const [busy, setBusy] = useState(false);
  const tooLong = from && to && (Date.parse(to) - Date.parse(from)) / 86_400_000 > 365;
  async function run() {
    setBusy(true);
    try {
      await download("/billing/export", { type, from, to }, `export-${type.toLowerCase()}-${from}-${to}.csv`);
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="card pad form" style={{ maxWidth: 620 }}>
      <h2>{t("Export CSV des données financières")}</h2>
      <div className="form-grid">
        <Field label={t("Contenu")}><select value={type} onChange={(e) => setType(e.target.value as "INVOICES" | "PAYMENTS")}><option value="INVOICES">{t("Factures")}</option><option value="PAYMENTS">{t("Paiements")}</option></select></Field>
        <span />
        <DateField label={t("Du")} value={from} max={to || undefined} onChange={setFrom} />
        <DateField label={t("Au")} value={to} min={from || undefined} onChange={setTo} error={tooLong ? t("366 jours au maximum.") : undefined} />
      </div>
      <button className="btn" style={{ alignSelf: "flex-start" }} disabled={busy || !from || !to || !!tooLong} onClick={run}><Download size={15} /> {t("Télécharger le CSV")}</button>
      <p className="small muted" style={{ margin: 0 }}>{t("Fichier UTF-8, séparateur « ; », ouvrable dans un tableur. Chaque export est enregistré.")}</p>
    </div>
  );
}
