import { useState } from "react";
import { Download, Eye, FileText, HeartPulse, Pill, Stethoscope, Trash2 } from "lucide-react";
import { myRecordApi } from "../../services/api/medical";
import { download } from "../../services/download";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, Loading, Pager } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { DocumentUpload } from "../../components/DocumentUpload";
import { FilePreview } from "../../components/FilePreview";
import { ADDENDUM_FIELD, AUDIT_ACTION, AUDIT_TARGET, DOCUMENT_CATEGORY, HISTORY_CATEGORY, ROLE, label } from "../../i18n/labels";
import type { PatientDocument, Prescription } from "../../types/domain";
import { addDays, doctorName, fmtBytes, fmtDate, fmtDateTime, toInstantParam, todayKey } from "../../utils/format";

type Tab = "summary" | "consultations" | "prescriptions" | "documents" | "access";
const TABS: [Tab, string][] = [["summary", "Résumé"], ["consultations", "Consultations"], ["prescriptions", "Ordonnances"], ["documents", "Documents"], ["access", "Accès à mon dossier"]];

/** G-24: the patient's own record through /patients/me/*: finalized consultations only, never the clinical notes. */
export function MyHealth() {
  useDocumentTitle("Mon dossier médical");
  const [tab, setTab] = useState<Tab>("summary");
  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>Mon dossier médical</h1><div className="sub">Vos antécédents, consultations, ordonnances et documents. Seuls vous et vos médecins y avez accès, et chaque consultation est enregistrée.</div></div></div>
      <div className="underline-tabs" role="tablist">
        {TABS.map(([k, v]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? "on" : ""} onClick={() => setTab(k)}>{v}</button>)}
      </div>
      {tab === "summary" && <Summary />}
      {tab === "consultations" && <Consultations />}
      {tab === "prescriptions" && <Prescriptions />}
      {tab === "documents" && <Documents />}
      {tab === "access" && <AccessLog />}
    </div>
  );
}

function Summary() {
  const history = useAsync(() => myRecordApi.history(), []);
  if (history.loading) return <Loading />;
  if (history.error) return <PatientError error={history.error} onRetry={history.reload} />;
  const active = (history.data ?? []).filter((h) => h.status === "ACTIVE");
  const allergies = active.filter((h) => h.category === "ALLERGY");
  return (
    <div className="grid cols-2" style={{ alignItems: "start" }}>
      <div className="card">
        <div className="card-head"><HeartPulse size={18} color="var(--p)" /><h2>Antécédents et traitements</h2></div>
        {active.length ? (
          <ul className="entry-list">
            {active.map((h) => (
              <li key={h.id}><span className={`tag${h.category === "ALLERGY" ? " tag-bad" : ""}`}>{HISTORY_CATEGORY[h.category]}</span><div style={{ whiteSpace: "pre-wrap" }}>{h.content}</div><span className="small muted">Mis à jour le {fmtDate(h.updatedAt)}</span></li>
            ))}
          </ul>
        ) : <Empty text="Aucun antécédent enregistré." />}
      </div>
      <div className="card pad form">
        <h2>Allergies</h2>
        {allergies.length ? allergies.map((a) => <div key={a.id} className="alert bad">{a.content}</div>) : <p className="muted" style={{ margin: 0 }}>Aucune allergie connue.</p>}
        <p className="small muted" style={{ margin: 0 }}>Une information est fausse ? Signalez-la à votre médecin : seul un médecin peut modifier votre dossier.</p>
      </div>
    </div>
  );
}

function Consultations() {
  const list = usePaged((page) => myRecordApi.consultations(page, 10), []);
  if (list.loading && !list.data) return <Loading />;
  if (list.error) return <PatientError error={list.error} onRetry={list.reload} />;
  const page = list.data!;
  return (
    <div className="card">
      <div className="card-head"><Stethoscope size={18} color="var(--p)" /><h2>Consultations</h2></div>
      {page.content.length ? (
        <ul className="timeline pad" style={{ paddingTop: 0 }}>
          {page.content.map((c) => (
            <li key={c.id}>
              <div className="row"><b>{fmtDate(c.consultedAt)}</b><span className="muted">{doctorName(c.doctor)}</span></div>
              {c.reason && <div className="small" style={{ marginTop: 4 }}><span className="muted">Motif :</span> {c.reason}</div>}
              {c.diagnosis && <div className="small"><span className="muted">Diagnostic :</span> {c.diagnosis}</div>}
              {c.patientSummary && <div className="rx small" style={{ whiteSpace: "pre-wrap" }}>{c.patientSummary}</div>}
              {c.addenda.map((a, i) => <div key={i} className="small" style={{ marginTop: 4 }}><span className="tag">Addendum · {ADDENDUM_FIELD[a.field]}</span> {a.content} <span className="muted">({fmtDate(a.createdAt)})</span></div>)}
            </li>
          ))}
        </ul>
      ) : <Empty text="Aucune consultation pour le moment." />}
      <Pager {...page} onPage={list.setPage} />
    </div>
  );
}

