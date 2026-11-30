import { useCallback, useEffect, useRef, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { CheckCircle2, KeyRound, MailQuestion } from "lucide-react";
import { authApi } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle } from "../../hooks/useAsync";
import { Field } from "../../components/ui";
import { PasswordField, PasswordMatch, ResendNote, useCooldown } from "../../components/forms";
import { passwordProblem } from "../../utils/format";

/** Landing page of the confirmation link (/verify-email?token=…). The token is sent once (a used token is refused). */
export function VerifyEmail() {
  useDocumentTitle("Confirmation de l'adresse e-mail");
  const [params] = useSearchParams();
  const [state, setState] = useState<"busy" | "ok" | "bad">("busy");
  const [email, setEmail] = useState("");
  const [resent, setResent] = useState(false);
  const [busy, setBusy] = useState(false);
  const cooldown = useCooldown();
  const sent = useRef(false);
  useEffect(() => {
    if (sent.current) return;
    sent.current = true;
    authApi.verifyEmail(params.get("token") ?? "").then(() => setState("ok")).catch(() => setState("bad"));
  }, [params]);

  async function resend(e?: React.FormEvent) {
    e?.preventDefault();
    setBusy(true);
    await authApi.resendVerification(email.trim()).catch(() => undefined);
    setBusy(false);
    setResent(true);
    cooldown.start();
  }

  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form">
        {state === "busy" && <p><span className="spinner" /> Confirmation de votre adresse…</p>}
        {state === "ok" && (
          <>
            <CheckCircle2 size={34} color="var(--ok)" />
            <h1>Adresse confirmée</h1>
            <p>Votre compte est actif. Le cabinet rattache votre compte à votre dossier patient ; tant que ce n'est pas fait, la prise de rendez-vous n'est pas disponible.</p>
            <Link className="btn" to="/login">Se connecter</Link>
          </>
        )}
        {state === "bad" && (
          <form className="form" onSubmit={resend}>
            <h1>Lien non valide</h1>
            <div className="alert bad">{messageFor(new ApiError(400, "INVALID_TOKEN", ""))}</div>
            {resent ? (
              <>
                <div className="alert ok">Si l'adresse correspond à un compte non confirmé, un nouvel e-mail vient d'être envoyé.</div>
                <ResendNote left={cooldown.left} />
                <button type="button" className="btn secondary" onClick={() => resend()} disabled={busy || cooldown.left > 0}>
                  {busy && <span className="spinner" />}{cooldown.left > 0 ? `Renvoyer l'e-mail (dans ${cooldown.left} s)` : "Renvoyer l'e-mail"}
                </button>
              </>
            ) : (
              <>
                <Field label="Recevoir un nouveau lien"><input type="email" placeholder="Votre adresse e-mail" value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
                <button className="btn secondary" disabled={busy || !email}>{busy && <span className="spinner" />}Renvoyer l'e-mail</button>
              </>
            )}
            <Link to="/login">Retour à la connexion</Link>
          </form>
        )}
      </div>
    </div>
  );
}

export function ForgotPassword() {
  useDocumentTitle("Mot de passe oublié");
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);
  const cooldown = useCooldown();
  async function submit(e?: React.FormEvent) {
    e?.preventDefault();
    setBusy(true);
    await authApi.forgotPassword(email.trim()).catch(() => undefined);
    setBusy(false);
    setSent(true); // 202 in every case: never reveal whether the account exists
    cooldown.start();
  }
  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <MailQuestion size={32} color="var(--p)" />
        <h1>Mot de passe oublié ?</h1>
        {sent ? (
          <>
            <div className="alert ok">Si un compte existe pour cette adresse, un e-mail vient d'être envoyé. Le lien est valable 60 minutes.</div>
            <ResendNote left={cooldown.left} />
            <button type="button" className="btn secondary" onClick={() => submit()} disabled={busy || cooldown.left > 0}>
              {busy && <span className="spinner" />}{cooldown.left > 0 ? `Renvoyer le lien (dans ${cooldown.left} s)` : "Renvoyer le lien"}
            </button>
          </>
        ) : (
          <>
            <p className="muted">Indiquez votre adresse e-mail : vous recevrez un lien pour choisir un nouveau mot de passe.</p>
            <Field label="Adresse e-mail"><input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} /></Field>
            <button className="btn block" disabled={busy || !email}>{busy && <span className="spinner" />}Envoyer le lien</button>
          </>
        )}
        <Link to="/login">Retour à la connexion</Link>
      </form>
    </div>
  );
}

