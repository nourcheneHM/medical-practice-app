import { useEffect, useRef, useState } from "react";
import { AlertTriangle, Download, Eye, FilePlus2, FileText, History, Lock, Pencil, Pill, Plus, Trash2 } from "lucide-react";
import { medicalApi } from "../../services/api/medical";
import { download } from "../../services/download";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, usePaged } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, Loading, Modal, Pager } from "../../components/ui";
import { DocumentUpload } from "../../components/DocumentUpload";
import { FilePreview } from "../../components/FilePreview";
import { StepperInput } from "../../components/StepperInput";
import { PrescriptionCard } from "../patient/MyHealth";
import { ADDENDUM_FIELD, DOCUMENT_CATEGORY, HISTORY_CATEGORY, ROLE } from "../../i18n/labels";
import type { AddendumField, Consultation, ConsultationInput, HistoryCategory, HistoryEntry, HistoryStatus, MedicalDocument, PrescriptionItem } from "../../types/domain";
import { doctorName, fmtBytes, fmtDate, fmtDateTime } from "../../utils/format";

// ---------------------------------------------------------------- history entries (G-21)

export function HistoryTab({ patientId }: { patientId: string }) {
  const list = useAsync(() => medicalApi.history(patientId), [patientId]);
  const [editing, setEditing] = useState<HistoryEntry | "new" | null>(null);
  const [revisions, setRevisions] = useState<HistoryEntry | null>(null);
  const [showInactive, setShowInactive] = useState(false);
  if (list.loading && !list.data) return <Loading />;
  if (list.error) return <ErrorBox error={list.error} onRetry={list.reload} />;
  const entries = (list.data ?? []).filter((h) => showInactive || h.status === "ACTIVE");
  const allergies = (list.data ?? []).filter((h) => h.category === "ALLERGY" && h.status === "ACTIVE");
  return (
    <div className="stack">
      {allergies.length > 0 && <div className="alert bad"><AlertTriangle size={18} /><div><b>Allergies :</b> {allergies.map((a) => a.content).join(" · ")}</div></div>}
      <div className="card">
        <div className="card-head">
          <h2>Antécédents, allergies et traitements</h2>
          <label className="check small" style={{ alignItems: "center" }}><input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} /> Afficher les inactifs</label>
          <div className="spacer" />
          <button className="btn small" onClick={() => setEditing("new")}><Plus size={14} /> Ajouter</button>
        </div>
        {entries.length ? (
          <ul className="entry-list">
            {entries.map((h) => (
              <li key={h.id} className={h.status === "INACTIVE" ? "inactive" : ""}>
                <span className={`tag${h.category === "ALLERGY" ? " tag-bad" : ""}`}>{HISTORY_CATEGORY[h.category]}</span>
                <div style={{ whiteSpace: "pre-wrap", flex: 1 }}>{h.content}{h.status === "INACTIVE" && <span className="chip c-grey" style={{ marginLeft: 6 }}>Inactif</span>}</div>
                <span className="small muted nowrap">{fmtDate(h.updatedAt)}</span>
                <button className="btn ghost small" onClick={() => setEditing(h)} aria-label="Modifier"><Pencil size={14} /></button>
                <button className="btn ghost small" onClick={() => setRevisions(h)} aria-label="Révisions"><History size={14} /></button>
              </li>
            ))}
          </ul>
        ) : <Empty text="Aucun antécédent." />}
      </div>
      {editing && <HistoryForm patientId={patientId} entry={editing === "new" ? undefined : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); list.reload(); }} />}
      {revisions && <HistoryRevisions entry={revisions} onClose={() => setRevisions(null)} />}
    </div>
  );
}

