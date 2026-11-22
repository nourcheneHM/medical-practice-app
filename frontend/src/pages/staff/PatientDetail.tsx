import { Fragment, useEffect, useState } from "react";
import { Link, useParams, useSearchParams } from "react-router-dom";
import { AlertTriangle, ArrowLeft, Lock, Pencil, Plus, Trash2, Upload } from "lucide-react";
import { api, type ConsultationInput } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, Avatar, Empty, ErrorBox, InvoiceChip, Loading, Modal } from "../../components/ui";
import { PatientForm } from "./Patients";
import type { DocumentCategory, MedicalRecord, PrescriptionItem } from "../../types/domain";
import { age, fmtBytes, fmtDate, fmtDateTime, fmtDay, fmtMoney, fmtTime } from "../../utils/format";
import { t } from "../../i18n";

type Tab = "overview" | "appointments" | "record" | "consultations" | "documents" | "invoices";

export function PatientDetail() {
  const { id = "" } = useParams();
  const [params, setParams] = useSearchParams();
  const { user } = useAuth();
  const isDoctor = user?.role === "DOCTOR";
  const consultFor = params.get("consult");
  const [tab, setTab] = useState<Tab>(consultFor && isDoctor ? "consultations" : "overview");
  const [editing, setEditing] = useState(false);
  const patient = useAsync(() => api.getPatient(id), [id]);
  useDocumentTitle(patient.data ? `${patient.data.firstName} ${patient.data.lastName}` : "Patient");

  const tabs: [Tab, string, boolean][] = [
    ["overview", "Overview", false], ["appointments", "Appointments", false], ["record", "Medical record", !isDoctor],
    ["consultations", "Consultations", !isDoctor], ["documents", "Documents", !isDoctor], ["invoices", "Invoices", false],
  ];
  if (patient.loading) return <Loading />;
  if (patient.error) return <ErrorBox error={patient.error} onRetry={patient.reload} />;
  const p = patient.data!;

  return (
    <div>
      <Link to="/app/patients" className="small"><ArrowLeft size={14} /> Patients</Link>
      <div className="page-head" style={{ marginTop: 10 }}>
        <div className="person" style={{ gap: 14 }}>
          <Avatar first={p.firstName} last={p.lastName} large />
          <div>
            <h1>{p.firstName} {p.lastName}</h1>
            <div className="sub">{age(p.dateOfBirth)} years · born {fmtDate(`${p.dateOfBirth}T12:00:00Z`)} · {p.phone}</div>
          </div>
        </div>
        <div className="spacer" />
        <button className="btn secondary" onClick={() => setEditing(true)}><Pencil size={15} /> Edit file</button>
      </div>
      <div className="underline-tabs" role="tablist">
        {tabs.map(([key, label, locked]) => (
          <button key={key} role="tab" aria-selected={tab === key} className={tab === key ? "on" : ""} onClick={() => setTab(key)}>
            {locked && <Lock size={12} />} {label}
          </button>
        ))}
      </div>
      {tab === "overview" && <Overview patientId={id} />}
      {tab === "appointments" && <PatientAppointments patientId={id} />}
      {tab === "record" && <RecordTab patientId={id} />}
      {tab === "consultations" && <ConsultationsTab patientId={id} appointmentId={consultFor} onDone={() => setParams({})} />}
      {tab === "documents" && <DocumentsTab patientId={id} />}
      {tab === "invoices" && <PatientInvoices patientId={id} />}
      {editing && <PatientForm id={id} initial={{ firstName: p.firstName, lastName: p.lastName, dateOfBirth: p.dateOfBirth, gender: p.gender, phone: p.phone, email: p.email, address: p.address, emergencyContact: p.emergencyContact }} onClose={() => setEditing(false)} onSaved={() => { setEditing(false); patient.reload(); }} />}
    </div>
  );
}

function Overview({ patientId }: { patientId: string }) {
  const p = useAsync(() => api.getPatient(patientId), [patientId]).data;
  if (!p) return <Loading />;
  return (
    <div className="grid cols-2">
      <div className="card pad">
        <h2 style={{ marginBottom: 12 }}>Identity and contact</h2>
        <dl className="kv">
          <dt>Gender</dt><dd>{p.gender ? p.gender.toLowerCase() : "-"}</dd>
          <dt>Email</dt><dd>{p.email ?? "-"}</dd>
          <dt>Phone</dt><dd>{p.phone ?? "-"} {p.phoneVerified && <span className="chip c-ok">verified</span>}</dd>
          <dt>Address</dt><dd>{p.address ?? "-"}</dd>
          <dt>Emergency contact</dt><dd>{p.emergencyContact ?? "-"}</dd>
          <dt>National ID</dt><dd>{p.nationalIdMasked ?? "-"} <span className="small muted">encrypted, searchable by exact value only</span></dd>
          <dt>Online account</dt><dd>{p.userId ? "Yes" : "No (file created at the desk)"}</dd>
          <dt>File created</dt><dd>{fmtDate(p.createdAt)}</dd>
        </dl>
      </div>
      <div className="card pad">
        <h2 style={{ marginBottom: 12 }}>Access rules</h2>
        <ul className="muted" style={{ paddingLeft: 18, lineHeight: 1.7, margin: 0 }}>
          <li>Medical record, consultations and documents: the patient's doctors, and the patient for their own file (read only).</li>
          <li>Every opening and change of medical data is written to the audit log.</li>
          <li>Secretaries manage this file, the agenda and invoices.</li>
          <li>The administrator has no access to patient files.</li>
        </ul>
      </div>
    </div>
  );
}

