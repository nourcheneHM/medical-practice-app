import { useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { LogIn, MailCheck } from "lucide-react";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { authApi } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle } from "../../hooks/useAsync";
import { PasswordField, ResendNote, useCooldown } from "../../components/forms";
import { t } from "../../i18n";

export function Login() {
  useDocumentTitle(t("Connexion"));
  const { login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const state = location.state as { from?: string; expired?: boolean } | null;
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState(false);
  const [resent, setResent] = useState(false);
  const cooldown = useCooldown();

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError(null);
    setResent(false);
    try {
      const user = await login(email.trim(), password);
      if (user.mustChangePassword) return navigate("/account/password", { replace: true });
      const from = state?.from;
      navigate(from && (from.startsWith(homeFor(user.role)) || from.startsWith("/account")) ? from : homeFor(user.role), { replace: true });
    } catch (err) {
      setError(err instanceof ApiError ? err : new ApiError(0, "NETWORK_ERROR", ""));
    } finally {
      setBusy(false);
    }
  }

  async function resend() {
    setBusy(true);
    try {
      await authApi.resendVerification(email.trim());
    } catch {
      // 202 in every case; never reveal whether the address exists
    } finally {
      setResent(true);
      cooldown.start();
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit} noValidate>
        <div>
          <h1>{t("Connexion")}</h1>
          <p className="muted">{t("Patients, médecins, secrétariat et administration utilisent la même page.")}</p>
        </div>
        {state?.expired && !error && <div className="alert info">{t("Votre session a expiré. Reconnectez-vous.")}</div>}
        {error && (
          <div className="alert bad" role="alert">
            <div>
              {messageFor(error)}
              {error.code === "EMAIL_NOT_VERIFIED" && !resent && (
                <div style={{ marginTop: 6 }}><button type="button" className="link-btn" onClick={resend} disabled={busy}>{t("Renvoyer l'e-mail de confirmation")}</button></div>
              )}
            </div>
          </div>
        )}
        {resent && (
          <div className="alert ok">
            <MailCheck size={16} />
            <div className="stack" style={{ gap: 6 }}>
              <div>{t("Si l'adresse correspond à un compte non confirmé, un nouvel e-mail de confirmation vient d'être envoyé (lien valable 24 h).")}</div>
              <ResendNote left={cooldown.left} />
              <div><button type="button" className="link-btn" onClick={resend} disabled={busy || cooldown.left > 0}>{cooldown.left > 0 ? `Renvoyer l'e-mail (dans ${cooldown.left} s)` : t("Renvoyer l'e-mail")}</button></div>
            </div>
          </div>
        )}
        <label className="field">{t("Adresse e-mail")}
          <input type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} data-testid="login-email" />
        </label>
        <PasswordField label={t("Mot de passe")} autoComplete="current-password" value={password} onChange={setPassword} testId="login-password" />
        <p className="small muted" style={{ margin: 0 }}>{t("Email ou mot de passe incorrect ? Après plusieurs échecs, le compte est temporairement bloqué (15 minutes, ou réinitialisez votre mot de passe).")}</p>
        <button className="btn block" disabled={busy || !email || !password} data-testid="login-submit">{busy ? <span className="spinner" /> : <LogIn size={16} />} {t("Se connecter")}</button>
        <div className="row" style={{ justifyContent: "space-between" }}>
          <Link to="/forgot-password">{t("Mot de passe oublié ?")}</Link>
          <Link to="/register">{t("Créer un compte patient")}</Link>
        </div>
      </form>
    </div>
  );
}
