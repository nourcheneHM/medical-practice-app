import { useState } from "react";
import { useNavigate } from "react-router-dom";
import { KeyRound, Pencil, ShieldCheck, Smartphone } from "lucide-react";
import { meApi } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { replaceToken, updateUser } from "../../services/session";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { useDocumentTitle } from "../../hooks/useAsync";
import { Field, KeyValue, PageHeader } from "../../components/ui";
import { PhoneVerification } from "../../components/PhoneVerification";
import { ROLE } from "../../i18n/labels";
import { fmtDate, isValidE164, nameProblem, passwordProblem, toE164 } from "../../utils/format";
import type { User } from "../../types/domain";
import { t } from "../../i18n";

/** Account screen of every role (G-07, G-08): identity, account phone with its Firebase verification, password. */
export function Account() {
  useDocumentTitle(t("Mon compte"));
  const { user, refresh } = useAuth();
  const toast = useToast();
  const [editing, setEditing] = useState(false);
  const [verifying, setVerifying] = useState(false);
  if (!user) return null;
  const portal = user.role === "PATIENT";

  return (
    <div className={portal ? "pub-main" : undefined}>
      <PageHeader title={t("Mon compte")} sub={t("Votre identité de connexion, le téléphone de votre compte et votre mot de passe.")} />
      <div className="grid cols-2" style={{ alignItems: "start" }}>
        <div className="card">
          <div className="card-head"><h2>{t("Identité")}</h2><div className="spacer" />{!editing && <button className="btn secondary small" onClick={() => setEditing(true)}><Pencil size={14} /> {t("Modifier")}</button>}</div>
          <div className="pad" style={{ paddingTop: 4 }}>
            {editing ? (
              <ProfileForm user={user} onCancel={() => setEditing(false)} onSaved={(u) => { updateUser(u); setEditing(false); toast(u.phone !== user.phone && u.phone ? t("Enregistré. Vérifiez votre nouveau numéro.") : t("Enregistré.")); }} />
            ) : (
              <KeyValue items={[
                [t("Nom"), `${user.firstName} ${user.lastName}`],
                [t("Adresse e-mail"), user.email],
                [t("Rôle"), ROLE[user.role]],
                [t("Téléphone du compte"), user.phone ? <>{user.phone} {user.phoneVerified ? <span className="chip c-ok">{t("vérifié")}</span> : <span className="chip c-warn">{t("non vérifié")}</span>}</> : "-"],
                [t("Compte créé le"), fmtDate(user.createdAt)],
              ]} />
            )}
          </div>
        </div>
        <div className="stack">
          <div className="card pad form">
            <h2><Smartphone size={17} /> {t("Téléphone du compte (vérifié par SMS)")}</h2>
            <p className="muted small" style={{ margin: 0 }}>{t("Facultatif. Ce numéro identifie votre compte ; il est distinct du téléphone de contact enregistré par le cabinet")}{portal ? t(" (« Mes coordonnées »)") : ""}.</p>
            {!user.phone ? <div className="alert info">{t("Ajoutez d'abord un numéro avec « Modifier ».")}</div>
              : user.phoneVerified ? <div className="alert ok"><ShieldCheck size={16} />{t("Ce numéro est vérifié.")}</div>
              : verifying ? <PhoneVerification phone={user.phone} onVerified={async () => { setVerifying(false); await refresh(); toast(t("Numéro vérifié.")); }} />
              : <button className="btn" onClick={() => setVerifying(true)}><Smartphone size={16} /> {t("Vérifier")} {user.phone}</button>}
          </div>
          <ChangePassword />
        </div>
      </div>
    </div>
  );
}

function ProfileForm({ user, onCancel, onSaved }: { user: User; onCancel: () => void; onSaved: (u: User) => void }) {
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
    if (phone.trim() && !isValidE164(toE164(phone))) found.phone = t("Numéro invalide (format international, ex. +216 20 123 456).");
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
        <Field label={t("Prénom")} error={errors.firstName}><input value={firstName} onChange={(e) => setFirst(e.target.value)} autoComplete="given-name" /></Field>
        <Field label={t("Nom")} error={errors.lastName}><input value={lastName} onChange={(e) => setLast(e.target.value)} autoComplete="family-name" /></Field>
      </div>
      <Field label={t("Téléphone du compte")} hint={t("Vide = supprimer le numéro. Un nouveau numéro devra être vérifié.")} error={errors.phone}>
        <input type="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+216 20 123 456" autoComplete="tel" />
      </Field>
      <p className="small muted" style={{ margin: 0 }}>{t("L'adresse e-mail ne peut pas être modifiée.")}</p>
      <div className="row">
        <button className="btn" disabled={busy}>{busy && <span className="spinner" />}{t("Enregistrer")}</button>
        <button type="button" className="btn secondary" onClick={onCancel} disabled={busy}>{t("Annuler")}</button>
      </div>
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

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const found: Record<string, string> = {};
    const p = passwordProblem(next);
    if (p) found.newPassword = p;
    else if (next !== confirm) found.confirm = t("Les deux mots de passe sont différents.");
    else if (next === current) found.newPassword = t("Le nouveau mot de passe doit être différent de l'actuel.");
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    try {
      const r = await meApi.changePassword(current, next);
      replaceToken(r.accessToken, r.expiresAt);
      await refresh();
      setCurrent(""); setNext(""); setConfirm("");
      toast(t("Mot de passe changé. Vos autres sessions ont été fermées."));
      if (forced && user) navigate(homeFor(user.role), { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === "INVALID_CURRENT_PASSWORD") setErrors({ currentPassword: messageFor(err) });
      else if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setErrors(err.fieldErrors);
      else toast(messageFor(err), true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="card pad form" onSubmit={submit} noValidate>
      <h2><KeyRound size={17} /> {forced ? t("Choisissez un nouveau mot de passe") : t("Mot de passe")}</h2>
      {forced && <div className="alert warn">{t("Pour des raisons de sécurité, vous devez changer votre mot de passe avant de continuer.")}</div>}
      <Field label={t("Mot de passe actuel")} error={errors.currentPassword}><input type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} /></Field>
      <Field label={t("Nouveau mot de passe")} hint={t("10 à 128 caractères, avec au moins une lettre et un chiffre.")} error={errors.newPassword}><input type="password" autoComplete="new-password" value={next} onChange={(e) => setNext(e.target.value)} /></Field>
      <Field label={t("Confirmez le nouveau mot de passe")} error={errors.confirm}><input type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} /></Field>
      <button className="btn" disabled={busy || !current || !next || !confirm} data-testid="change-password">{busy && <span className="spinner" />}{t("Changer le mot de passe")}</button>
    </form>
  );
}

/** /account/password: the only reachable page while `mustChangePassword` is true (bootstrap administrator). */
export function ForcedPasswordChange() {
  useDocumentTitle(t("Changer le mot de passe"));
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  return (
    <div className="auth-wrap">
      <div className="auth-card stack">
        <ChangePassword forced={!!user?.mustChangePassword} />
        <button className="btn ghost" onClick={() => { logout(); navigate("/login"); }}>{t("Se déconnecter")}</button>
      </div>
    </div>
  );
}
