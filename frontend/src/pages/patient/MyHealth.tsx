import { useState } from "react";
import { FileText, HeartPulse, Pill, Stethoscope } from "lucide-react";
import { api } from "../../services/api";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { Empty, ErrorBox, Loading } from "../../components/ui";
import type { Consultation } from "../../types/domain";
import { fmtBytes, fmtDate } from "../../utils/format";
import { t } from "../../i18n";

/**
 * The patient's own medical information (CDC 3.4: medical data is reserved to authorised doctors AND the patient concerned).
 * Uses the same endpoints as the doctor's view; the backend lets a patient read only their own file, and audits it.
 */
export function MyHealth() {
  useDocumentTitle("My health record");
  const data = useAsync(async () => {
    const p = await api.myPatientFile();
    const [record, consultations, documents] = await Promise.all([api.getMedicalRecord(p.id), api.listConsultations(p.id), api.myDocuments()]);
    return { record, consultations, documents };
  }, []);
  const d = data.data;
  const [shown, setShown] = useState(6);
  const prescriptions = d?.consultations.filter((c) => c.prescription?.items.length).length ?? 0;

  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>My health record</h1><div className="sub">Your consultations, prescriptions and documents. Only you and your doctors can see them, and every opening is recorded.</div></div></div>
      {data.loading && <Loading />}
      {data.error && <ErrorBox error={data.error} onRetry={data.reload} />}
      {d && (
        <div className="health">
          <div className="card">
            <div className="card-head"><Stethoscope size={18} color="var(--p)" /><h2>Consultations</h2><span className="small muted right">{d.consultations.length} consultations · {prescriptions} prescriptions</span></div>
            {d.consultations.length ? (
              <ul className="timeline pad" style={{ paddingTop: 0 }}>
                {d.consultations.slice(0, shown).map((c) => <ConsultationItem key={c.id} c={c} />)}
              </ul>
            ) : <Empty text="No consultation recorded yet." />}
            {d.consultations.length > shown && (
              <div className="pad" style={{ paddingTop: 0 }}><button className="btn secondary block" onClick={() => setShown(shown + 10)}>Show older consultations ({d.consultations.length - shown})</button></div>
            )}
          </div>
          <div className="stack">
            <div className="card">
              <div className="card-head"><HeartPulse size={18} color="var(--p)" /><h2>Summary</h2></div>
              <div className="pad" style={{ paddingTop: 0 }}>
                <dl className="kv narrow">
                  <dt>Blood type</dt><dd>{d.record.bloodType || "-"}</dd>
                  <dt>Allergies</dt><dd>{d.record.allergies || "None known"}</dd>
                  <dt>Chronic conditions</dt><dd>{d.record.chronicConditions || "-"}</dd>
                  <dt>History</dt><dd>{d.record.medicalHistory || "-"}</dd>
                </dl>
                <p className="small muted" style={{ marginTop: 12, marginBottom: 0 }}>Something wrong? Tell your doctor at your next visit: only they can change your record.</p>
              </div>
            </div>
            <div className="card" id="documents">
              <div className="card-head"><FileText size={18} color="var(--p)" /><h2>Documents</h2></div>
              {d.documents.length ? (
                <ul className="doc-list">
                  {d.documents.map((doc) => (
                    <li key={doc.id}>
                      <FileText size={18} color="var(--p)" />
                      <div style={{ minWidth: 0 }}><b className="ellipsis">{doc.fileName}</b><div className="small muted">{t(`doc.${doc.category}`)} · {fmtDate(doc.uploadedAt)} · {fmtBytes(doc.sizeBytes)}</div></div>
                      <button className="btn ghost small right" title="Demo data: no real file" disabled>Download</button>
                    </li>
                  ))}
                </ul>
              ) : <Empty text="No document shared with you yet." />}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

function ConsultationItem({ c }: { c: Consultation }) {
  return (
    <li>
      <div className="row"><b>{fmtDate(c.date)}</b><span className="muted">{c.doctorName}</span></div>
      {c.reason && <div className="small" style={{ marginTop: 4 }}><span className="muted">Reason:</span> {c.reason}</div>}
      {c.diagnosis && <div className="small"><span className="muted">Diagnosis:</span> {c.diagnosis}</div>}
      {c.prescription?.items.length ? (
        <div className="rx">
          <div className="row small strong"><Pill size={14} color="var(--p)" /> Prescription</div>
          <ul>
            {c.prescription.items.map((it, i) => (
              <li key={i}><b>{it.medication}</b>{[it.dosage, it.frequency, it.durationDays ? `${it.durationDays} days` : ""].filter(Boolean).map((x) => ` · ${x}`).join("")}</li>
            ))}
          </ul>
          {c.prescription.instructions && <div className="small muted">{c.prescription.instructions}</div>}
        </div>
      ) : null}
    </li>
  );
}
