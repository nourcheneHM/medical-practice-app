import { t } from "../../i18n";
import { useEffect, useRef, useState } from "react";
import { Pencil, Search, Stethoscope, UserPlus, UserRound } from "lucide-react";
import { usersApi } from "../../services/api/account";
import { doctorsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, KeyValue, Loading, Modal, PageHeader, Pager } from "../../components/ui";
import { SpecialtyField } from "../../components/SpecialtyField";
import { ROLE } from "../../i18n/labels";
import type { Role, User } from "../../types/domain";
import { fmtDate, isValidE164, nameProblem, toE164 } from "../../utils/format";

type StaffRole = Exclude<Role, "PATIENT">;
const STAFF: StaffRole[] = ["DOCTOR", "SECRETARY", "ADMIN"];

/** G-09: staff accounts (/users), separate role and enabled endpoints; doctor details through PUT /doctors/{id}. */
export function Users() {
  useDocumentTitle(t("Utilisateurs"));
  const { user: me } = useAuth();
  const toast = useToast();
  const [role, setRole] = useState<Role | "">("");
  const [enabled, setEnabled] = useState<"" | "true" | "false">("");
  const [q, setQ] = useState("");
  const list = usePaged((page) => usersApi.list({ role: role || undefined, enabled: enabled === "" ? undefined : enabled === "true", q: q.trim() || undefined, page, size: 20 }), [role, enabled, q]);
  const [creating, setCreating] = useState(false);
  const [editing, setEditing] = useState<{ user: User; focusDoctor: boolean } | null>(null);
  const [toggling, setToggling] = useState<User | null>(null);
  const [busy, setBusy] = useState(false);

  // OBS-29: choosing a role in the list only opens the confirmation; the select keeps showing the stored role until
  // the change is confirmed and saved, so « Annuler » leaves everything as it was.
  const [roleChange, setRoleChange] = useState<{ user: User; to: StaffRole } | null>(null);
  async function changeRole() {
    if (!roleChange) return;
    const { user: u, to: r } = roleChange;
    setBusy(true);
    try {
      await usersApi.setRole(u.id, r);
      toast(t("Rôle de {name} : {role}. Effectif à sa prochaine action.", { name: `${u.firstName} ${u.lastName}`, role: ROLE[r] }));
      setRoleChange(null);
      list.reload();
      if (r === "DOCTOR") setEditing({ user: { ...u, role: r }, focusDoctor: true });
    } catch (e) {
      toast(messageFor(e), true);
      setRoleChange(null);
      list.reload();
    } finally {
      setBusy(false);
    }
  }
  async function toggle() {
    if (!toggling) return;
    setBusy(true);
    try {
      await usersApi.setEnabled(toggling.id, !toggling.enabled);
      toast(toggling.enabled ? t("Compte désactivé : ses sessions sont fermées.") : t("Compte réactivé."));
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
      <PageHeader title={t("Utilisateurs")} sub={t("Comptes du personnel et des patients. Les comptes patients sont créés par l'inscription en ligne.")} actions={<button className="btn" onClick={() => setCreating(true)}><UserPlus size={16} /> {t("Nouveau membre du personnel")}</button>} />
      <div className="card">
        <div className="card-head">
          <div className="input-icon" style={{ flex: 1, maxWidth: 360 }}><Search size={15} /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder={t("Nom ou e-mail…")} aria-label={t("Rechercher")} /></div>
          <label className="field inline">{t("Rôle")}<select value={role} onChange={(e) => setRole(e.target.value as Role | "")}><option value="">{t("Tous")}</option>{(Object.keys(ROLE) as Role[]).map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select></label>
          <label className="field inline">{t("État")}<select value={enabled} onChange={(e) => setEnabled(e.target.value as "" | "true" | "false")}><option value="">{t("Tous")}</option><option value="true">{t("Actifs")}</option><option value="false">{t("Désactivés")}</option></select></label>
        </div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Nom")}</th><th>{t("E-mail")}</th><th>{t("Rôle")}</th><th>{t("État")}</th><th>{t("Créé le")}</th><th /></tr></thead>
              <tbody>
                {list.data.content.map((u) => (
                  <tr key={u.id}>
                    <td className="strong">{u.firstName} {u.lastName}{u.id === me?.id && <span className="small muted"> {t("(vous)")}</span>}</td>
                    <td className="muted">{u.email}</td>
                    <td>
                      {u.role === "PATIENT" || u.id === me?.id ? ROLE[u.role] : (
                        <select value={u.role} onChange={(e) => { const to = e.target.value as StaffRole; if (to !== u.role) setRoleChange({ user: u, to }); }}
                          aria-label={t("Rôle de {name}", { name: `${u.firstName} ${u.lastName}` })}>{STAFF.map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select>
                      )}
                    </td>
                    <td>
                      <div className="row" style={{ gap: 4 }}>
                        {u.enabled ? <span className="chip c-ok">{t("Actif")}</span> : <span className="chip c-grey">{t("Désactivé")}</span>}
                        {!u.emailVerified && <span className="chip c-warn">{t("E-mail non vérifié")}</span>}
                        {!u.passwordSet && <span className="chip c-blue">{t("Mot de passe à définir")}</span>}
                      </div>
                    </td>
                    <td>{fmtDate(u.createdAt)}</td>
                    <td className="cell-actions">
                      <button className="btn ghost small" onClick={() => setEditing({ user: u, focusDoctor: false })}
                        title={u.role === "DOCTOR" ? t("Compte et profil médecin (spécialité, durée des rendez-vous)") : t("Nom, prénom et téléphone du compte")}>
                        <Pencil size={14} /> {u.role === "DOCTOR" ? t("Modifier · profil médecin") : t("Modifier")}
                      </button>
                      {u.id !== me?.id && <button className="btn ghost small" onClick={() => setToggling(u)}>{u.enabled ? t("Désactiver") : t("Réactiver")}</button>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={t("Aucun compte.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {creating && <CreateStaff onClose={() => setCreating(false)} onCreated={(u) => { setCreating(false); list.reload(); if (u.role === "DOCTOR") setEditing({ user: u, focusDoctor: true }); }} />}
      {editing && <EditUser u={editing.user} focusDoctor={editing.focusDoctor} onClose={() => setEditing(null)} onChanged={list.reload} onSaved={() => { setEditing(null); list.reload(); }} />}
      {roleChange && (
        <ConfirmDialog title={t("Changer le rôle ?")} danger={roleChange.to === "ADMIN" || roleChange.user.role === "ADMIN"} busy={busy}
          confirmLabel={t("Passer en {role}", { role: ROLE[roleChange.to] })} cancelLabel={t("Annuler")} onCancel={() => setRoleChange(null)} onConfirm={changeRole}
          message={<RoleChangeSummary user={roleChange.user} to={roleChange.to} />} />
      )}
      {toggling && <ConfirmDialog title={toggling.enabled ? t("Désactiver ce compte ?") : t("Réactiver ce compte ?")} danger={toggling.enabled} busy={busy} confirmLabel={toggling.enabled ? t("Désactiver") : t("Réactiver")} onCancel={() => setToggling(null)} onConfirm={toggle}
        message={toggling.enabled ? t("{name} ne pourra plus se connecter et ses sessions sont fermées immédiatement.", { name: `${toggling.firstName} ${toggling.lastName}` }) : t("La personne pourra de nouveau se connecter (ses anciennes sessions restent fermées).")} />}
    </div>
  );
}

/** OBS-29: who, from which role to which role, and what the change does (rules of the backend and of Phase 1). */
export function RoleChangeSummary({ user, to }: { user: User; to: StaffRole }) {
  const effects: string[] = [t("Les nouveaux droits s'appliquent dès sa prochaine action ; ses sessions en cours restent ouvertes."),
    t("Le changement est enregistré dans le journal d'audit (qui, quand, quel compte).")];
  if (to === "DOCTOR") effects.push(t("Un profil médecin est créé s'il n'existe pas ; il s'ouvre ensuite pour régler spécialité et durée des rendez-vous."));
  if (user.role === "DOCTOR") effects.push(t("La personne perd l'accès aux dossiers médicaux et à l'agenda médecin. Ses rendez-vous et ses écrits restent enregistrés."));
  if (to === "ADMIN") effects.push(t("La personne pourra gérer les comptes, les rôles et les paramètres du cabinet (sans accès aux dossiers médicaux)."));
  if (user.role === "ADMIN") effects.push(t("La personne ne pourra plus gérer les comptes, les rôles ni les paramètres du cabinet."));
  if (to === "SECRETARY") effects.push(t("La personne gérera les rendez-vous, les dossiers administratifs et la facturation, sans accès au contenu médical."));
  return (
    <div className="stack" style={{ gap: 10 }} data-testid="role-change-summary">
      <div>
        <b>{user.firstName} {user.lastName}</b> <span className="muted">({user.email})</span>
      </div>
      <div className="role-change">
        <span className="chip c-grey">{ROLE[user.role]}</span>
        <span aria-hidden="true">→</span>
        <span className="sr-only">{t("devient")}</span>
        <span className="chip c-blue">{ROLE[to]}</span>
      </div>
      <ul className="list small" style={{ margin: 0 }}>{effects.map((e) => <li key={e}>{e}</li>)}</ul>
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
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email.trim())) found.email = t("Adresse e-mail invalide.");
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      const u = await usersApi.create({ ...f, email: f.email.trim(), firstName: f.firstName.trim(), lastName: f.lastName.trim() });
      toast(t("Compte créé. {name} reçoit un e-mail pour définir son mot de passe (lien valable 24 h).", { name: u.firstName }));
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
    <Modal title={t("Nouveau membre du personnel")} onClose={onClose} footer={<><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}{t("Créer le compte")}</button></>}>
      <div className="form">
        <div className="form-grid">
          <Field label={t("Prénom")} error={errors.firstName}><input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
          <Field label={t("Nom")} error={errors.lastName}><input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
        </div>
        <Field label={t("Adresse e-mail")} hint={t("Elle ne pourra plus être modifiée : vérifiez-la.")} error={errors.email}><input type="email" value={f.email} onChange={(e) => setF({ ...f, email: e.target.value })} /></Field>
        <Field label={t("Rôle")}><select value={f.role} onChange={(e) => setF({ ...f, role: e.target.value as StaffRole })}>{STAFF.map((r) => <option key={r} value={r}>{ROLE[r]}</option>)}</select></Field>
        {f.role === "DOCTOR" && <p className="small muted" style={{ margin: 0 }}>{t("Le profil médecin (spécialité, durée des rendez-vous) s'ouvre juste après la création ; il reste modifiable avec « Modifier · profil médecin ».")}</p>}
      </div>
    </Modal>
  );
}

/**
 * One edit screen per staff account (OBS-06, OBS-07): the account (names, account phone; e-mail and role shown) and,
 * for a doctor, a clearly titled « Profil médecin » section (specialty, appointment duration). Same two endpoints as
 * before (PATCH /users/{id}, PUT /doctors/{id}); only the part that changed is sent. The role is still changed from
 * the list (OBS-08 is not implemented here).
 */
export function EditUser({ u, focusDoctor = false, onClose, onSaved, onChanged }: { u: User; focusDoctor?: boolean; onClose: () => void; onSaved: () => void; onChanged?: () => void }) {
  const toast = useToast();
  const isDoctor = u.role === "DOCTOR";
  const [f, setF] = useState({ firstName: u.firstName, lastName: u.lastName, phone: u.phone ?? "" });
  const doctor = useAsync(() => (isDoctor ? doctorsApi.get(u.id) : Promise.resolve(null)), [u.id, isDoctor]);
  const [specialty, setSpecialty] = useState<string | null>(null);
  const [duration, setDuration] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const doctorRef = useRef<HTMLElement>(null);
  useEffect(() => {
    if (focusDoctor && doctor.data) doctorRef.current?.querySelector<HTMLInputElement>("input")?.focus();
  }, [focusDoctor, doctor.data]);

  const spec = specialty ?? doctor.data?.specialty ?? "";
  const dur = duration ?? doctor.data?.appointmentDurationMinutes ?? 30;
  const durationOk = dur >= 10 && dur <= 120 && dur % 5 === 0;
  const accountChanged = f.firstName !== u.firstName || f.lastName !== u.lastName || f.phone !== (u.phone ?? "");
  const doctorChanged = !!doctor.data && (spec !== (doctor.data.specialty ?? "") || dur !== doctor.data.appointmentDurationMinutes);

  async function save() {
    if (nameProblem(f.firstName) || nameProblem(f.lastName)) return setError(t("Nom ou prénom invalide."));
    if (f.phone.trim() && !isValidE164(toE164(f.phone))) return setError(t("Numéro invalide (format international)."));
    if (isDoctor && !durationOk) return setError(t("Durée d'un rendez-vous invalide."));
    if (!accountChanged && !doctorChanged) return onClose();
    setBusy(true);
    setError(null);
    let accountSaved = false;
    try {
      if (accountChanged) {
        await usersApi.update(u.id, { firstName: f.firstName.trim(), lastName: f.lastName.trim(), phone: f.phone.trim() ? toE164(f.phone) : null });
        accountSaved = true;
      }
      if (doctorChanged) await doctorsApi.update(u.id, { specialty: spec.trim() || null, appointmentDurationMinutes: dur });
      toast(accountChanged && doctorChanged ? t("Compte et profil médecin enregistrés.") : doctorChanged ? t("Profil médecin enregistré.") : t("Compte mis à jour."));
      onSaved();
    } catch (e) {
      // The account part may already be saved: the list is refreshed, the dialog stays open to retry the rest.
      setError(accountSaved ? t("Le compte est enregistré, mais pas le profil médecin : {error}", { error: messageFor(e) }) : messageFor(e));
      if (accountSaved) onChanged?.();
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={t("Modifier · {name}", { name: `${isDoctor ? "Dr " : ""}${u.firstName} ${u.lastName}` })} wide onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={save} disabled={busy || (isDoctor && !doctor.data)} data-testid="save-user">{busy && <span className="spinner" />}{t("Enregistrer")}</button></>
    }>
      <div className="form">
        {error && <div className="alert bad" role="alert">{error}</div>}
        <section className="edit-section" aria-labelledby="edit-account">
          <h3 id="edit-account"><UserRound size={16} /> {t("Compte")}</h3>
          <KeyValue items={[[t("Adresse e-mail"), <>{u.email} <span className="small muted">{t("(non modifiable)")}</span></>], [t("Rôle"), <>{ROLE[u.role]} <span className="small muted">{t("(se change dans la liste)")}</span></>]]} />
          <div className="form-grid">
            <Field label={t("Prénom")}><input value={f.firstName} onChange={(e) => setF({ ...f, firstName: e.target.value })} /></Field>
            <Field label={t("Nom")}><input value={f.lastName} onChange={(e) => setF({ ...f, lastName: e.target.value })} /></Field>
          </div>
          <Field label={t("Téléphone du compte")} hint={t("Vide = supprimer. Un numéro modifié n'est plus vérifié.")}><input type="tel" value={f.phone} onChange={(e) => setF({ ...f, phone: e.target.value })} /></Field>
        </section>
        {isDoctor && (
          <section className="edit-section" aria-labelledby="edit-doctor" ref={doctorRef}>
            <h3 id="edit-doctor"><Stethoscope size={16} /> {t("Profil médecin")}</h3>
            <p className="small muted" style={{ margin: 0 }}>{t("Affiché aux patients et utilisé par l'agenda : la durée définit la grille des créneaux de prise de rendez-vous.")}</p>
            {doctor.loading && <Loading />}
            {doctor.error && <ErrorBox error={doctor.error} />}
            {doctor.data && (
              <div className="form-grid">
                <SpecialtyField value={spec} onChange={setSpecialty} />
                <Field label={t("Durée d'un rendez-vous (minutes)")} hint={t("Entre 10 et 120, multiple de 5.")} error={durationOk ? undefined : t("Valeur invalide.")}>
                  <input type="number" min={10} max={120} step={5} value={dur} onChange={(e) => setDuration(Number(e.target.value))} />
                </Field>
              </div>
            )}
          </section>
        )}
      </div>
    </Modal>
  );
}
