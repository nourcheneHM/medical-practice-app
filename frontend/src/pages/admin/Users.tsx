import { useState } from "react";
import { Search, Stethoscope, UserPlus } from "lucide-react";
import { usersApi } from "../../services/api/account";
import { doctorsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, Loading, Modal, PageHeader, Pager } from "../../components/ui";
import { ROLE } from "../../i18n/labels";
import type { Role, User } from "../../types/domain";
import { fmtDate, isValidE164, nameProblem, toE164 } from "../../utils/format";

type StaffRole = Exclude<Role, "PATIENT">;
const STAFF: StaffRole[] = ["DOCTOR", "SECRETARY", "ADMIN"];

/** G-09: staff accounts (/users), separate role and enabled endpoints; doctor details through PUT /doctors/{id}. */
export function Users() {
  useDocumentTitle("Utilisateurs");
  const { user: me } = useAuth();
  const toast = useToast();
  const [role, setRole] = useState<Role | "">("");
  const [enabled, setEnabled] = useState<"" | "true" | "false">("");
  const [q, setQ] = useState("");
  const list = usePaged((page) => usersApi.list({ role: role || undefined, enabled: enabled === "" ? undefined : enabled === "true", q: q.trim() || undefined, page, size: 20 }), [role, enabled, q]);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<User | null>(null);
  const [doctor, setDoctor] = useState<User | null>(null);
  const [toggling, setToggling] = useState<User | null>(null);
  const [busy, setBusy] = useState(false);

  async function changeRole(u: User, r: StaffRole) {
    try {
      await usersApi.setRole(u.id, r);
      toast(`Rôle de ${u.firstName} ${u.lastName} : ${ROLE[r]}. Effectif à sa prochaine action.`);
      list.reload();
      if (r === "DOCTOR") setDoctor({ ...u, role: r });
    } catch (e) {
      toast(messageFor(e), true);
      list.reload();
    }
  }
  async function toggle() {
    if (!toggling) return;
    setBusy(true);
    try {
      await usersApi.setEnabled(toggling.id, !toggling.enabled);
      toast(toggling.enabled ? "Compte désactivé : ses sessions sont fermées." : "Compte réactivé.");
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setToggling(null);
    }
  }

  return (
    <div>
      <PageHeader title="Utilisateurs" sub="Comptes du personnel et des patients. Les comptes patients sont créés par l'inscription en ligne." actions={<button className="btn" onClick={() => setCreating(true)}><UserPlus size={16} /> Nouveau membre du personnel</button>} />
      <div className="card">
        <div className="card-head">
          <div className="input-icon" style={{ flex: 1, maxWidth: 360 }}><Search size={15} /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Nom ou e-mail…" aria-label="Rechercher" /></div>
          <label className="field inline">Rôle<select value={role} onChange={(e) => setRole(e.target.value as Role | "")}><option value="">Tous</option>{(Object.keys(ROLE) as Role[]).map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select></label>
          <label className="field inline">État<select value={enabled} onChange={(e) => setEnabled(e.target.value as "" | "true" | "false")}><option value="">Tous</option><option value="true">Actifs</option><option value="false">Désactivés</option></select></label>
        </div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Nom</th><th>E-mail</th><th>Rôle</th><th>État</th><th>Créé le</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((u) => (
                  <tr key={u.id}>
                    <td className="strong">{u.firstName} {u.lastName}{u.id === me?.id && <span className="small muted"> (vous)</span>}</td>
                    <td className="muted">{u.email}</td>
                    <td>
                      {u.role === "PATIENT" || u.id === me?.id ? ROLE[u.role] : (
                        <select value={u.role} onChange={(e) => changeRole(u, e.target.value as StaffRole)} aria-label="Rôle">{STAFF.map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select>
                      )}
                    </td>
                    <td>
                      <div className="row" style={{ gap: 4 }}>
                        {u.enabled ? <span className="chip c-ok">Actif</span> : <span className="chip c-grey">Désactivé</span>}
                        {!u.emailVerified && <span className="chip c-warn">E-mail non vérifié</span>}
                        {!u.passwordSet && <span className="chip c-blue">Mot de passe à définir</span>}
                      </div>
                    </td>
                    <td>{fmtDate(u.createdAt)}</td>
                    <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                      {u.role === "DOCTOR" && <button className="btn ghost small" onClick={() => setDoctor(u)}><Stethoscope size={14} /> Médecin</button>}
                      <button className="btn ghost small" onClick={() => setEditing(u)}>Modifier</button>
                      {u.id !== me?.id && <button className="btn ghost small" onClick={() => setToggling(u)}>{u.enabled ? "Désactiver" : "Réactiver"}</button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text="Aucun compte." />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {creating && <CreateStaff onClose={() => setCreating(false)} onCreated={(u) => { setCreating(false); list.reload(); if (u.role === "DOCTOR") setDoctor(u); }} />}
      {editing && <EditUser u={editing} onClose={() => setEditing(null)} onSaved={() => { setEditing(null); list.reload(); }} />}
      {doctor && <DoctorForm u={doctor} onClose={() => setDoctor(null)} />}
      {toggling && <ConfirmDialog title={toggling.enabled ? "Désactiver ce compte ?" : "Réactiver ce compte ?"} danger={toggling.enabled} busy={busy} confirmLabel={toggling.enabled ? "Désactiver" : "Réactiver"} onCancel={() => setToggling(null)} onConfirm={toggle}
        message={toggling.enabled ? `${toggling.firstName} ${toggling.lastName} ne pourra plus se connecter et ses sessions sont fermées immédiatement.` : "La personne pourra de nouveau se connecter (ses anciennes sessions restent fermées)."} />}
    </div>
  );
}

function CreateStaff({ onClose, onCreated }: { onClose: () => void; onCreated: (u: User) => void }) {
  const toast = useToast();
  const [f, setF] = useState({ firstName: "", lastName: "", email: "", role: "SECRETARY" as StaffRole });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  async function save() {
    const found: Record<string, string> = {};
    const fn = nameProblem(f.firstName), ln = nameProblem(f.lastName);
    if (fn) found.firstName = fn;
    if (ln) found.lastName = ln;
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email.trim())) found.email = "Adresse e-mail invalide.";
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      const u = await usersApi.create({ ...f, email: f.email.trim(), firstName: f.firstName.trim(), lastName: f.lastName.trim() });
      toast(`Compte créé. ${u.firstName} reçoit un e-mail pour définir son mot de passe (lien valable 24 h).`);
      onCreated(u);
    } catch (e) {
      if (e instanceof ApiError && e.code === "EMAIL_ALREADY_EXISTS") setErrors({ email: messageFor(e) });
      else if (e instanceof ApiError && Object.keys(e.fieldErrors).length) setErrors(e.fieldErrors);
      else toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title="Nouveau membre du personnel" onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}Créer le compte</button></>}>
      <div className="form">
        <div className="form-grid">
          <Field label="Prénom" error={errors.firstName}><input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
          <Field label="Nom" error={errors.lastName}><input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        </div>
        <Field label="Adresse e-mail" hint="Elle ne pourra plus être modifiée : vérifiez-la." error={errors.email}><input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
        <Field label="Rôle"><select value={f.role} onChange={(e) => setF({ ...f, role: e.target.value as StaffRole })}>{STAFF.map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select></Field>
        {f.role === "DOCTOR" && <p className="small muted" style={{ margin: 0 }}>La spécialité et la durée des rendez-vous se règlent juste après la création.</p>}
      </div>
    </Modal>
  );
}

function EditUser({ u, onClose, onSaved }: { u: User; onClose: () => void; onSaved: () => void }) {
  const toast = useToast();
  const [f, setF] = useState({ firstName: u.firstName, lastName: u.lastName, phone: u.phone ?? "" });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  async function save() {
    if (nameProblem(f.firstName) || nameProblem(f.lastName)) return setError("Nom ou prénom invalide.");
    if (f.phone.trim() && !isValidE164(toE164(f.phone))) return setError("Numéro invalide (format international).");
    setBusy(true);
    try {
      await usersApi.update(u.id, { firstName: f.firstName.trim(), lastName: f.lastName.trim(), phone: f.phone.trim() ? toE164(f.phone) : null });
      toast("Compte mis à jour.");
      onSaved();
    } catch (e) {
      setError(messageFor(e));
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={`Modifier ${u.email}`} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Annuler</button><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}Enregistrer</button></>}>
      <div className="form">
        {error && <div className="alert bad">{error}</div>}
        <div className="form-grid">
          <Field label="Prénom"><input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
          <Field label="Nom"><input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        </div>
        <Field label="Téléphone du compte" hint="Vide = supprimer. Un numéro modifié n'est plus vérifié."><input type="tel" value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} /></Field>
      </div>
    </Modal>
  );
}