function PatientAppointments({ patientId }: { patientId: string }) {
  const list = useAsync(() => api.agenda({ from: "2000-01-01", to: "2100-01-01" }).then((all) => all.filter((a) => a.patientId === patientId).reverse()), [patientId]);
  if (list.loading) return <Loading />;
  if (list.error) return <ErrorBox error={list.error} />;
  return (
    <div className="card">
      {list.data!.length ? (
        <div className="table-wrap"><table className="table"><thead><tr><th>Date</th><th>Type</th><th>Doctor</th><th>Status</th></tr></thead><tbody>
          {list.data!.map((a) => <tr key={a.id}><td>{fmtDay(a.start)}<div className="small muted">{fmtTime(a.start)}</div></td><td>{a.typeName}</td><td>{a.doctorName}</td><td><AppointmentChip status={a.status} /></td></tr>)}
        </tbody></table></div>
      ) : <Empty text="No appointment with you for this patient." />}
    </div>
  );
}

/** Loads the medical record. A secretary sees the real 403 of the API, and the attempt is audited (AC-4). */
function RecordTab({ patientId }: { patientId: string }) {
  const toast = useToast();
  const rec = useAsync(() => api.getMedicalRecord(patientId), [patientId]);
  const [form, setForm] = useState<Omit<MedicalRecord, "patientId" | "updatedAt"> | null>(null);
  const [busy, setBusy] = useState(false);
  if (rec.loading) return <Loading label="Decrypting the medical record…" />;
  if (rec.error) return <ErrorBox error={rec.error} />;
  const r = rec.data!;

  async function save() {
    if (!form) return;
    setBusy(true);
    try {
      rec.setData(await api.updateMedicalRecord(patientId, form));
      setForm(null);
      toast("Medical record saved (encrypted, change audited).");
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Save failed.", true);
    } finally {
      setBusy(false);
    }
  }

  const fields: [keyof Omit<MedicalRecord, "patientId" | "updatedAt">, string][] = [["bloodType", "Blood type"], ["allergies", "Allergies"], ["medicalHistory", "Medical history"], ["chronicConditions", "Chronic conditions"]];
  return (
    <div className="card pad">
      <div className="row" style={{ marginBottom: 12 }}>
        <h2>Medical record</h2>
        <span className="chip c-grey"><Lock size={11} /> Encrypted · access audited</span>
        <div className="spacer" />
        {!form && <button className="btn secondary small" onClick={() => setForm({ bloodType: r.bloodType, allergies: r.allergies, medicalHistory: r.medicalHistory, chronicConditions: r.chronicConditions })}><Pencil size={14} /> Edit</button>}
      </div>
      {form ? (
        <div className="form">
          {fields.map(([k, label]) => (
            <label className="field" key={k}>{label}
              {k === "bloodType" ? <input value={form[k] ?? ""} onChange={(e) => setForm({ ...form, [k]: e.target.value })} maxLength={5} /> : <textarea value={form[k] ?? ""} onChange={(e) => setForm({ ...form, [k]: e.target.value })} />}
            </label>
          ))}
          <div className="row"><button className="btn secondary" onClick={() => setForm(null)}>Cancel</button><button className="btn" onClick={save} disabled={busy}>Save</button></div>
        </div>
      ) : (
        <dl className="kv">
          {fields.map(([k, label]) => (
            <Fragment key={k}><dt>{label}</dt><dd style={k === "allergies" && r.allergies && r.allergies !== "None known" ? { color: "var(--bad)" } : undefined}>{r[k] || "-"}</dd></Fragment>
          ))}
          <dt>Last change</dt><dd>{fmtDateTime(r.updatedAt)}</dd>
        </dl>
      )}
    </div>
  );
}