function HistoryForm({ patientId, entry, onClose, onSaved }: { patientId: string; entry?: HistoryEntry; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [category, setCategory] = useState<HistoryCategory>(entry?.category ?? "MEDICAL_ANTECEDENT");
  const [content, setContent] = useState(entry?.content ?? "");
  const [status, setStatus] = useState<HistoryStatus>(entry?.status ?? "ACTIVE");
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true);
    try {
      if (entry) await medicalApi.updateHistory(entry.id, { category, content: content.trim(), status });
      else await medicalApi.addHistory(patientId, category, content.trim());
      toast("Enregistré.");
      onSaved();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={entry ? "Modifier l'antécédent" : "Nouvel antécédent"} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy || !content.trim()}>{busy && <span className="spinner" />}Enregistrer</button></>}>
      <div className="form">
        <Field label="Catégorie"><select value={category} onChange={(e) => setCategory(e.target.value as HistoryCategory)}>{Object.entries(HISTORY_CATEGORY).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select></Field>
        <Field label="Contenu" hint={`${content.length} / 2000`}><textarea maxLength={2000} value={content} onChange={(e) => setContent(e.target.value)} /></Field>
        {entry && <Field label="Statut" hint="Rien n'est supprimé : une information qui ne s'applique plus devient inactive."><select value={status} onChange={(e) => setStatus(e.target.value as HistoryStatus)}><option value="ACTIVE">Actif</option><option value="INACTIVE">Inactif</option></select></Field>}
      </div>
    </Modal>
  );
}

function HistoryRevisions({ entry, onClose }: { entry: HistoryEntry; onClose: () => void }) {
  const list = useAsync(() => medicalApi.historyRevisions(entry.id), [entry.id]);
  return (
    <Modal title="Révisions" onClose={onClose}>
      {list.loading && <Loading />}
      {list.error && <ErrorBox error={list.error} />}
      <ul className="timeline">
        {(list.data ?? []).map((r) => (
          <li key={r.revision}><b>Révision {r.revision}</b> <span className="small muted">{fmtDateTime(r.changedAt)}</span><div className="small">{HISTORY_CATEGORY[r.category]} · {r.status === "ACTIVE" ? "Actif" : "Inactif"}</div><div style={{ whiteSpace: "pre-wrap" }}>{r.content}</div></li>
        ))}
      </ul>
    </Modal>
  );
}

// ---------------------------------------------------------------- consultations and prescriptions (G-22)

