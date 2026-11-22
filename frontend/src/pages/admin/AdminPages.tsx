import { useEffect, useState } from "react";
import { KeyRound, Plus, ShieldAlert, Trash2, UserPlus } from "lucide-react";
import { api, type StaffInput } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { Avatar, ConfirmDialog, Empty, ErrorBox, Loading, Modal, PageHeader } from "../../components/ui";
import type { AuditAction, DataSubjectRequest, PracticeSettings, ReminderRule, Role, StaffAccount } from "../../types/domain";
import { fmtDate, fmtDateTime } from "../../utils/format";
import { t } from "../../i18n";

// ------------------------------------------------------------------ users and roles (FR-5.1, FR-5.5)
export function Users() {
  useDocumentTitle("Users & roles");
  const toast = useToast();
  const list = useAsync(() => api.listUsers(), []);
  const [creating, setCreating] = useState(false);
  const [confirm, setConfirm] = useState<{ user: StaffAccount; patch: { role?: Role; enabled?: boolean }; text: string } | null>(null);
  const [busy, setBusy] = useState(false);

  async function apply() {
    if (!confirm) return;
    setBusy(true);
    try {
      await api.updateUser(confirm.user.id, confirm.patch);
      toast("Account updated. A role change takes effect within 15 minutes.");
      setConfirm(null);
      list.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Update failed.", true);
      setConfirm(null);
    } finally {
      setBusy(false);
    }
  }

  return (
    <div>
      <PageHeader title="Users & roles" sub="Staff accounts. Patients create their own account. The last administrator cannot be disabled or demoted."
        actions={<button className="btn" onClick={() => setCreating(true)}><UserPlus size={16} /> New staff account</button>} />
      <div className="card">
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Name</th><th>Email</th><th>Role</th><th>State</th><th>Last login</th><th /></tr></thead>
              <tbody>
                {list.data.map((u) => {
                  const locked = !!u.lockedUntil && Date.parse(u.lockedUntil) > Date.now();
                  return (
                    <tr key={u.id}>
                      <td><div className="person"><Avatar first={u.firstName} last={u.lastName} /><b>{u.firstName} {u.lastName}</b></div></td>
                      <td className="muted">{u.email}</td>
                      <td>
                        <select value={u.role} aria-label={`Role of ${u.firstName} ${u.lastName}`} onChange={(e) => setConfirm({ user: u, patch: { role: e.target.value as Role }, text: `Change the role of ${u.firstName} ${u.lastName} to ${t(`role.${e.target.value as Role}`)}? Only doctors can access medical content.` })}>
                          {(["DOCTOR", "SECRETARY", "ADMIN"] as Role[]).map((r) => <option key={r} value={r}>{t(`role.${r}`)}</option>)}
                        </select>
                      </td>
                      <td>{!u.enabled ? <span className="chip c-grey">Disabled</span> : locked ? <span className="chip c-bad">Locked</span> : !u.emailVerified ? <span className="chip c-blue">Unverified</span> : <span className="chip c-ok">Active</span>}</td>
                      <td>{u.lastLoginAt ? fmtDateTime(u.lastLoginAt) : "-"}</td>
                      <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                        {locked && <button className="btn ghost small" onClick={async () => { await api.unlockUser(u.id); toast("Account unlocked."); list.reload(); }}><KeyRound size={14} /> Unlock</button>}
                        <button className="btn ghost small" style={u.enabled ? { color: "var(--bad)" } : undefined}
                          onClick={() => setConfirm({ user: u, patch: { enabled: !u.enabled }, text: u.enabled ? `Disable the account of ${u.firstName} ${u.lastName}? They can no longer log in; their history stays complete.` : `Re-enable the account of ${u.firstName} ${u.lastName}?` })}>
                          {u.enabled ? "Disable" : "Enable"}
                        </button>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}
      </div>
      {creating && <NewStaff onClose={() => setCreating(false)} onCreated={() => { setCreating(false); list.reload(); }} />}
      {confirm && <ConfirmDialog title="Confirm the change" message={confirm.text} confirmLabel="Confirm" danger={confirm.patch.enabled === false} busy={busy} onConfirm={apply} onCancel={() => setConfirm(null)} />}
    </div>
  );
}

function NewStaff({ onClose, onCreated }: { onClose: () => void; onCreated: () => void }) {
  const toast = useToast();
  const [f, setF] = useState<StaffInput>({ firstName: "", lastName: "", email: "", phone: "", role: "SECRETARY", specialty: "" });
  const [busy, setBusy] = useState(false);
  async function save() {
    setBusy(true);
    try {
      await api.createUser(f);
      toast(`Account created. ${f.firstName} chooses their password with "Forgot your password".`);
      onCreated();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Creation failed.", true);
    } finally {
      setBusy(false);
    }
  }
  const valid = f.firstName.trim() && f.lastName.trim() && /^\S+@\S+\.\S+$/.test(f.email);
  return (
    <Modal title="New staff account" onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" onClick={save} disabled={!valid || busy}>Create</button></>}>
      <div className="form">
        <div className="form-grid">
          <label className="field">First name<input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></label>
          <label className="field">Last name<input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></label>
        </div>
        <label className="field">Email<input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></label>
        <div className="form-grid">
          <label className="field">Phone<input type="tel" value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} /></label>
          <label className="field">Role<select value={f.role} onChange={(e) => setF({ ...f, role: e.target.value as StaffInput["role"] })}><option value="DOCTOR">Doctor</option><option value="SECRETARY">Secretary</option><option value="ADMIN">Administrator</option></select></label>
        </div>
        {f.role === "DOCTOR" && <label className="field">Specialty<input value={f.specialty} onChange={(e) => setF({ ...f, specialty: e.target.value })} placeholder="General practitioner" /></label>}
        <p className="small muted">No password is set here. Never send a password by email or chat.</p>
      </div>
    </Modal>
  );
}

// ------------------------------------------------------------------ audit log (FR-5.4, NFR-5)
const ACTIONS: AuditAction[] = ["READ", "CREATE", "UPDATE", "DELETE", "EXPORT", "LOGIN", "LOGIN_FAILED", "ACCESS_DENIED", "ANALYTICS_QUERY"];

export function AuditLog() {
  useDocumentTitle("Audit log");
  const [action, setAction] = useState("");
  const [actor, setActor] = useState("");
  const [applied, setApplied] = useState({ action: "", actor: "" });
  const list = useAsync(() => api.auditLog({ ...applied, limit: 300 }), [applied]);
  return (
    <div>
      <PageHeader title="Audit log" sub="Append-only: nobody can edit or delete an entry. It records who did what and when, never medical content." />
      <div className="card">
        <form className="card-head" onSubmit={(e) => { e.preventDefault(); setApplied({ action, actor }); }}>
          <label className="field" style={{ flexDirection: "row", alignItems: "center" }}>Action
            <select value={action} onChange={(e) => setAction(e.target.value)}><option value="">All</option>{ACTIONS.map((a) => <option key={a} value={a}>{a}</option>)}</select>
          </label>
          <input placeholder="Person" value={actor} onChange={(e) => setActor(e.target.value)} aria-label="Filter by person" />
          <button className="btn secondary">Filter</button>
          <span className="small muted right">{list.data?.length ?? 0} entries</span>
        </form>
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>When</th><th>Who</th><th>Action</th><th>Target</th><th>Result</th><th>Context</th></tr></thead>
              <tbody>
                {list.data.map((e) => (
                  <tr key={e.id}>
                    <td className="num">{fmtDateTime(e.occurredAt)}</td>
                    <td>{e.actorName ?? <span className="muted">anonymous</span>}<div className="small muted">{e.actorRole ? t(`role.${e.actorRole}`) : ""}</div></td>
                    <td><span className={`chip ${e.action === "ACCESS_DENIED" || e.action === "LOGIN_FAILED" ? "c-bad" : e.action === "READ" ? "c-blue" : "c-grey"}`}>{e.action}</span></td>
                    <td>{e.entityType}{e.patientId && <div className="small muted">patient {e.patientId}</div>}</td>
                    <td>{e.success ? "ok" : <span style={{ color: "var(--bad)" }}>refused</span>}</td>
                    <td className="small muted">{e.details ? Object.entries(e.details).map(([k, v]) => `${k}: ${v}`).join(" · ") : ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty />)}
      </div>
    </div>
  );
}

// ------------------------------------------------------------------ privacy requests (FR-2.8)
export function PrivacyRequests() {
  useDocumentTitle("Privacy requests");
  const toast = useToast();
  const list = useAsync(() => api.listRequests(), []);
  const [confirm, setConfirm] = useState<{ r: DataSubjectRequest; outcome: "COMPLETED" | "REJECTED" } | null>(null);
  async function handle() {
    if (!confirm) return;
    try {
      await api.handleRequest(confirm.r.id, confirm.outcome);
      toast(confirm.outcome === "COMPLETED" ? "Request completed and recorded." : "Request rejected. Tell the patient why.");
      setConfirm(null);
      list.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Failed.", true);
    }
  }
  return (
    <div>
      <PageHeader title="Privacy requests" sub="GDPR export and erasure requests. Check the identity of the person before processing." />
      <div className="card">
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} /></div>}
        {list.data && (list.data.length ? (
          <div className="table-wrap"><table className="table"><thead><tr><th>Requested</th><th>Patient</th><th>Type</th><th>Status</th><th /></tr></thead><tbody>
            {list.data.map((r) => (
              <tr key={r.id}>
                <td>{fmtDate(r.requestedAt)}</td><td>{r.patientName}</td><td>{r.type === "EXPORT" ? "Data export" : "Erasure"}</td>
                <td><span className={`chip ${r.status === "PENDING" ? "c-blue" : r.status === "COMPLETED" ? "c-ok" : "c-grey"}`}>{r.status.toLowerCase()}</span>{r.completedAt && <div className="small muted">{fmtDate(r.completedAt)}</div>}</td>
                <td style={{ textAlign: "right" }}>{r.status === "PENDING" && (<>
                  <button className="btn ghost small" onClick={() => setConfirm({ r, outcome: "COMPLETED" })}>Complete</button>
                  <button className="btn ghost small" style={{ color: "var(--bad)" }} onClick={() => setConfirm({ r, outcome: "REJECTED" })}>Reject</button></>)}
                </td>
              </tr>
            ))}
          </tbody></table></div>
        ) : <Empty text="No request." />)}
      </div>
      {confirm && (
        <ConfirmDialog title={confirm.outcome === "COMPLETED" ? `Complete the ${confirm.r.type === "EXPORT" ? "export" : "erasure"}?` : "Reject the request?"} confirmLabel={confirm.outcome === "COMPLETED" ? "Complete" : "Reject"}
          danger={confirm.r.type === "ERASURE" && confirm.outcome === "COMPLETED"} onCancel={() => setConfirm(null)} onConfirm={handle}
          message={confirm.r.type === "ERASURE" && confirm.outcome === "COMPLETED" ? "Identifying details are removed and medical data anonymised. Invoices are kept for the legal period. This cannot be undone." : "The outcome is recorded with the date and your name."} />
      )}
    </div>
  );
}

// ------------------------------------------------------------------ practice settings and reminder rules
export function SettingsPage() {
  useDocumentTitle("Practice settings");
  const toast = useToast();
  const { user } = useAuth();
  const settings = useAsync(() => api.getSettings(), []);
  const rules = useAsync(() => api.getReminderRules(), []);
  const [s, setS] = useState<PracticeSettings | null>(null);
  const [r, setR] = useState<Omit<ReminderRule, "id">[]>([]);
  useEffect(() => { if (settings.data) setS(settings.data); }, [settings.data]);
  useEffect(() => { if (rules.data) setR(rules.data.map(({ offsetMinutes, channel, active }) => ({ offsetMinutes, channel, active }))); }, [rules.data]);

  async function saveSettings() {
    if (!s) return;
    try {
      await api.saveSettings(s);
      toast("Settings saved. New values apply to new actions.");
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Save failed.", true);
    }
  }
  async function saveRules() {
    try {
      await api.saveReminderRules(r);
      toast("Reminder rules saved. They apply to reminders not created yet.");
      rules.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Save failed.", true);
    }
  }
  if (!s) return settings.error ? <ErrorBox error={settings.error} /> : <Loading />;
  const num = (k: keyof PracticeSettings, label: string, hint: string, min: number) => (
    <label className="field">{label}<span className="hint">{hint}</span><input type="number" min={min} value={s[k] as number} onChange={(e) => setS({ ...s, [k]: Number(e.target.value) })} /></label>
  );

  return (
    <div>
      <PageHeader title="Practice settings" sub={`Only the administrator can change them (${user?.firstName}). Every change is recorded in the audit log.`} />
      <div className="grid cols-2" style={{ alignItems: "start" }}>
        <div className="card pad form">
          <h2>General</h2>
          <label className="field">Practice name<span className="hint">Shown in the application and in every email and SMS.</span><input value={s.practiceName} onChange={(e) => setS({ ...s, practiceName: e.target.value })} /></label>
          <label className="field">Time zone<input value={s.timezone} disabled /></label>
          {num("cancellationDeadlineHours", "Cancellation deadline (hours)", "Patients can cancel or reschedule online until this many hours before. 0 = until the start.", 0)}
          {num("retentionYears", "Data retention (years)", "Confirm the legal period before changing it.", 1)}
          {num("sessionTimeoutMinutes", "Session timeout (minutes)", "Security setting for inactive sessions.", 1)}
          <button className="btn" onClick={saveSettings} style={{ alignSelf: "flex-start" }}>Save settings</button>
        </div>
        <div className="card pad form">
          <h2>Reminder rules</h2>
          <p className="muted small">When reminders are sent before a confirmed appointment. One rule per delay and channel.</p>
          {r.map((rule, i) => (
            <div className="row" key={i} style={{ alignItems: "flex-end" }}>
              <label className="field">Hours before<input type="number" min={1} value={rule.offsetMinutes / 60} onChange={(e) => setR(r.map((x, k) => (k === i ? { ...x, offsetMinutes: Math.round(Number(e.target.value) * 60) } : x)))} /></label>
              <label className="field">Channel<select value={rule.channel} onChange={(e) => setR(r.map((x, k) => (k === i ? { ...x, channel: e.target.value as "EMAIL" | "SMS" } : x)))}><option value="EMAIL">Email</option><option value="SMS">SMS</option></select></label>
              <label className="check" style={{ alignItems: "center" }}><input type="checkbox" checked={rule.active} onChange={(e) => setR(r.map((x, k) => (k === i ? { ...x, active: e.target.checked } : x)))} /> Active</label>
              <button className="iconbtn" aria-label="Remove rule" onClick={() => setR(r.filter((_, k) => k !== i))}><Trash2 size={15} /></button>
            </div>
          ))}
          <div className="row">
            <button className="btn ghost small" onClick={() => setR([...r, { offsetMinutes: 2880, channel: "EMAIL", active: true }])}><Plus size={14} /> Add a rule</button>
            <button className="btn" onClick={saveRules}>Save rules</button>
          </div>
          <div className="alert info small"><ShieldAlert size={15} /><div>Messages are fixed templates without medical details.</div></div>
        </div>
      </div>
    </div>
  );
}