/** PUT /doctors/{id}: specialty and appointment duration (10–120 min, multiple of 5). */
function DoctorForm({ u, onClose }: { u: User; onClose: () => void }) {
  const toast = useToast();
  const doctor = useAsync(() => doctorsApi.get(u.id), [u.id]);
  const [specialty, setSpecialty] = useState<string | null>(null);
  const [duration, setDuration] = useState<number | null>(null);
  const [busy, setBusy] = useState(false);
  const spec = specialty ?? doctor.data?.specialty ?? "";
  const dur = duration ?? doctor.data?.appointmentDurationMinutes ?? 30;
  const durationOk = dur >= 10 && dur <= 120 && dur % 5 === 0;
  async function save() {
    setBusy(true);
    try {
      await doctorsApi.update(u.id, { specialty: spec.trim() || null, appointmentDurationMinutes: dur });
      toast("Profil médecin enregistré.");
      onClose();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal title={`Médecin · Dr ${u.firstName} ${u.lastName}`} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>Fermer</button><button className="btn" onClick={save} disabled={busy || !durationOk || !doctor.data}>{busy && <span className="spinner" />}Enregistrer</button></>}>
      {doctor.loading && <Loading />}
      {doctor.error && <ErrorBox error={doctor.error} />}
      {doctor.data && (
        <div className="form">
          <Field label="Spécialité"><input maxLength={100} value={spec} onChange={(e) => setSpecialty(e.target.value)} placeholder="Médecine générale" /></Field>
          <Field label="Durée d'un rendez-vous (minutes)" hint="Entre 10 et 120, multiple de 5. Elle définit la grille des créneaux." error={durationOk ? undefined : "Valeur invalide."}>
            <input type="number" min={10} max={120} step={5} value={dur} onChange={(e) => setDuration(Number(e.target.value))} />
          </Field>
        </div>
      )}
    </Modal>
  );
}