export function PrescriptionCard({ p, actions }: { p: Prescription; actions?: React.ReactNode }) {
  return (
    <div className={`rx-card${p.status === "CANCELLED" ? " cancelled" : ""}`}>
      <div className="row"><Pill size={15} color="var(--p)" /><b>Ordonnance du {fmtDate(p.issuedAt)}</b><span className="muted small">{doctorName(p.doctor)}</span>{p.status === "CANCELLED" && <span className="chip c-grey">Annulée</span>}<div className="spacer" />{actions}</div>
      <ul>
        {p.items.map((it, i) => (
          <li key={i}><b>{it.medication}</b>{[it.dosage, it.frequency, it.duration].filter(Boolean).map((x) => ` · ${x}`).join("")}{it.instructions && <div className="small muted">{it.instructions}</div>}</li>
        ))}
      </ul>
    </div>
  );
}

function Prescriptions() {
  const list = usePaged((page) => myRecordApi.prescriptions(page, 10), []);
  if (list.loading && !list.data) return <Loading />;
  if (list.error) return <PatientError error={list.error} onRetry={list.reload} />;
  const page = list.data!;
  return (
    <div className="card">
      <div className="card-head"><Pill size={18} color="var(--p)" /><h2>Ordonnances</h2></div>
      <div className="pad stack" style={{ paddingTop: 0, gap: 10 }}>
        {page.content.length ? page.content.map((p) => <PrescriptionCard key={p.id} p={p} />) : <Empty text="Aucune ordonnance." />}
      </div>
      <Pager {...page} onPage={list.setPage} />
    </div>
  );
}

function Documents() {
  const toast = useToast();
  const list = usePaged((page) => myRecordApi.documents(page, 20), []);
  const [withdrawing, setWithdrawing] = useState<PatientDocument | null>(null);
  const [viewing, setViewing] = useState<PatientDocument | null>(null);
  const [busy, setBusy] = useState(false);

  async function open(d: PatientDocument) {
    try {
      await download(`/patients/me/documents/${d.id}/content`, undefined, d.originalFilename);
    } catch (e) {
      toast(messageFor(e), true);
    }
  }
  async function withdraw() {
    if (!withdrawing) return;
    setBusy(true);
    try {
      await myRecordApi.withdraw(withdrawing.id);
      toast("Document retiré.");
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setWithdrawing(null);
    }
  }

  return (
    <div className="stack">
      <div className="card">
        <div className="card-head"><h2>Ajouter un document</h2><span className="small muted right">Visible par vos médecins</span></div>
        <div className="pad" style={{ paddingTop: 0 }}><DocumentUpload onUpload={(f, c, t) => myRecordApi.upload(f, c, t)} onDone={() => { toast("Document ajouté."); list.reload(); }} /></div>
      </div>
      <div className="card">
        <div className="card-head"><FileText size={18} color="var(--p)" /><h2>Mes documents</h2></div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><PatientError error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Document</th><th>Catégorie</th><th>Ajouté le</th><th>Par</th><th>Taille</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((d) => (
                  <tr key={d.id}>
                    <td><div className="person"><FileText size={17} color="var(--p)" /><div><b>{d.title}</b><div className="small muted">{d.originalFilename}</div></div></div></td>
                    <td><span className="tag">{DOCUMENT_CATEGORY[d.category]}</span></td>
                    <td>{fmtDate(d.uploadedAt)}</td>
                    <td className="muted">{d.uploadedByMe ? "Vous" : ROLE[d.uploaderRole]}</td>
                    <td className="num">{fmtBytes(d.sizeBytes)}</td>
                    <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                      <button className="btn ghost small" onClick={() => setViewing(d)}><Eye size={14} /> Voir le fichier</button>
                      <button className="btn ghost small" onClick={() => open(d)}><Download size={14} /> Télécharger</button>
                      {d.uploadedByMe &&<button className="btn ghost small" onClick={() => setWithdrawing(d)} aria-label="Retirer"><Trash2 size={14} /></button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text="Aucun document." />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {viewing && <FilePreview path={`/patients/me/documents/${viewing.id}/content`} fallbackName={viewing.originalFilename} title={viewing.title} onClose={() => setViewing(null)} />}
      {withdrawing && <ConfirmDialog title="Retirer ce document ?" danger busy={busy} confirmLabel="Retirer" onCancel={() => setWithdrawing(null)} onConfirm={withdraw}
        message={`« ${withdrawing.title} » ne sera plus visible dans votre dossier. Rien n'est effacé : le cabinet en garde la trace.`} />}
    </div>
  );
}

function AccessLog() {
  const today = todayKey();
  const list = usePaged((page) => myRecordApi.accessLog({ from: toInstantParam(addDays(today, -365)), to: toInstantParam(addDays(today, 1)), page, size: 50 }), [today]);
  return (
    <div className="card">
      <div className="card-head"><Eye size={18} color="var(--p)" /><h2>Qui a consulté mon dossier</h2><span className="small muted right">12 derniers mois</span></div>
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><PatientError error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.content.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>Date</th><th>Personne</th><th>Action</th><th>Élément</th></tr></thead>
            <tbody>
              {list.data.content.map((e, i) => (
                <tr key={`${e.occurredAt}-${i}`}>
                  <td className="num">{fmtDateTime(e.occurredAt)}</td>
                  <td>{e.actorName === "vous" ? "Vous" : e.actorName}<div className="small muted">{label(ROLE, e.actorRole)}</div></td>
                  <td>{label(AUDIT_ACTION, e.action)}</td>
                  <td className="muted">{label(AUDIT_TARGET, e.targetType)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text="Personne n'a consulté votre dossier sur cette période." />)}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
    </div>
  );
}
