import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { KeyRound, Pencil, ShieldCheck, Smartphone, Stethoscope } from "lucide-react";
import { meApi } from "../../services/api/account";
import { doctorsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { replaceToken, updateUser } from "../../services/session";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { ErrorBox, Field, KeyValue, Loading, PageHeader } from "../../components/ui";
import { SpecialtyField } from "../../components/SpecialtyField";
import { PhoneVerification } from "../../components/PhoneVerification";
import { LogoutAction, PasswordField, PasswordMatch, PasswordRules } from "../../components/forms";
import { PhoneNumbersHelp } from "../../components/PhoneNumbers";
import { ROLE } from "../../i18n/labels";
import { fmtDate, isValidE164, nameProblem, passwordProblem, toE164 } from "../../utils/format";
import type { User } from "../../types/domain";

/** Account screen of every role (G-07, G-08): identity, account phone with its Firebase verification, password. */
export function Account() {
  useDocumentTitle("Mon compte");
  const { user, refresh } = useAuth();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [verifying, setVerifying] = useState(false);
  if (!user) return null;
  const portal = user.role === "PATIENT";

  return (
    <div className={portal ? "pub-main" : undefined}>
      <PageHeader title="Mon compte" sub={portal
        ? <>Votre <b>compte de connexion</b> : identité, téléphone du compte (vérifié par SMS) et mot de passe. Les coordonnées de votre dossier patient se modifient dans <Link to="/patient/profile">Mes coordonnées</Link>.</>
        : "Votre identité de connexion, le téléphone de votre compte et votre mot de passe."} />
      <div className="grid cols-2" style={{ alignItems: "start" }}>
        <div className="card">
          <div className="card-head"><h2>Identité</h2><div className="spacer" />{!editing && <button className="btn secondary small" onClick={() => setEditing(true)}><Pencil size={14} /> Modifier</button>}</div>
          <div className="pad" style={{ paddingTop: 4 }}>
            {editing ? (
              <ProfileForm user={user} portal={portal} onCancel={() => setEditing(false)} onSaved={(u) => { updateUser(u); setEditing(false); toast(u.phone !== user.phone && u.phone ? "Enregistré. Vérifiez votre nouveau numéro." : "Enregistré."); }} />
            ) : (
              <KeyValue items={[
                ["Nom", `${user.firstName} ${user.lastName}`],
                ["Adresse e-mail", user.email],
                ["Rôle", ROLE[user.role]],
                ["Téléphone du compte", user.phone ? <>{user.phone} {user.phoneVerified ? <span className="chip c-ok">vérifié</span> : <span className="chip c-warn">non vérifié</span>}</> : "-"],
                ["Compte créé le", fmtDate(user.createdAt)],
              ]} />
            )}
          </div>
        </div>
        <div className="stack">
          <div className="card pad form">
            <h2><Smartphone size={17} /> Téléphone du compte (vérifié par SMS)</h2>
            <p className="muted small" style={{ margin: 0 }}>Facultatif. Ce numéro identifie votre compte ; il est distinct du téléphone de contact enregistré par le cabinet{portal ? <> (« <Link to="/patient/profile">Mes coordonnées</Link> »)</> : ""}.</p>
            {!user.phone ? <div className="alert info">Ajoutez d'abord un numéro avec « Modifier ».</div>
              : user.phoneVerified ? <div className="alert ok"><ShieldCheck size={16} />Ce numéro est vérifié.</div>
              : verifying ? <PhoneVerification phone={user.phone} onVerified={async () => { setVerifying(false); await refresh(); toast("Numéro vérifié."); }} />
              : <button className="btn" onClick={() => setVerifying(true)}><Smartphone size={16} /> Vérifier {user.phone}</button>}
          </div>
          {user.role === "DOCTOR" && <OwnSpecialty />}
          <ChangePassword />
          {portal && <PhoneNumbersHelp here="account" />}
        </div>
      </div>
    </div>
  );
}

function ProfileForm({ user, portal, onCancel, onSaved }: { user: User; portal: boolean; onCancel: () => void; onSaved: (u: User) => void }) {
  const [firstName, setFirst] = useState(user.firstName);
  const [lastName, setLast] = useState(user.lastName);
  const [phone, setPhone] = useState(user.phone ?? "");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    const found: Record<string, string> = {};
    const fn = nameProblem(firstName), ln = nameProblem(lastName);
    if (fn) found.firstName = fn;
    if (ln) found.lastName = ln;
    if (phone.trim() && !isValidE164(toE164(phone))) found.phone = "Numéro invalide (format international, ex. +216 20 123 456).";
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    setError(null);
    try {
      onSaved(await meApi.update({ firstName: firstName.trim(), lastName: lastName.trim(), phone: phone.trim() ? toE164(phone) : null }));
    } catch (err) {
      if (err instanceof ApiError) setErrors(err.fieldErrors);
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={save} noValidate>
      {error && <div className="alert bad" role="alert">{error}</div>}
      <div className="form-grid">
        <Field label="Prénom" error={errors.firstName}><input value={firstName} onChange={(e) => setFirst(e.target.value)} autoComplete="given-name" /></Field>
        <Field label="Nom" error={errors.lastName}><input value={lastName} onChange={(e) => setLast(e.target.value)} autoComplete="family-name" /></Field>
      </div>
      <Field label="Téléphone du compte" error={errors.phone}
        hint={portal ? "Vide = supprimer le numéro. Un nouveau numéro devra être vérifié par SMS. Ce n'est pas le téléphone de contact de votre dossier patient (« Mes coordonnées »)." : "Vide = supprimer le numéro. Un nouveau numéro devra être vérifié."}>
        <input type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+216 20 123 456" autoComplete="tel" />
      </Field>
      <p className="small muted" style={{ margin: 0 }}>L'adresse e-mail ne peut pas être modifiée.</p>
      <div className="row">
        <button className="btn" disabled={busy}>{busy && <span className="spinner" />}Enregistrer</button>
        <button type="button" className="btn secondary" onClick={onCancel} disabled={busy}>Annuler</button>
      </div>
    </form>
  );
}

/**
 * OBS-05 (approved C1): a doctor edits their own specialty (PUT /doctors/me, existing endpoint). The appointment duration
 * is shown but stays an administrator setting.
 */
function OwnSpecialty() {
  const toast = useToast();
  const me = useAsync(() => doctorsApi.me(), []);
  const [specialty, setSpecialty] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const value = specialty ?? me.data?.specialty ?? "";
  const changed = !!me.data && value.trim() !== (me.data.specialty ?? "");
  async function save(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      me.setData(await doctorsApi.updateMe(value.trim() || null));
      setSpecialty(null);
      toast("Spécialité enregistrée.");
    } catch (err) {
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }
  return (
    <form className="card pad form" onSubmit={save} aria-labelledby="own-specialty">
      <h2 id="own-specialty"><Stethoscope size={17} /> Ma spécialité</h2>
      {me.loading && <Loading />}
      {me.error && <ErrorBox error={me.error} onRetry={me.reload} />}
      {me.data && (
        <>
          {error && <div className="alert bad" role="alert">{error}</div>}
          <SpecialtyField value={value} onChange={setSpecialty} />
          <p className="small muted" style={{ margin: 0 }}>Affichée aux patients lors de la prise de rendez-vous. Durée d'un rendez-vous : {me.data.appointmentDurationMinutes} min (réglée par l'administrateur).</p>
          <button className="btn" style={{ alignSelf: "flex-start" }} disabled={busy || !changed} data-testid="save-specialty">{busy && <span className="spinner" />}Enregistrer</button>
        </>
      )}
    </form>
  );
}

