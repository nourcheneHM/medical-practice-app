import { useEffect, useState } from "react";
import { CheckCircle2, Download, Plus, RotateCcw } from "lucide-react";
import { settingsApi } from "../../services/api/account";
import { auditApi, billingAdminApi, reportingApi } from "../../services/api/billing";
import { download } from "../../services/download";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, Loading, Modal, PageHeader, Pager } from "../../components/ui";
import { BillingExport } from "../staff/Invoices";
import { DateField } from "../../components/DateField";
import { PracticeStampCard } from "./PracticeStampCard";
import { ALERT_TYPE, AUDIT_ACTION, AUDIT_TARGET, PAYMENT_METHOD, PAYMENT_STATUS, ROLE, label } from "../../i18n/labels";
import type { Alert, BillingItem, Dataset, LedgerEntry, Settings } from "../../types/domain";
import { addDays, fmtDateTime, fmtTnd, normalizeAmount, toInstantParam, todayKey } from "../../utils/format";
import { t } from "../../i18n";

// ---------------------------------------------------------------- settings (G-10)

const LIMITS: Record<keyof Settings, number> = { practiceName: 200, practiceAddress: 500, practicePhone: 30, practiceTaxId: 50, invoiceFooter: 500 };

/** GET/PUT /settings: PUT replaces all five fields (empty clears). */
export function SettingsPage() {
  useDocumentTitle(t("Paramètres du cabinet"));
  const toast = useToast();
  const s = useAsync(() => settingsApi.get(), []);
  const [f, setF] = useState<Record<keyof Settings, string> | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (s.data) setF({ practiceName: s.data.practiceName ?? "", practiceAddress: s.data.practiceAddress ?? "", practicePhone: s.data.practicePhone ?? "", practiceTaxId: s.data.practiceTaxId ?? "", invoiceFooter: s.data.invoiceFooter ?? "" });
  }, [s.data]);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (!f) return;
    setBusy(true);
    setErrors({});
    const clean = (v: string) => (v.trim() ? v.trim() : null);
    try {
      await settingsApi.save({ practiceName: clean(f.practiceName), practiceAddress: clean(f.practiceAddress), practicePhone: clean(f.practicePhone), practiceTaxId: clean(f.practiceTaxId), invoiceFooter: clean(f.invoiceFooter) });
      toast(t("Paramètres enregistrés."));
      s.reload();
    } catch (err) {
      if (err instanceof ApiError) setErrors(err.fieldErrors);
      toast(messageFor(err), true);
    } finally {
      setBusy(false);
    }
  }

  const input = (k: keyof Settings, lbl: string, hint?: string) => (
    <Field label={lbl} hint={hint ?? t("{n} caractères max.", { n: LIMITS[k] })} error={errors[k]}>
      {k === "invoiceFooter" || k === "practiceAddress" ? <textarea maxLength={LIMITS[k]} value={f![k]} onChange={(e) => setF({ ...f!, [k]: e.target.value })} /> : <input maxLength={LIMITS[k]} value={f![k]} onChange={(e) => setF({ ...f!, [k]: e.target.value })} />}
    </Field>
  );

  return (
    <div>
      <PageHeader title={t("Paramètres du cabinet")} sub={t("Informations reprises sur les factures et les reçus. Réservé à l'administrateur.")} />
      {s.loading && !f && <Loading />}
      {s.error && <ErrorBox error={s.error} onRetry={s.reload} />}
      {f && (
        <form className="card pad form" style={{ maxWidth: 720 }} onSubmit={save}>
          {input("practiceName", t("Nom du cabinet"))}
          {input("practiceAddress", t("Adresse"))}
          <div className="form-grid">
            {input("practicePhone", t("Téléphone"), t("Chiffres, espaces, + ( ) . -"))}
            {input("practiceTaxId", t("Matricule fiscal"))}
          </div>
          {input("invoiceFooter", t("Pied de page des factures"), t("Texte simple, 500 caractères max."))}
          <p className="small muted" style={{ margin: 0 }}>{t("Le numéro affiché aux patients sur le site est réglé séparément (variable VITE_PRACTICE_PHONE).")}</p>
          <button className="btn" style={{ alignSelf: "flex-start" }} disabled={busy}>{busy && <span className="spinner" />}{t("Enregistrer")}</button>
        </form>
      )}
      <div style={{ marginTop: 18 }}><PracticeStampCard /></div>
    </div>
  );
}