function ConsultationsTab({ patientId, appointmentId, onDone }: { patientId: string; appointmentId: string | null; onDone: () => void }) {
  const list = useAsync(() => api.listConsultations(patientId), [patientId]);
  const record = useAsync(() => api.getMedicalRecord(patientId).catch(() => undefined), [patientId]);
  const [writing, setWriting] = useState(!!appointmentId);
  useEffect(() => setWriting(!!appointmentId), [appointmentId]);
  if (list.loading) return <Loading />;
  if (list.error) return <ErrorBox error={list.error} />;
  const allergies = record.data?.allergies && record.data.allergies !== "None known" ? record.data.allergies : null;

  return (
    <div className="stack">
      {allergies && <div className="alert bad"><AlertTriangle size={16} /><div><b>Allergies:</b> {allergies}</div></div>}
      <div className="row"><h2>Consultations</h2><div className="spacer" /><button className="btn" onClick={() => setWriting(true)}><Plus size={16} /> New consultation</button></div>
      {list.data!.length ? (
        <div className="card pad">
          <ul className="timeline">
            {list.data!.map((c) => (
              <li key={c.id}>
                <div className="row"><b>{fmtDay(c.date)}</b><span className="muted small">{c.doctorName}</span></div>
                <div style={{ marginTop: 6 }}><span className="muted">Reason:</span> {c.reason || "-"}</div>
                <div><span className="muted">Diagnosis:</span> <b>{c.diagnosis || "-"}</b></div>
                {c.notes && <div className="small muted">{c.notes}</div>}
                {c.prescription && (
                  <div className="card pad" style={{ marginTop: 8, background: "var(--bg)" }}>
                    <div className="small strong">Prescription</div>
                    {c.prescription.items.map((it, i) => <div key={i} className="small">{it.medication} · {it.dosage} · {it.frequency}{it.durationDays ? ` · ${it.durationDays} days` : ""}</div>)}
                    {c.prescription.instructions && <div className="small muted">{c.prescription.instructions}</div>}
                  </div>
                )}
              </li>
            ))}
          </ul>
        </div>
      ) : <div className="card"><Empty text="No consultation recorded yet." /></div>}
      {writing && <ConsultationForm patientId={patientId} appointmentId={appointmentId} allergies={allergies} onClose={() => { setWriting(false); onDone(); }} onSaved={() => { setWriting(false); onDone(); list.reload(); }} />}
    </div>
  );
}

