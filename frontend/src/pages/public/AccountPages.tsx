import { useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { CheckCircle2, KeyRound, MailQuestion } from "lucide-react";
import { authApi } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle } from "../../hooks/useAsync";
import { Field } from "../../components/ui";
import { passwordProblem } from "../../utils/format";
import { t } from "../../i18n";

/** Landing page of the confirmation link (/verify-email?token=…). The token is sent once (a used token is refused). */
export function VerifyEmail() {
  useDocumentTitle(t("Confirmation de l'adresse e-mail"));
  const [params] = useSearchParams();
  const [state, setState] = useState<"busy" | "ok" | "bad">("busy");
  const [email, setEmail] = useState("");
  const [resent, setResent] = useState(false);
  const sent = useRef(false);
  useEffect(() => {
    if (sent.current) return;
    sent.current = true;
    authApi.verifyEmail(params.get("token") ?? "").then(() => setState("ok")).catch(() => setState("bad"));
  }, [params]);

  async function resend(e: React.FormEvent) {
    e.preventDefault();
    await authApi.resendVerification(email.trim()).catch(() => undefined);
    setResent(true);
  }

  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form">
        {state === "busy" && <p><span className="spinner" /> {t("Confirmation de votre adresse…")}</p>}
        {state === "ok" && (
          <>
            <CheckCircle2 size={34} color="var(--ok)" />
            <h1>{t("Adresse confirmée")}</h1>
            <p>{t("Votre compte est actif. Le cabinet rattache votre compte à votre dossier patient ; tant que ce n'est pas fait, la prise de rendez-vous n'est pas disponible.")}</p>
            <Link className="btn" to="/login">{t("Se connecter")}</Link>
          </>
        )}
        {state === "bad" && (
          <form className="form" onSubmit={resend}>
            <h1>{t("Lien non valide")}</h1>
            <div className="alert bad">{messageFor(new ApiError(400, "INVALID_TOKEN", ""))}</div>
            {resent ? (
              <div className="alert ok">{t("Si l'adresse correspond à un compte non confirmé, un nouvel e-mail vient d'être envoyé.")}</div>
            ) : (
              <>
                <Field label={t("Recevoir un nouveau lien")}><input type="email" placeholder={t("Votre adresse e-mail")} value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
                <button className="btn secondary" disabled={!email}>{t("Renvoyer l'e-mail")}</button>
              </>
            )}
            <Link to="/login">{t("Retour à la connexion")}</Link>
          </form>
        )}
      </div>
    </div>
  );
}

export function ForgotPassword() {
  useDocumentTitle(t("Mot de passe oublié"));
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);
  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    await authApi.forgotPassword(email.trim()).catch(() => undefined);
    setBusy(false);
    setSent(true); // 202 in every case: never reveal whether the account exists
  }
  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <MailQuestion size={32} color="var(--p)" />
        <h1>{t("Mot de passe oublié ?")}</h1>
        {sent ? (
          <div className="alert ok">{t("Si un compte existe pour cette adresse, un e-mail vient d'être envoyé. Le lien est valable 60 minutes.")}</div>
        ) : (
          <>
            <p className="muted">{t("Indiquez votre adresse e-mail : vous recevrez un lien pour choisir un nouveau mot de passe.")}</p>
            <Field label={t("Adresse e-mail")}><input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
            <button className="btn block" disabled={busy || !email}>{busy && <span className="spinner" />}{t("Envoyer le lien")}</button>
          </>
        )}
        <Link to="/login">{t("Retour à la connexion")}</Link>
      </form>
    </div>
  );
}

/** /reset-password?token=…[&setup=1]: setup=1 is a new staff member choosing a first password. */
export function ResetPassword() {
  const [params] = useSearchParams();
  const setup = params.get("setup") === "1";
  useDocumentTitle(setup ? t("Définissez votre mot de passe") : t("Nouveau mot de passe"));
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  const problem = password ? passwordProblem(password) : null;

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (passwordProblem(password)) return setError(passwordProblem(password));
    if (password !== confirm) return setError(t("Les deux mots de passe sont différents."));
    setBusy(true);
    setError(null);
    try {
      await authApi.resetPassword(params.get("token") ?? "", password);
      setDone(true);
    } catch (err) {
      setError(err instanceof ApiError && err.fieldErrors.newPassword ? err.fieldErrors.newPassword : messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <KeyRound size={32} color="var(--p)" />
        <h1>{setup ? t("Définissez votre mot de passe") : t("Choisissez un nouveau mot de passe")}</h1>
        {done ? (
          <>
            <div className="alert ok">{setup ? t("Votre mot de passe est enregistré. Votre compte est prêt.") : t("Votre mot de passe a été changé. Vous avez été déconnecté de tous vos appareils.")}</div>
            <Link className="btn" to="/login">{t("Se connecter")}</Link>
          </>
        ) : (
          <>
            {setup && <p className="muted">{t("Bienvenue ! Choisissez le mot de passe de votre compte professionnel.")}</p>}
            {error && <div className="alert bad" role="alert">{error}</div>}
            <Field label={t("Nouveau mot de passe")} hint={t("10 à 128 caractères, avec au moins une lettre et un chiffre.")} error={problem ?? undefined}>
              <input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
            </Field>
            <Field label={t("Confirmez le mot de passe")}><input type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} /></Field>
            <button className="btn block" disabled={busy || !password || !confirm}>{busy && <span className="spinner" />}{t("Enregistrer")}</button>
          </>
        )}
      </form>
    </div>
  );
}

/** Static privacy notice (G-34: consent is recorded at registration; no consent-management screen). */
export function PrivacyNotice() {
  useDocumentTitle(t("Confidentialité"));
  return (
    <div className="pub-main" style={{ maxWidth: 820 }}>
      <div className="card pad form">
        <h1>{t("Politique de confidentialité")}</h1>
        <p>{t("Le cabinet traite vos données personnelles et de santé dans le seul but d'organiser et d'assurer vos soins : prise de rendez-vous, dossier médical, facturation et envoi des e-mails liés à vos rendez-vous.")}</p>
        <h3>{t("Qui voit quoi")}</h3>
        <ul className="list">
          <li>{t("Vos données médicales sont réservées aux médecins qui vous suivent, et à vous-même. Elles sont chiffrées.")}</li>
          <li>{t("Le secrétariat gère vos coordonnées, vos rendez-vous et vos factures, sans accès au contenu médical.")}</li>
          <li>{t("L'administration gère les comptes et les paramètres, sans accès à votre dossier.")}</li>
          <li>{t("Chaque consultation de votre dossier est enregistrée : vous voyez qui l'a consulté depuis « Mon dossier médical ».")}</li>
        </ul>
        <h3>{t("Vos droits")}</h3>
        <p>{t("Vous pouvez demander l'accès, la rectification ou l'effacement de vos données en vous adressant au cabinet. Vos coordonnées de contact se modifient aussi depuis « Mes coordonnées ».")}</p>
        <p className="muted small">{t("Le consentement donné à l'inscription est enregistré avec la version de cette politique.")}</p>
      </div>
    </div>
  );
}

export function NotFound() {
  useDocumentTitle(t("Page introuvable"));
  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form" style={{ textAlign: "center" }}>
        <h1>{t("Page introuvable")}</h1>
        <p className="muted">{t("La page demandée n'existe pas.")}</p>
        <Link className="btn" to="/">{t("Retour à l'accueil")}</Link>
      </div>
    </div>
  );
}