/** PUT /users/me/password answers a NEW token, stored at once; 400 INVALID_CURRENT_PASSWORD keeps the user logged in. */
export function ChangePassword({ forced = false }: { forced?: boolean }) {
  const toast = useToast();
  const navigate = useNavigate();
  const { user, refresh } = useAuth();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [busy, setBusy] = useState(false);
  const [changed, setChanged] = useState(false);
  // the forced screen stays forced for its success panel, even after refresh() cleared mustChangePassword
  const [wasForced] = useState(forced);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const found: Record<string, string> = {};
    const p = passwordProblem(next);
    if (p) found.newPassword = p;
    else if (next !== confirm) found.confirm = "Les deux mots de passe sont différents.";
    else if (next === current) found.newPassword = "Le nouveau mot de passe doit être différent de l'actuel.";
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      const r = await meApi.changePassword(current, next);
      replaceToken(r.accessToken, r.expiresAt);
      await refresh();
      setCurrent(""); setNext(""); setConfirm("");
      setErrors({});
      setChanged(true);   // OBS-14: a clear success panel; the session behaviour is OBS-15's, unchanged
    } catch (err) {
      if (err instanceof ApiError && err.code === "INVALID_CURRENT_PASSWORD") setErrors({ currentPassword: messageFor(err) });
      else if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setErrors(err.fieldErrors);
      else toast(messageFor(err), true);
    } finally {
      setBusy(false);
    }
  }

  if (changed) {
    return (
      <div className="card pad form" data-testid="password-changed">
        <h2><KeyRound size={17} /> Mot de passe changé</h2>
        <div className="alert ok" role="status">
          <ShieldCheck size={16} />
          <div>Votre mot de passe a été changé. Vos autres sessions ont été fermées ; celle-ci reste ouverte. Utilisez le nouveau mot de passe à votre prochaine connexion.</div>
        </div>
        {wasForced && user
          ? <button className="btn" style={{ alignSelf: "flex-start" }} onClick={() => navigate(homeFor(user.role), { replace: true })}>Continuer</button>
          : <button className="btn secondary" style={{ alignSelf: "flex-start" }} onClick={() => setChanged(false)}>Changer à nouveau</button>}
      </div>
    );
  }

  return (
    <form className="card pad form" onSubmit={submit} noValidate>
      <h2><KeyRound size={17} /> {forced ? "Choisissez un nouveau mot de passe" : "Mot de passe"}</h2>
      {forced && <div className="alert warn">Pour des raisons de sécurité, vous devez changer votre mot de passe avant de continuer.</div>}
      <PasswordField label="Mot de passe actuel" error={errors.currentPassword} autoComplete="current-password" value={current} onChange={setCurrent} />
      <PasswordField label="Nouveau mot de passe" hint="10 à 128 caractères, avec au moins une lettre et un chiffre." error={errors.newPassword}
        autoComplete="new-password" value={next} onChange={setNext} footer={<PasswordRules password={next} current={current} />} />
      <PasswordField label="Confirmez le nouveau mot de passe" error={errors.confirm} autoComplete="new-password" value={confirm} onChange={setConfirm}
        footer={<PasswordMatch password={next} confirm={confirm} />} />
      <button className="btn" disabled={busy || !current || !next || !confirm} data-testid="change-password">{busy && <span className="spinner" />}Changer le mot de passe</button>
    </form>
  );
}

/** /account/password: the only reachable page while `mustChangePassword` is true (bootstrap administrator). */
export function ForcedPasswordChange() {
  useDocumentTitle("Changer le mot de passe");
  const { user } = useAuth();
  return (
    <div className="auth-wrap">
      <div className="auth-card stack">
        <ChangePassword forced={!!user?.mustChangePassword} />
        <LogoutAction render={(open) => <button className="btn ghost" onClick={open}>Se déconnecter</button>} />
      </div>
    </div>
  );
}
