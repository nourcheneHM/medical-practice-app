import { useState } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import { Search, UserPlus } from "lucide-react";
import { api, type PatientInput } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { Avatar, Empty, ErrorBox, Loading, Modal, PageHeader } from "../../components/ui";
import { age } from "../../utils/format";

export function Patients() {
  useDocumentTitle("Patients");
  const { user } = useAuth();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [q, setQ] = useState(params.get("q") ?? "");
  const [creating, setCreating] = useState(false);
  const list = useAsync(() => api.searchPatients(params.get("q") ?? ""), [params]);

  return (
    <div>
      <PageHeader title="Patients" sub={user?.role === "DOCTOR" ? "Your patients: those with at least one appointment with you." : "All patient files. Medical content is reserved to doctors."}
        actions={<button className="btn" onClick={() => setCreating(true)}><UserPlus size={16} /> New patient</button>} />
      <div className="card">
        <form className="card-head" role="search" onSubmit={(e) => { e.preventDefault(); setParams(q ? { q } : {}); }}>
          <div className="search" style={{ position: "relative", flex: 1, maxWidth: 420 }}>
            <Search size={16} style={{ position: "absolute", left: 11, top: 11, color: "var(--faint)" }} />
            <label className="sr-only" htmlFor="patient-q">Search by name or phone</label>
            <input id="patient-q" style={{ width: "100%", paddingLeft: 34 }} placeholder="Name or phone number" value={q} onChange={(e) => setQ(e.target.value)} />
          </div>
          <button className="btn secondary">Search</button>
          <span className="small muted right">{list.data ? `${list.data.length} patients` : ""}</span>
        </form>
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Patient</th><th>Age</th><th>Phone</th><th>Email</th><th>Account</th></tr></thead>
              <tbody>
                {list.data.map((p) => (
                  <tr key={p.id} className="clickable" onClick={() => navigate(`/app/patients/${p.id}`)}>
                    <td><div className="person"><Avatar first={p.firstName} last={p.lastName} /><b>{p.lastName.toUpperCase()} {p.firstName}</b></div></td>
                    <td>{age(p.dateOfBirth)}</td>
                    <td className="num">{p.phone}</td>
                    <td className="muted">{p.email}</td>
                    <td>{p.userId ? <span className="chip c-ok">Online</span> : <span className="chip c-grey">Desk only</span>}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text="No patient matches this search." />)}
      </div>
      {creating && <PatientForm onClose={() => setCreating(false)} onSaved={(id) => navigate(`/app/patients/${id}`)} />}
    </div>
  );
}

/** Create or edit the administrative file of a patient (identity and contact, no medical content). */
export function PatientForm({ initial, id, onClose, onSaved }: { initial?: PatientInput; id?: string; onClose: () => void; onSaved: (id: string) => void }) {
  const toast = useToast();
  const [f, setF] = useState<PatientInput>(initial ?? { firstName: "", lastName: "", dateOfBirth: "", gender: undefined, phone: "", email: "", address: "", emergencyContact: "" });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const set = (k: keyof PatientInput, v: string) => setF((x) => ({ ...x, [k]: v || undefined }));

  async function save() {
    const e: Record<string, string> = {};
    if (!f.firstName?.trim()) e.firstName = "Required.";
    if (!f.lastName?.trim()) e.lastName = "Required.";
    if (!f.dateOfBirth) e.dateOfBirth = "Required.";
    if (f.email && !/^\S+@\S+\.\S+$/.test(f.email)) e.email = "Invalid email.";
    setErrors(e);
    if (Object.keys(e).length) return;
    setBusy(true);
    try {
      const p = id ? await api.updatePatient(id, f) : await api.createPatient(f);
      toast(id ? "Patient file updated." : "Patient file created.");
      onSaved(p.id);
    } catch (err) {
      toast(err instanceof ApiError ? err.message : "Save failed.", true);
    } finally {
      setBusy(false);
    }
  }

  const input = (k: keyof PatientInput, label: string, type = "text") => (
    <label className="field">{label}
      <input type={type} value={(f[k] as string) ?? ""} onChange={(e) => set(k, e.target.value)} aria-invalid={!!errors[k]} />
      {errors[k] && <span className="error-text">{errors[k]}</span>}
    </label>
  );

  return (
    <Modal title={id ? "Edit patient file" : "New patient"} onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}Save</button></>
    }>
      <div className="form">
        <div className="form-grid">{input("firstName", "First name")}{input("lastName", "Last name")}</div>
        <div className="form-grid">
          {input("dateOfBirth", "Date of birth", "date")}
          <label className="field">Gender
            <select value={f.gender ?? ""} onChange={(e) => set("gender", e.target.value)}>
              <option value="">Not given</option><option value="FEMALE">Female</option><option value="MALE">Male</option><option value="OTHER">Other</option>
            </select>
          </label>
        </div>
        <div className="form-grid">{input("phone", "Phone", "tel")}{input("email", "Email", "email")}</div>
        {input("address", "Address")}
        {input("emergencyContact", "Emergency contact")}
        <p className="small muted">Data minimisation: collect only what the practice needs. The national ID is entered at the desk and stored encrypted.</p>
      </div>
    </Modal>
  );
}