/** /reset-password?token=…[&setup=1]: setup=1 is a new staff member choosing a first password. */
/**
 * The link of an e-mail that can no longer be used (OBS-09, OBS-18): no form, a clear explanation and a way to get a
 * new link. « Mot de passe oublié » also serves staff whose set-up link expired (the backend sends them a new one).
 */
export function InvalidLinkPanel({ setup }: { setup: boolean }) {
  return (
    <div className="form" data-testid="invalid-link">
      <div className="alert bad" role="alert">{messageFor(new ApiError(400, "INVALID_TOKEN", ""))}</div>
      <p className="muted" style={{ margin: 0 }}>
        {setup
          ? "Le lien de création de compte est valable 24 heures et ne sert qu'une fois. Demandez un nouveau lien avec votre adresse e-mail professionnelle : vous pourrez alors choisir votre mot de passe."
          : "Un lien de réinitialisation est valable 60 minutes et ne sert qu'une fois. Demandez un nouveau lien si besoin."}
      </p>
      <Link className="btn" to="/forgot-password">Recevoir un nouveau lien</Link>
      <Link to="/login">Se connecter</Link>
    </div>
  );
}

/**
 * /reset-password?token=…[&setup=1]: setup=1 is a new staff member choosing a first password. A link without a token,
 * or refused by the server (400 INVALID_TOKEN: unknown, expired or already used, one answer for all), replaces the form
 * with InvalidLinkPanel. The server stays the only judge: the check at submission is unchanged.
 */