export function ConsultationsTab({ patientId }: { patientId: string }) {
  const { user } = useAuth();
  const list = usePaged((page) => medicalApi.consultations(patientId, page, 10), [patientId]);
  const [editing, setEditing] = useState<Consultation | "new" | null>(null);
  const [finalizing, setFinalizing] = useState<Consultation | null>(null);
  const [addendum, setAddendum] = useState<Consultation | null>(null);
  const [prescribing, setPrescribing] = useState<Consultation | null>(null);
  const [revisions, setRevisions] = useState<Consultation | null>(null);
  const [busy, setBusy] = useState(false);
  const toast = useToast();

  async function finalize() {
    if (!finalizing) return;
    setBusy(true);
    try {
      await medicalApi.finalize(finalizing.id);
      toast("Consultation finalisée : elle est visible par vos confrères et par le patient.");
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setFinalizing(null);
    }
  }

  return (
    <div className="card">
      <div className="card-head"><h2>Consultations</h2><span className="small muted">Finalisées et vos brouillons</span><div className="spacer" /><button className="btn small" onClick={() => setEditing("new")}><FilePlus2 size={14} /> Nouvelle consultation</button></div>
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.content.length ? (
        <ul className="timeline pad" style={{ paddingTop: 0 }}>
          {list.data.content.map((c) => {
            const mine = c.doctor.id === user?.id;
            return (
              <li key={c.id}>
                <div className="row">
                  <b>{fmtDateTime(c.consultedAt)}</b><span className="muted">{doctorName(c.doctor)}</span>
                  {c.status === "DRAFT" ? <span className="chip c-warn">Brouillon</span> : <span className="chip c-ok"><Lock size={11} /> Finalisée</span>}
                  <div className="spacer" />
                  {mine && c.status === "DRAFT" && <><button className="btn ghost small" onClick={() => setEditing(c)}><Pencil size={14} /> Modifier</button><button className="btn small" onClick={() => setFinalizing(c)}>Finaliser</button></>}
                  {mine && c.status === "FINALIZED" && <><button className="btn ghost small" onClick={() => setAddendum(c)}><Plus size={14} /> Addendum</button><button className="btn ghost small" onClick={() => setPrescribing(c)}><Pill size={14} /> Ordonnance</button></>}
                  {mine && c.status === "DRAFT" && <button className="btn ghost small" onClick={() => setPrescribing(c)}><Pill size={14} /> Ordonnance</button>}
                  <button className="btn ghost small" onClick={() => setRevisions(c)} aria-label="Révisions"><History size={14} /></button>
                </div>
                {c.reason && <div className="small" style={{ marginTop: 4 }}><span className="muted">Motif :</span> {c.reason}</div>}
                {c.diagnosis && <div className="small"><span className="muted">Diagnostic :</span> {c.diagnosis}</div>}
                {c.notes && <div className="small" style={{ whiteSpace: "pre-wrap" }}><span className="muted">Notes cliniques :</span> {c.notes}</div>}
                {c.patientSummary && <div className="rx small" style={{ whiteSpace: "pre-wrap" }}><span className="muted">Résumé pour le patient :</span> {c.patientSummary}</div>}
                {c.addenda.map((a) => <div key={a.id} className="small" style={{ marginTop: 4 }}><span className="tag">Addendum · {ADDENDUM_FIELD[a.field]}</span> {a.content} <span className="muted">({fmtDate(a.createdAt)})</span></div>)}
              </li>
            );
          })}
        </ul>
      ) : <Empty text="Aucune consultation." />)}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
      {editing && <ConsultationForm patientId={patientId} consultation={editing === "new" ? undefined : editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); list.reload(); }} />}
      {finalizing && <ConfirmDialog title="Finaliser cette consultation ?" busy={busy} confirmLabel="Finaliser" onCancel={() => setFinalizing(null)} onConfirm={finalize}
        message="Une fois finalisée, la consultation est visible par vos confrères et par le patient (sans les notes cliniques), et ne peut plus être modifiée : les corrections se font par addendum." />}
      {addendum && <AddendumForm c={addendum} onClose={() => setAddendum(null)} onSaved={() => { setAddendum(null); list.reload(); }} />}
      {prescribing && <PrescriptionForm c={prescribing} onClose={() => setPrescribing(null)} onSaved={() => setPrescribing(null)} />}
      {revisions && <ConsultationRevisions c={revisions} onClose={() => setRevisions(null)} />}
    </div>
  );
}

function ConsultationForm({ patientId, consultation, onClose, onSaved }: { patientId: string; consultation?: Consultation; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [f, setF] = useState({ reason: consultation?.reason ?? "", diagnosis: consultation?.diagnosis ?? "", notes: consultation?.notes ?? "", patientSummary: consultation?.patientSummary ?? "" });
  const [busy, setBusy] = useState(false);
  const set = (k: keyof typeof f) => (e: React.ChangeEvent<HTMLTextAreaElement | HTMLInputElement>) => setF({ ...f, [k]: e.target.value });
  async function save() {
    setBusy(true);
    const body: ConsultationInput = { reason: f.reason.trim() || null, diagnosis: f.diagnosis.trim() || null, notes: f.notes.trim() || null, patientSummary: f.patientSummary.trim() || null };
    try {
      if (consultation) await medicalApi.updateConsultation(consultation.id, { ...body, consultedAt: consultation.consultedAt });
      else await medicalApi.createConsultation(patientId, body);
      toast(consultation ? "Brouillon enregistré." : "Brouillon créé. Finalisez-le quand il est complet.");
      onSaved();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={consultation ? "Modifier le brouillon" : "Nouvelle consultation (brouillon)"} wide onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}Enregistrer le brouillon</button></>}>
      <div className="form">
        <Field label="Motif"><input maxLength={10000} value={f.reason} onChange={set("reason")} /></Field>
        <Field label="Diagnostic"><input maxLength={10000} value={f.diagnosis} onChange={set("diagnosis")} /></Field>
        <Field label="Notes cliniques" hint="Jamais visibles par le patient."><textarea maxLength={10000} value={f.notes} onChange={set("notes")} /></Field>
        <Field label="Résumé pour le patient" hint="Visible par le patient après finalisation."><textarea maxLength={10000} value={f.patientSummary} onChange={set("patientSummary")} /></Field>
        <p className="small muted" style={{ margin: 0 }}>Enregistrer une consultation ne change pas le statut du rendez-vous : marquez-le « Terminé » depuis l'agenda.</p>
      </div>
    </Modal>
  );
}

