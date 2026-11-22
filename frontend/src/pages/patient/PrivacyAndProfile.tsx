import { useState } from "react";
import { Download, Pencil, ShieldCheck, Smartphone, Trash2 } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, ErrorBox, Loading } from "../../components/ui";
import { PhoneVerification } from "../../components/PhoneVerification";
import type { ConsentType, Patient } from "../../types/domain";
import { isValidE164, toE164 } from "../../services/phoneAuth";
import { fmtDate, fmtDateTime } from "../../utils/format";
import { t } from "../../i18n";

export function PrivacyConsent() {
  useDocumentTitle("Privacy & consent");
  const toast = useToast();
  const consents = useAsync(() => api.myConsents(), []);
  const requests = useAsync(() => api.myRequests(), []);
  const [confirmErase, setConfirmErase] = useState(false);
  const [busy, setBusy] = useState(false);

  async function toggle(type: ConsentType, granted: boolean) {
    try {
      consents.setData(await api.setConsent(type, granted));
      toast(`${t(`consent.${type}`)} ${granted ? "turned on" : "turned off"}.`);
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Change failed.", true);
    }
  }

  async function request(type: "EXPORT" | "ERASURE") {
    setBusy(true);
    try {
      await api.requestData(type);
      toast(type === "EXPORT" ? "Export requested. You will be told when it is ready." : "Erasure requested. The practice will review it.");
      setConfirmErase(false);
      requests.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Request failed.", true);
    } finally {
      setBusy(false);
    }
  }

  const get = (type: ConsentType) => consents.data?.find((c) => c.type === type);
  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>Privacy & consent</h1><div className="sub">Your choices and your rights under the GDPR. Every change is kept with its date.</div></div></div>
      <div className="grid cols-2">
        <div className="card">
          <div className="card-head"><h2>Notifications and consent</h2></div>
          {consents.loading && <Loading />}
          {consents.error && <div className="pad"><ErrorBox error={consents.error} /></div>}
          {consents.data && (
            <div className="pad form">
              <div className="alert info"><ShieldCheck size={16} /><div>Data processing: accepted on {get("DATA_PROCESSING") ? fmtDate(get("DATA_PROCESSING")!.at) : "-"} (privacy notice {get("DATA_PROCESSING")?.policyVersion}). To withdraw it, request the erasure of your data.</div></div>
              {(["EMAIL_REMINDERS", "SMS_REMINDERS"] as ConsentType[]).map((type) => (
                <label className="check" key={type} style={{ justifyContent: "space-between", alignItems: "center" }}>
                  <span><b>{t(`consent.${type}`)}</b><br /><span className="small muted">{type === "EMAIL_REMINDERS" ? "The day before your appointment." : "Two hours before. Needs a verified phone number."}{get(type) ? ` · changed ${fmtDateTime(get(type)!.at)}` : ""}</span></span>
                  <input type="checkbox" checked={!!get(type)?.granted} onChange={(e) => toggle(type, e.target.checked)} />
                </label>
              ))}
              <p className="small muted">Confirmations, cancellations and receipts are always sent. Messages never contain medical details.</p>
            </div>
          )}
        </div>
        <div className="card">
          <div className="card-head"><h2>Your data</h2></div>
          <div className="pad form">
            <button className="btn secondary" onClick={() => request("EXPORT")} disabled={busy}><Download size={16} /> Export my data</button>
            <button className="btn secondary" style={{ color: "var(--bad)" }} onClick={() => setConfirmErase(true)} disabled={busy}><Trash2 size={16} /> Request erasure of my data</button>
            <p className="small muted">Erasure anonymises your medical data and closes your account. Invoices are kept for the legal period with the minimum information required.</p>
            <h3>My requests</h3>
            {requests.data?.length ? (
              <table className="table"><tbody>{requests.data.map((r) => (
                <tr key={r.id}><td>{r.type === "EXPORT" ? "Data export" : "Erasure"}</td><td>{fmtDate(r.requestedAt)}</td><td><span className={`chip ${r.status === "PENDING" ? "c-blue" : r.status === "COMPLETED" ? "c-ok" : "c-grey"}`}>{r.status.toLowerCase()}</span></td></tr>
              ))}</tbody></table>
            ) : <p className="muted small">No request yet.</p>}
          </div>
        </div>
      </div>
      {confirmErase && (
        <ConfirmDialog title="Request the erasure of your data?" danger busy={busy} confirmLabel="Send the request" onCancel={() => setConfirmErase(false)} onConfirm={() => request("ERASURE")}
          message="The practice reviews the request. If it is accepted, your identifying details are removed, your medical data is anonymised and your account is closed. This cannot be undone." />
      )}
    </div>
  );
}