// ---------------------------------------------------------------- audit (G-12)

const ACTIONS = ["READ", "CREATE", "UPDATE", "DELETE", "DOWNLOAD", "ASSIGN", "REVOKE", "LINK", "INTEGRITY_FAILURE", "ISSUE", "CANCEL", "RECORD_PAYMENT", "CORRECT_PAYMENT", "RESOLVE_ALERT", "EXPORT", "WEBHOOK"];

/** GET /audit (metadata only, audit page without totalPages). Each consultation of the log is itself audited: no auto-refresh. */
export function AuditLog() {
  useDocumentTitle(t("Journal d'audit"));
  const today = todayKey();
  const [from, setFrom] = useState(addDays(today, -7));
  const [to, setTo] = useState(today);
  const [action, setAction] = useState("");
  const [targetType, setTargetType] = useState("");
  const [patientId, setPatientId] = useState("");
  const [actorId, setActorId] = useState("");
  const [applied, setApplied] = useState({ from, to, action, targetType, patientId, actorId });
  const list = usePaged((page) => auditApi.list({
    from: toInstantParam(applied.from), to: toInstantParam(addDays(applied.to, 1)), action: applied.action || undefined, targetType: applied.targetType || undefined,
    patientId: applied.patientId.trim() || undefined, actorId: applied.actorId.trim() || undefined, page, size: 50,
  }), [applied]);

  return (
    <div>
      <PageHeader title={t("Journal d'audit")} sub={t("Qui a consulté ou modifié quoi, sans aucun contenu. Consulter ce journal est aussi enregistré.")} />
      <form className="card pad filters" onSubmit={(e) => { e.preventDefault(); setApplied({ from, to, action, targetType, patientId, actorId }); }}>
        <DateField label={t("Du")} value={from} max={to || undefined} onChange={setFrom} />
        <DateField label={t("Au")} value={to} min={from || undefined} onChange={setTo} />
        <Field label={t("Action")}><select value={action} onChange={(e) => setAction(e.target.value)}><option value="">{t("Toutes")}</option>{ACTIONS.map((a) => <option key={a} value={a}>{label(AUDIT_ACTION, a)}</option>)}</select></Field>
        <Field label={t("Élément")}><select value={targetType} onChange={(e) => setTargetType(e.target.value)}><option value="">{t("Tous")}</option>{Object.entries(AUDIT_TARGET).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></Field>
        <Field label={t("Patient (identifiant)")}><input value={patientId} onChange={(e) => setPatientId(e.target.value)} placeholder={t("UUID")} /></Field>
        <Field label={t("Auteur (identifiant)")}><input value={actorId} onChange={(e) => setActorId(e.target.value)} placeholder={t("UUID")} /></Field>
        <button className="btn">{t("Rechercher")}</button>
      </form>
      <div className="card" style={{ marginTop: 14 }}>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Date")}</th><th>{t("Rôle")}</th><th>{t("Action")}</th><th>{t("Élément")}</th><th>{t("Auteur")}</th><th>{t("Patient")}</th></tr></thead>
              <tbody>
                {list.data.content.map((e, i) => (
                  <tr key={`${e.occurredAt}-${i}`}>
                    <td className="num">{fmtDateTime(e.occurredAt)}</td>
                    <td>{label(ROLE, e.actorRole)}</td>
                    <td><span className={`chip ${e.action === "INTEGRITY_FAILURE" ? "c-bad" : e.action === "READ" ? "c-blue" : "c-grey"}`}>{label(AUDIT_ACTION, e.action)}</span></td>
                    <td>{label(AUDIT_TARGET, e.targetType)}</td>
                    <td className="mono small">{e.actorId ? e.actorId.slice(0, 8) : "-"}</td>
                    <td className="mono small">{e.patientId ? <button className="link-btn" onClick={() => { setPatientId(e.patientId!); setApplied({ ...applied, patientId: e.patientId! }); }}>{e.patientId.slice(0, 8)}</button> : "-"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={t("Aucun événement sur cette période.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
    </div>
  );
}

// ---------------------------------------------------------------- billing administration (G-36)

type BillingTab = "items" | "ledger" | "alerts" | "export";

export function BillingAdmin() {
  useDocumentTitle(t("Facturation"));
  const [tab, setTab] = useState<BillingTab>("items");
  return (
    <div>
      <PageHeader title={t("Facturation")} sub={t("Tarifs, registre des paiements, corrections et alertes. L'administrateur ne voit pas les factures des patients.")} />
      <div className="underline-tabs">
        {([["items", "Tarifs"], ["ledger", "Registre des paiements"], ["alerts", "Alertes"], ["export", "Export CSV"]] as [BillingTab, string][]).map(([k, v]) => <button key={k} className={tab === k ? "on" : ""} onClick={() => setTab(k)}>{t(v)}</button>)}
      </div>
      {tab === "items" && <PriceList />}
      {tab === "ledger" && <Ledger />}
      {tab === "alerts" && <Alerts />}
      {tab === "export" && <BillingExport />}
    </div>
  );
}

function PriceList() {
  const list = useAsync(() => billingAdminApi.items(), []);
  const [editing, setEditing] = useState<BillingItem | "new" | null>(null);
  return (
    <div className="card">
      <div className="card-head"><h2>{t("Prestations et tarifs")}</h2><div className="spacer" /><button className="btn small" onClick={() => setEditing("new")}><Plus size={14} /> {t("Nouvelle prestation")}</button></div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Prestation")}</th><th className="num">{t("Prix")}</th><th>{t("État")}</th><th>{t("Modifiée")}</th><th /></tr></thead>
            <tbody>
              {list.data.map((i) => (
                <tr key={i.id}>
                  <td className="strong">{i.label}</td><td className="num">{fmtTnd(i.unitPrice)}</td>
                  <td>{i.active ? <span className="chip c-ok">{t("Active")}</span> : <span className="chip c-grey">{t("Inactive")}</span>}</td>
                  <td>{fmtDateTime(i.updatedAt)}</td>
                  <td style={{ textAlign: "right" }}><button className="btn ghost small" onClick={() => setEditing(i)}>{t("Modifier")}</button></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucune prestation : ajoutez-en pour que le secrétariat puisse facturer.")} />)}
      {editing && <ItemForm item={editing === "new" ? undefined : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); list.reload(); }} />}
    </div>
  );
}

function ItemForm({ item, onClose, onSaved }: { item?: BillingItem; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [lbl, setLabel] = useState(item?.label ?? "");
  const [price, setPrice] = useState(item?.unitPrice ?? "");
  const [active, setActive] = useState(item?.active ?? true);
  const [busy, setBusy] = useState(false);
  const amount = normalizeAmount(price);
  async function save() {
    if (!amount || !lbl.trim()) return;
    setBusy(true);
    try {
      if (item) await billingAdminApi.updateItem(item.id, { label: lbl.trim(), unitPrice: amount, active });
      else await billingAdminApi.createItem({ label: lbl.trim(), unitPrice: amount, active });
      toast(t("Tarif enregistré."));
      onSaved();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={item ? t("Modifier la prestation") : t("Nouvelle prestation")} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={save} disabled={busy || !amount || !lbl.trim()}>{busy && <span className="spinner" />}{t("Enregistrer")}</button></>}>
      {/* OBS-22: label and price side by side, the price with its currency and the amount as it will appear. */}
      <div className="form">
        <div className="tariff-grid">
          <Field label={t("Libellé de la prestation")}><input value={lbl} onChange={(e) => setLabel(e.target.value)} placeholder={t("Ex. Consultation")} maxLength={100} /></Field>
          <Field label={t("Prix unitaire")} hint={amount ? t("Affiché : {amount}", { amount: fmtTnd(amount) }) : t("Jusqu'à 3 décimales, ex. 50 ou 50.500")} error={price && !amount ? t("Montant invalide (3 décimales max.).") : undefined}>
            <div className="input-suffix">
              <input inputMode="decimal" value={price} onChange={(e) => setPrice(e.target.value)} placeholder="50.000" aria-invalid={!!price && !amount} />
              <span aria-hidden="true">{t("TND")}</span>
            </div>
          </Field>
        </div>
        <label className="check"><input type="checkbox" checked={active} onChange={(e) => setActive(e.target.checked)} /> <span><b>{t("Active")}</b> {t(": proposée lors de la facturation. Une prestation n'est jamais supprimée ; désactivez-la pour ne plus la proposer.")}</span></label>
      </div>
    </Modal>
  );
}

function Ledger() {
  const toast = useToast();
  const [invoiceNumber, setInvoiceNumber] = useState("");
  const list = usePaged((page) => billingAdminApi.ledger({ invoiceNumber: invoiceNumber.trim() || undefined, page, size: 20 }), [invoiceNumber]);
  const [correcting, setCorrecting] = useState<LedgerEntry | null>(null);
  const [reason, setReason] = useState("");
  const [busy, setBusy] = useState(false);
  async function correct() {
    if (!correcting) return;
    setBusy(true);
    try {
      await billingAdminApi.correct(correcting.paymentId, reason.trim());
      toast(t("Paiement corrigé."));
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setCorrecting(null);
      setReason("");
    }
  }
  return (
    <div className="card">
      <div className="card-head"><input value={invoiceNumber} onChange={(e) => setInvoiceNumber(e.target.value)} placeholder={t("N° de facture (F-2026-…)")} style={{ maxWidth: 260 }} aria-label={t("Numéro de facture")} /></div>
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.content.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Date")}</th><th>{t("Facture")}</th><th>{t("Dossier")}</th><th>{t("Moyen")}</th><th className="num">{t("Montant")}</th><th>{t("État")}</th><th /></tr></thead>
            <tbody>
              {list.data.content.map((p) => (
                <tr key={p.paymentId}>
                  <td className="num">{fmtDateTime(p.paidAt)}</td><td className="num">{p.invoiceNumber}</td><td className="num">{p.patientFileNumber}</td><td>{PAYMENT_METHOD[p.method]}</td>
                  <td className="num">{fmtTnd(p.amount, p.currency)}{p.providerAmount && <div className="small muted">{p.providerAmount} {p.providerCurrency}</div>}</td>
                  <td><span className={`chip ${p.status === "VALID" ? "c-ok" : "c-grey"}`}>{PAYMENT_STATUS[p.status]}</span>{p.correction && <div className="small muted">{p.correction.reason}</div>}</td>
                  <td style={{ textAlign: "right" }}>{p.status === "VALID" && p.method !== "STRIPE_CHECKOUT" && <button className="btn ghost small" onClick={() => setCorrecting(p)}><RotateCcw size={14} /> {t("Corriger")}</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucun paiement.")} />)}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
      {correcting && (
        <ConfirmDialog title={t("Corriger ce paiement ?")} danger busy={busy} confirmDisabled={!reason.trim()} confirmLabel={t("Corriger")} onCancel={() => setCorrecting(null)} onConfirm={correct}
          message={t("Le paiement de {amount} sur {invoice} ne comptera plus ; le solde de la facture augmente d'autant. Rien n'est supprimé.", { amount: fmtTnd(correcting.amount), invoice: correcting.invoiceNumber })}>
          <Field label={t("Motif (obligatoire)")}><input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={500} /></Field>
        </ConfirmDialog>
      )}
    </div>
  );
}

function Alerts() {
  const toast = useToast();
  const [resolved, setResolved] = useState(false);
  const list = useAsync(() => billingAdminApi.alerts(resolved), [resolved]);
  const [resolving, setResolving] = useState<Alert | null>(null);
  const [note, setNote] = useState("");
  const [busy, setBusy] = useState(false);
  async function resolve() {
    if (!resolving) return;
    setBusy(true);
    try {
      await billingAdminApi.resolveAlert(resolving.id, note.trim());
      toast(t("Alerte traitée : la facture est débloquée."));
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setResolving(null);
      setNote("");
    }
  }
  return (
    <div className="card">
      <div className="card-head"><div className="tabs"><button className={!resolved ? "on" : ""} onClick={() => setResolved(false)}>{t("À traiter")}</button><button className={resolved ? "on" : ""} onClick={() => setResolved(true)}>{t("Traitées")}</button></div></div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>{t("Date")}</th><th>{t("Type")}</th><th>{t("Facture")}</th><th>{t("Dossier")}</th><th className="num">{t("Montant attendu")}</th><th /></tr></thead>
            <tbody>
              {list.data.map((a) => (
                <tr key={a.id}>
                  <td className="num">{fmtDateTime(a.createdAt)}</td><td>{ALERT_TYPE[a.type]}</td><td className="num">{a.invoiceNumber ?? "-"}</td><td className="num">{a.patientFileNumber ?? "-"}</td>
                  <td className="num">{a.expectedAmount ? fmtTnd(a.expectedAmount) : "-"}</td>
                  <td style={{ textAlign: "right" }}>{a.resolvedAt ? <span className="small muted">{a.resolutionNote}</span> : <button className="btn secondary small" onClick={() => setResolving(a)}><CheckCircle2 size={14} /> {t("Traiter")}</button>}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={resolved ? t("Aucune alerte traitée.") : t("Aucune alerte à traiter.")} />)}
      {resolving && (
        <ConfirmDialog title={t("Traiter cette alerte ?")} busy={busy} confirmDisabled={!note.trim()} confirmLabel={t("Marquer comme traitée")} onCancel={() => setResolving(null)} onConfirm={resolve}
          message={t("Vérifiez le paiement dans le tableau de bord Stripe (mode test) avant de débloquer la facture.")}>
          <Field label={t("Note (obligatoire)")}><textarea value={note} onChange={(e) => setNote(e.target.value)} maxLength={1000} /></Field>
        </ConfirmDialog>
      )}
    </div>
  );
}

// ---------------------------------------------------------------- reporting CSV (G-32, optional)

/** GET /reporting/datasets + /reporting/export (ADMIN): aggregates only; period required for DAY/WEEK/MONTH, forbidden for NONE, ≤ 366 days. */
export function ReportingExport() {
  useDocumentTitle(t("Export statistiques"));
  const toast = useToast();
  const datasets = useAsync(() => reportingApi.datasets(), []);
  const today = todayKey();
  const [name, setName] = useState("");
  const [from, setFrom] = useState(`${today.slice(0, 4)}-01-01`);
  const [to, setTo] = useState(today);
  const [busy, setBusy] = useState(false);
  const ds: Dataset | undefined = datasets.data?.find((d) => d.name === name) ?? datasets.data?.[0];
  const periodic = ds && ds.period !== "NONE";
  const tooLong = periodic && (Date.parse(to) - Date.parse(from)) / 86_400_000 > 365;

  async function run() {
    if (!ds) return;
    setBusy(true);
    try {
      await download("/reporting/export", periodic ? { dataset: ds.name, from, to } : { dataset: ds.name }, `statistiques-${ds.name.replace(/_/g, "-")}.csv`);
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <PageHeader title={t("Export statistiques")} sub={t("Données agrégées et anonymes du cabinet, au format CSV. Les graphiques sont dans « Statistiques ».")} />
      {datasets.loading && <Loading />}
      {datasets.error && <ErrorBox error={datasets.error} onRetry={datasets.reload} />}
      {datasets.data && ds && (
        <div className="card pad form" style={{ maxWidth: 720 }}>
          <Field label={t("Jeu de données")}>
            <select value={ds.name} onChange={(e) => setName(e.target.value)}>{datasets.data.map((d) => <option key={d.name} value={d.name}>{d.name}</option>)}</select>
          </Field>
          <p className="muted" style={{ margin: 0 }}>{ds.description}</p>
          {periodic ? (
            <div className="form-grid">
              <DateField label={t("Du")} value={from} max={to || undefined} onChange={setFrom} />
              <DateField label={t("Au")} value={to} min={from || undefined} onChange={setTo} error={tooLong ? t("366 jours au maximum.") : undefined} />
            </div>
          ) : <p className="small muted" style={{ margin: 0 }}>{t("Instantané à la date du jour (pas de période).")}</p>}
          <button className="btn" style={{ alignSelf: "flex-start" }} disabled={busy || !!tooLong} onClick={run}><Download size={15} /> {t("Télécharger le CSV")}</button>
          <p className="small muted" style={{ margin: 0 }}>{t("Aucun nom, contact ni contenu médical. Chaque export est enregistré dans le journal.")}</p>
        </div>
      )}
    </div>
  );
}