function AddendumForm({ c, onClose, onSaved }: { c: Consultation; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [field, setField] = useState<AddendumField>("GENERAL");
  const [content, setContent] = useState("");
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true);
    try {
      await medicalApi.addAddendum(c.id, field, content.trim());
      toast("Addendum ajouté.");
      onSaved();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title="Ajouter un addendum" onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy || !content.trim()}>{busy && <span className="spinner" />}Ajouter</button></>}>
      <div className="form">
        <Field label="Concerne" hint="Le patient voit les addenda sur le motif, le diagnostic et le résumé.">
          <select value={field} onChange={(e) => setField(e.target.value as AddendumField)}>{Object.entries(ADDENDUM_FIELD).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</select>
        </Field>
        <Field label="Texte"><textarea maxLength={10000} value={content} onChange={(e) => setContent(e.target.value)} /></Field>
      </div>
    </Modal>
  );
}

function ConsultationRevisions({ c, onClose }: { c: Consultation; onClose: () => void }) {
  const list = useAsync(() => medicalApi.consultationRevisions(c.id), [c.id]);
  return (
    <Modal title="Révisions de la consultation" wide onClose={onClose}>
      {list.loading && <Loading />}
      {list.error && <ErrorBox error={list.error} />}
      {list.data && !list.data.length && <p className="muted">Aucune révision.</p>}
      <ul className="timeline">
        {(list.data ?? []).map((r) => (
          <li key={r.revision}><b>Révision {r.revision}</b> <span className="small muted">{fmtDateTime(r.changedAt)}</span>
            {r.reason && <div className="small">Motif : {r.reason}</div>}{r.diagnosis && <div className="small">Diagnostic : {r.diagnosis}</div>}
            {r.notes && <div className="small">Notes : {r.notes}</div>}{r.patientSummary && <div className="small">Résumé : {r.patientSummary}</div>}</li>
        ))}
      </ul>
    </Modal>
  );
}

const emptyItem = (): PrescriptionItem => ({ medication: "", dosage: "", frequency: "", duration: "", instructions: "" });