export function Profile() {
  useDocumentTitle("My profile");
  const toast = useToast();
  const file = useAsync(() => api.myPatientFile(), []);
  const [verifying, setVerifying] = useState(false);
  const [editing, setEditing] = useState(false);
  const p = file.data;
  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>My profile</h1><div className="sub">Your identity and contact details. Your name and date of birth are corrected by the practice.</div></div></div>
      {file.loading && <Loading />}
      {file.error && <ErrorBox error={file.error} onRetry={file.reload} />}
      {p && (
        <div className="grid cols-2">
          <div className="card">
            <div className="card-head"><h2>Personal information</h2><div className="spacer" />{!editing && <button className="btn secondary small" onClick={() => setEditing(true)}><Pencil size={14} /> Edit my contact details</button>}</div>
            <div className="pad" style={{ paddingTop: 4 }}>
              {editing ? (
                <ContactForm patient={p} onCancel={() => setEditing(false)} onSaved={(np) => { file.setData(np); setEditing(false); toast(np.phone !== p.phone && np.phone ? "Contact details saved. Verify your new phone number." : "Contact details saved."); }} />
              ) : (
                <dl className="kv">
                  <dt>Name</dt><dd>{p.firstName} {p.lastName}</dd>
                  <dt>Date of birth</dt><dd>{fmtDate(`${p.dateOfBirth}T12:00:00Z`)}</dd>
                  <dt>Email</dt><dd>{p.email}</dd>
                  <dt>Phone</dt><dd>{p.phone ?? "-"} {p.phone && (p.phoneVerified ? <span className="chip c-ok">verified</span> : <span className="chip c-warn">not verified</span>)}</dd>
                  <dt>Address</dt><dd>{p.address ?? "-"}</dd>
                  <dt>Emergency contact</dt><dd>{p.emergencyContact ?? "-"}</dd>
                  <dt>National ID</dt><dd>{p.nationalIdMasked ?? "-"} <span className="small muted">(stored encrypted)</span></dd>
                </dl>
              )}
            </div>
          </div>
          <div className="card pad form" style={{ alignSelf: "start" }}>
            <h2>Phone verification</h2>
            <p className="muted small">A verified number is needed for SMS reminders. The code is sent by SMS through Firebase; it is not a reminder.</p>
            {!p.phone ? <div className="alert warn">Add a phone number to your contact details first.</div>
              : p.phoneVerified ? <div className="alert ok"><ShieldCheck size={16} />Your phone number is verified.</div>
              : verifying ? <PhoneVerification phone={p.phone} onVerified={() => { toast("Phone number verified."); setVerifying(false); file.reload(); }} />
              : <button className="btn" onClick={() => setVerifying(true)}><Smartphone size={16} /> Verify {p.phone}</button>}
          </div>
        </div>
      )}
    </div>
  );
}

function ContactForm({ patient, onCancel, onSaved }: { patient: Patient; onCancel: () => void; onSaved: (p: Patient) => void }) {
  const [phone, setPhone] = useState(patient.phone ?? "");
  const [address, setAddress] = useState(patient.address ?? "");
  const [emergencyContact, setEmergency] = useState(patient.emergencyContact ?? "");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const phoneOk = !phone.trim() || isValidE164(toE164(phone));

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (!phoneOk) return;
    setBusy(true);
    setError(null);
    try {
      const { firstName, lastName, dateOfBirth, gender, email } = patient;
      onSaved(await api.updatePatient(patient.id, { firstName, lastName, dateOfBirth, gender, email, phone: phone.trim() || undefined, address: address.trim() || undefined, emergencyContact: emergencyContact.trim() || undefined }));
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Save failed.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={save} noValidate>
      {error && <div className="alert bad" role="alert">{error}</div>}
      <label className="field">Phone<span className="hint">International format, for example +216 20 123 456. Changing it requires a new verification.</span>
        <input type="tel" autoComplete="tel" value={phone} onChange={(e) => setPhone(e.target.value)} aria-invalid={!phoneOk} />
        {!phoneOk && <span className="error-text">This phone number is not valid.</span>}
      </label>
      <label className="field">Address<input autoComplete="street-address" value={address} onChange={(e) => setAddress(e.target.value)} /></label>
      <label className="field">Emergency contact<span className="hint">Name and phone number of a close person.</span><input value={emergencyContact} onChange={(e) => setEmergency(e.target.value)} /></label>
      <div className="row">
        <button className="btn" disabled={busy || !phoneOk}>{busy && <span className="spinner" />}Save</button>
        <button type="button" className="btn secondary" onClick={onCancel} disabled={busy}>Cancel</button>
      </div>
    </form>
  );
}