function ConsultationForm({ patientId, appointmentId, allergies, onClose, onSaved }: { patientId: string; appointmentId: string | null; allergies: string | null; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [f, setF] = useState<ConsultationInput>({ appointmentId, reason: "", notes: "", diagnosis: "" });
  const [items, setItems] = useState<PrescriptionItem[]>([]);
  const [instructions, setInstructions] = useState("");
  const [busy, setBusy] = useState(false);

  async function save() {
    setBusy(true);
    try {
      const prescription = items.filter((i) => i.medication.trim()).length ? { instructions, items: items.filter((i) => i.medication.trim()) } : null;
      await api.addConsultation(patientId, { ...f, prescription });
      toast(appointmentId ? "Consultation saved. The appointment is marked as completed; the secretary can invoice it." : "Consultation saved.");
      onSaved();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Save failed.", true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title="New consultation" wide onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" onClick={save} disabled={busy || !f.reason?.trim()}>{busy && <span className="spinner" />}Save consultation</button></>
    }>
      <div className="form">
        {appointmentId && <div className="alert info">Linked to today's appointment.</div>}
        {allergies && <div className="alert bad"><AlertTriangle size={16} /><div>Known allergies: <b>{allergies}</b>. Check the prescription.</div></div>}
        <label className="field">Reason for the visit<input value={f.reason} onChange={(e) => setF({ ...f, reason: e.target.value })} /></label>
        <label className="field">Notes<textarea value={f.notes} onChange={(e) => setF({ ...f, notes: e.target.value })} /></label>
        <label className="field">Diagnosis<input value={f.diagnosis} onChange={(e) => setF({ ...f, diagnosis: e.target.value })} /></label>
        <div className="row"><h3>Prescription</h3><button type="button" className="btn ghost small" onClick={() => setItems([...items, { medication: "", dosage: "", frequency: "", durationDays: 7 }])}><Plus size={14} /> Add a medication</button></div>
        {items.map((it, i) => (
          <div key={i} className="row" style={{ alignItems: "flex-end" }}>
            <label className="field" style={{ flex: 2 }}>Medication<input value={it.medication} onChange={(e) => setItems(items.map((x, k) => (k === i ? { ...x, medication: e.target.value } : x)))} /></label>
            <label className="field" style={{ flex: 1 }}>Dosage<input value={it.dosage} onChange={(e) => setItems(items.map((x, k) => (k === i ? { ...x, dosage: e.target.value } : x)))} /></label>
            <label className="field" style={{ flex: 1.3 }}>Frequency<input value={it.frequency} onChange={(e) => setItems(items.map((x, k) => (k === i ? { ...x, frequency: e.target.value } : x)))} /></label>
            <label className="field" style={{ width: 80 }}>Days<input type="number" min={1} value={it.durationDays ?? ""} onChange={(e) => setItems(items.map((x, k) => (k === i ? { ...x, durationDays: Number(e.target.value) || undefined } : x)))} /></label>
            <button type="button" className="iconbtn" aria-label="Remove" onClick={() => setItems(items.filter((_, k) => k !== i))}><Trash2 size={15} /></button>
          </div>
        ))}
        {items.length > 0 && <label className="field">Instructions<input value={instructions} onChange={(e) => setInstructions(e.target.value)} placeholder="e.g. Take with water after meals." /></label>}
        <p className="small muted">Reason, notes, diagnosis and prescription are encrypted before they are stored.</p>
      </div>
    </Modal>
  );
}

function DocumentsTab({ patientId }: { patientId: string }) {
  const toast = useToast();
  const docs = useAsync(() => api.listDocuments(patientId), [patientId]);
  const [file, setFile] = useState<File | null>(null);
  const [category, setCategory] = useState<DocumentCategory>("LAB_RESULT");
  const [share, setShare] = useState(true);
  const [busy, setBusy] = useState(false);
  if (docs.loading) return <Loading />;
  if (docs.error) return <ErrorBox error={docs.error} />;

  async function upload(e: React.FormEvent) {
    e.preventDefault();
    if (!file) return;
    if (file.size > 10 * 1024 * 1024) return toast("Files are limited to 10 MB.", true);
    setBusy(true);
    try {
      await api.uploadDocument(patientId, file, category, share);
      toast("Document uploaded and encrypted.");
      setFile(null);
      docs.reload();
    } catch (err) {
      toast(err instanceof ApiError ? err.message : "Upload failed.", true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="stack">
      <form className="card pad row" onSubmit={upload} style={{ alignItems: "flex-end" }}>
        <label className="field" style={{ flex: 1, minWidth: 220 }}>File (PDF or image, max 10 MB)<input type="file" accept="application/pdf,image/*" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></label>
        <label className="field">Category<select value={category} onChange={(e) => setCategory(e.target.value as DocumentCategory)}>{(["LAB_RESULT", "SCAN", "REPORT", "OTHER"] as const).map((c) => <option key={c} value={c}>{t(`doc.${c}`)}</option>)}</select></label>
        <label className="check" style={{ alignItems: "center" }}><input type="checkbox" checked={share} onChange={(e) => setShare(e.target.checked)} /> Share with the patient</label>
        <button className="btn" disabled={!file || busy}><Upload size={15} /> Upload</button>
      </form>
      <div className="card">
        {docs.data!.length ? (
          <div className="table-wrap"><table className="table"><thead><tr><th>File</th><th>Category</th><th>Uploaded</th><th>Size</th><th>Patient sees it</th></tr></thead><tbody>
            {docs.data!.map((d) => <tr key={d.id}><td className="strong">{d.fileName}</td><td><span className="tag">{t(`doc.${d.category}`)}</span></td><td>{fmtDate(d.uploadedAt)}<div className="small muted">{d.uploadedBy}</div></td><td className="num">{fmtBytes(d.sizeBytes)}</td><td>{d.sharedWithPatient ? "Yes" : "No"}</td></tr>)}
          </tbody></table></div>
        ) : <Empty text="No document yet." />}
      </div>
    </div>
  );
}

function PatientInvoices({ patientId }: { patientId: string }) {
  const list = useAsync(() => api.listInvoices({ patientId }), [patientId]);
  if (list.loading) return <Loading />;
  if (list.error) return <ErrorBox error={list.error} />;
  return (
    <div className="card">
      {list.data!.length ? (
        <div className="table-wrap"><table className="table"><thead><tr><th>Number</th><th>Issued</th><th>Total</th><th>Balance</th><th>Status</th></tr></thead><tbody>
          {list.data!.map((i) => <tr key={i.id}><td className="strong num">{i.number ?? "Draft"}</td><td>{i.issueDate ? fmtDate(`${i.issueDate}T12:00:00Z`) : "-"}</td><td className="num">{fmtMoney(i.total)}</td><td className="num">{fmtMoney(i.total - i.paid)}</td><td><InvoiceChip status={i.status} /></td></tr>)}
        </tbody></table></div>
      ) : <Empty text="No invoice." />}
      <div className="pad"><Link to={`/app/invoices?patient=${patientId}`}>Manage invoices →</Link></div>
    </div>
  );
}