/** Separate prescription form on an existing consultation (author only): 1–30 items, duration as text ("7 jours"). */
export function PrescriptionForm({ c, onClose, onSaved }: { c: Consultation; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [items, setItems] = useState<PrescriptionItem[]>([emptyItem()]);
  // Stable keys, so removing an entry never moves typed text into another one.
  const [keys, setKeys] = useState<number[]>([0]);
  const nextKey = useRef(1);
  const listRef = useRef<HTMLDivElement>(null);
  const [focusLast, setFocusLast] = useState(false);
  const [busy, setBusy] = useState(false);
  const valid = items.length > 0 && items.length <= 30 && items.every((i) => i.medication.trim());
  const set = (i: number, k: keyof PrescriptionItem, v: string) => setItems(items.map((x, j) => (j === i ? { ...x, [k]: v } : x)));
  const add = () => { setItems([...items, emptyItem()]); setKeys([...keys, nextKey.current++]); setFocusLast(true); };
  const remove = (i: number) => { setItems(items.filter((_, j) => j !== i)); setKeys(keys.filter((_, j) => j !== i)); };
  // OBS-20: a new entry appears right where the doctor is working, with the cursor in its first field.
  useEffect(() => {
    if (!focusLast) return;
    setFocusLast(false);
    const inputs = listRef.current?.querySelectorAll<HTMLInputElement>("[data-rx-medication]");
    const last = inputs?.[inputs.length - 1];
    last?.focus();
    last?.closest(".rx-item")?.scrollIntoView?.({ block: "nearest" });
  }, [focusLast]);
  async function save() {
    setBusy(true);
    const clean = items.map((i) => ({ medication: i.medication.trim(), dosage: i.dosage?.trim() || null, frequency: i.frequency?.trim() || null, duration: i.duration?.trim() || null, instructions: i.instructions?.trim() || null }));
    try {
      await medicalApi.prescribe(c.id, clean);
      toast(c.status === "DRAFT" ? "Ordonnance enregistrée. Elle sera visible par le patient après finalisation de la consultation." : "Ordonnance enregistrée.");
      onSaved();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={`Ordonnance · consultation du ${fmtDate(c.consultedAt)}`} wide onClose={onClose} footer={
      <><span className="small muted" style={{ marginRight: "auto" }}>{items.length} médicament{items.length > 1 ? "s" : ""} (30 max.)</span><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy || !valid}>{busy && <span className="spinner" />}Enregistrer l'ordonnance</button></>
    }>
      <div className="form" ref={listRef}>
        {items.map((it, i) => (
          <section key={keys[i]} className="rx-item" aria-label={`Médicament ${i + 1}`} data-testid="rx-item">
            <div className="rx-item-head">
              <span className="rx-num" aria-hidden="true">{i + 1}</span>
              <b>Médicament {i + 1}</b>
              <div className="spacer" />
              <button type="button" className="btn ghost small" onClick={() => remove(i)} disabled={items.length === 1} aria-label={`Retirer le médicament ${i + 1}`}><Trash2 size={14} /> Retirer</button>
            </div>
            <Field label="Nom du médicament"><input maxLength={200} value={it.medication} onChange={(e) => set(i, "medication", e.target.value)} placeholder="Ex. Paracétamol" data-rx-medication /></Field>
            <div className="rx-dose-grid">
              <StepperInput label="Dosage" kind="dosage" value={it.dosage ?? ""} onChange={(v) => set(i, "dosage", v)} placeholder="500 mg" />
              <StepperInput label="Fréquence" kind="frequency" value={it.frequency ?? ""} onChange={(v) => set(i, "frequency", v)} placeholder="2 fois par jour" />
              <StepperInput label="Durée" kind="duration" value={it.duration ?? ""} onChange={(v) => set(i, "duration", v)} placeholder="7 jours" />
            </div>
            <Field label="Instructions (facultatif)"><input maxLength={1000} value={it.instructions ?? ""} onChange={(e) => set(i, "instructions", e.target.value)} placeholder="Ex. après les repas" /></Field>
          </section>
        ))}
        <button type="button" className="btn secondary add-row" onClick={add} disabled={items.length >= 30}><Plus size={15} /> Ajouter un médicament</button>
        <p className="small muted" style={{ margin: 0 }}>Dosage, fréquence et durée se saisissent librement ; les boutons − / + et les flèches du clavier changent le nombre au début du texte.</p>
      </div>
    </Modal>
  );
}

export function PrescriptionsTab({ patientId }: { patientId: string }) {
  const { user } = useAuth();
  const toast = useToast();
  const list = usePaged((page) => medicalApi.prescriptions(patientId, page, 10), [patientId]);
  const [cancelling, setCancelling] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  async function cancel() {
    if (!cancelling) return;
    setBusy(true);
    try {
      await medicalApi.cancelPrescription(cancelling);
      toast("Ordonnance annulée.");
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setCancelling(null);
    }
  }
  return (
    <div className="card">
      <div className="card-head"><h2>Ordonnances</h2><span className="small muted">Une ordonnance se rédige depuis une consultation.</span></div>
      {list.loading && !list.data && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (
        <div className="pad stack" style={{ paddingTop: 0, gap: 10 }}>
          {list.data.content.length ? list.data.content.map((p) => (
            <PrescriptionCard key={p.id} p={p} actions={p.status === "ACTIVE" && p.doctor.id === user?.id ? <button className="btn ghost small" onClick={() => setCancelling(p.id)}>Annuler</button> : null} />
          )) : <Empty text="Aucune ordonnance." />}
        </div>
      )}
      {list.data && <Pager {...list.data} onPage={list.setPage} />}
      {cancelling && <ConfirmDialog title="Annuler cette ordonnance ?" danger busy={busy} confirmLabel="Annuler l'ordonnance" onCancel={() => setCancelling(null)} onConfirm={cancel} message="Rien n'est supprimé : l'ordonnance reste dans le dossier avec le statut « Annulée »." />}
    </div>
  );
}

// ---------------------------------------------------------------- documents (G-23)

export function DocumentsTab({ patientId }: { patientId: string }) {
  const { user } = useAuth();
  const toast = useToast();
  const list = usePaged((page) => medicalApi.documents(patientId, page, 20), [patientId]);
  const [withdrawing, setWithdrawing] = useState<MedicalDocument | null>(null);
  const [viewing, setViewing] = useState<MedicalDocument | null>(null);
  const [busy, setBusy] = useState(false);

  async function open(d: MedicalDocument) {
    try {
      await download(`/documents/${d.id}/content`, undefined, d.originalFilename);
    } catch (e) {
      // 500 DOCUMENT_INTEGRITY_FAILED: show the message once, never retry in a loop.
      toast(messageFor(e), true);
    }
  }
  async function withdraw() {
    if (!withdrawing) return;
    setBusy(true);
    try {
      await medicalApi.withdraw(withdrawing.id);
      toast("Document retiré.");
      list.reload();
    } catch (e) {
      toast(e instanceof ApiError ? messageFor(e) : "Échec.", true);
    } finally {
      setBusy(false);
      setWithdrawing(null);
    }
  }

  return (
    <div className="stack">
      <div className="card">
        <div className="card-head"><h2>Ajouter un document</h2></div>
        <div className="pad" style={{ paddingTop: 0 }}><DocumentUpload onUpload={(f, c, t) => medicalApi.upload(patientId, f, c, t)} onDone={() => { toast("Document ajouté (chiffré)."); list.reload(); }} /></div>
      </div>
      <div className="card">
        <div className="card-head"><h2>Documents</h2></div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Document</th><th>Catégorie</th><th>Ajouté</th><th>Taille</th><th>État</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((d) => (
                  <tr key={d.id}>
                    <td><div className="person"><FileText size={17} color="var(--p)" /><div><b>{d.title}</b><div className="small muted">{d.originalFilename}</div></div></div></td>
                    <td><span className="tag">{DOCUMENT_CATEGORY[d.category]}</span></td>
                    <td>{fmtDate(d.uploadedAt)}<div className="small muted">{ROLE[d.uploaderRole]}{d.uploadedBy === user?.id ? " (vous)" : ""}</div></td>
                    <td className="num">{fmtBytes(d.sizeBytes)}</td>
                    <td>{d.status === "AVAILABLE" ? <span className="chip c-ok">Disponible</span> : <span className="chip c-grey">Retiré</span>}</td>
                    <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                      <button className="btn ghost small" onClick={() => setViewing(d)}><Eye size={14} /> Voir le fichier</button>
                      <button className="btn ghost small" onClick={() => open(d)}><Download size={14} /> Télécharger</button>
                      {d.status === "AVAILABLE" && d.uploadedBy === user?.id && <button className="btn ghost small" onClick={() => setWithdrawing(d)} aria-label="Retirer"><Trash2 size={14} /></button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text="Aucun document." />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {viewing && <FilePreview path={`/documents/${viewing.id}/content`} fallbackName={viewing.originalFilename} title={viewing.title} onClose={() => setViewing(null)} />}
      {withdrawing && <ConfirmDialog title="Retirer ce document ?" danger busy={busy} confirmLabel="Retirer" onCancel={() => setWithdrawing(null)} onConfirm={withdraw}
        message={`« ${withdrawing.title} » ne sera plus visible par le patient. Rien n'est effacé.`} />}
    </div>
  );
}