export function ResetPassword() {
  const [params] = useSearchParams();
  const setup = params.get("setup") === "1";
  const token = params.get("token") ?? "";
  useDocumentTitle(setup ? "Définissez votre mot de passe" : "Nouveau mot de passe");
  const [password, setPassword] = useState("");
  const [confirm, setConfirm] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [state, setState] = useState<"checking" | "unverified" | "form" | "invalid" | "done">(token.trim() ? "checking" : "invalid");
  const [busy, setBusy] = useState(false);
  const problem = password ? passwordProblem(password) : null;
  const checked = useRef(false);

  // OBS-09/18 (strict): the form appears only after the server has confirmed the link (204). INVALID_TOKEN, and
  // VALIDATION_FAILED for a malformed token, give the generic « Lien non valide » state. Any other failure (network,
  // 500, 429…) gives a verification error with « Réessayer », still without the form.
  const verify = useCallback(() => {
    setState("checking");
    authApi.checkResetLink(token)
      .then(() => setState("form"))
      .catch((err) => {
        if (err instanceof ApiError && (err.code === "INVALID_TOKEN" || err.code === "VALIDATION_FAILED")) setState("invalid");
        else setState("unverified");
      });
  }, [token]);
  useEffect(() => {
    if (!token.trim() || checked.current) return;
    checked.current = true;
    verify();
  }, [token, verify]);

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (state !== "form") return;   // never submitted while the link is unverified
    if (passwordProblem(password)) return setError(passwordProblem(password));
    if (password !== confirm) return setError("Les deux mots de passe sont différents.");
    setBusy(true);
    setError(null);
    try {
      await authApi.resetPassword(token, password);
      setState("done");
    } catch (err) {
      if (err instanceof ApiError && err.code === "INVALID_TOKEN") setState("invalid");
      else setError(err instanceof ApiError && err.fieldErrors.newPassword ? err.fieldErrors.newPassword : messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <KeyRound size={32} color="var(--p)" />
        <h1>{state === "invalid" ? "Lien non valide" : setup ? "Définissez votre mot de passe" : "Choisissez un nouveau mot de passe"}</h1>
        {state === "done" && (
          <>
            <div className="alert ok">{setup ? "Votre mot de passe est enregistré. Votre compte est prêt." : "Votre mot de passe a été changé. Vous avez été déconnecté de tous vos appareils."}</div>
            <Link className="btn" to="/login">Se connecter</Link>
          </>
        )}
        {state === "checking" && <p className="muted" role="status"><span className="spinner" /> Vérification du lien…</p>}
        {state === "unverified" && (
          <div className="form" data-testid="link-unverified">
            <div className="alert bad" role="alert">Le lien n'a pas pu être vérifié pour l'instant (connexion ou serveur indisponible). Réessayez dans un moment.</div>
            <button type="button" className="btn" style={{ alignSelf: "flex-start" }} onClick={verify}>Réessayer</button>
          </div>
        )}
        {state === "invalid" && <InvalidLinkPanel setup={setup} />}
        {state === "form" && (
          <>
            {setup && <p className="muted">Bienvenue ! Choisissez le mot de passe de votre compte professionnel.</p>}
            {error && <div className="alert bad" role="alert">{error}</div>}
            <PasswordField label="Nouveau mot de passe" hint="10 à 128 caractères, avec au moins une lettre et un chiffre." error={problem ?? undefined}
              autoComplete="new-password" value={password} onChange={setPassword} />
            <PasswordField label="Confirmez le mot de passe" autoComplete="new-password" value={confirm} onChange={setConfirm}
              footer={<PasswordMatch password={password} confirm={confirm} />} />
            <button className="btn block" disabled={busy || !password || !confirm}>{busy && <span className="spinner" />}Enregistrer</button>
          </>
        )}
      </form>
    </div>
  );
}

/** Static privacy notice (G-34: consent is recorded at registration; no consent-management screen). */
export function PrivacyNotice() {
  useDocumentTitle("Confidentialité");
  return (
    <div className="pub-main" style={{ maxWidth: 820 }}>
      <div className="card pad form">
        <h1>Politique de confidentialité</h1>
        <p>Le cabinet traite vos données personnelles et de santé dans le seul but d'organiser et d'assurer vos soins : prise de rendez-vous, dossier médical, facturation et envoi des e-mails liés à vos rendez-vous.</p>
        <h3>Qui voit quoi</h3>
        <ul className="list">
          <li>Vos données médicales sont réservées aux médecins qui vous suivent, et à vous-même. Elles sont chiffrées.</li>
          <li>Le secrétariat gère vos coordonnées, vos rendez-vous et vos factures, sans accès au contenu médical.</li>
          <li>L'administration gère les comptes et les paramètres, sans accès à votre dossier.</li>
          <li>Chaque consultation de votre dossier est enregistrée : vous voyez qui l'a consulté depuis « Mon dossier médical ».</li>
        </ul>
        <h3>Vos droits</h3>
        <p>Vous pouvez demander l'accès, la rectification ou l'effacement de vos données en vous adressant au cabinet. Vos coordonnées de contact se modifient aussi depuis « Mes coordonnées ».</p>
        <p className="muted small">Le consentement donné à l'inscription est enregistré avec la version de cette politique.</p>
      </div>
    </div>
  );
}

export function NotFound() {
  useDocumentTitle("Page introuvable");
  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form" style={{ textAlign: "center" }}>
        <h1>Page introuvable</h1>
        <p className="muted">La page demandée n'existe pas.</p>
        <Link className="btn" to="/">Retour à l'accueil</Link>
      </div>
    </div>
  );
}
