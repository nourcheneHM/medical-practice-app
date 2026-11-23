import { useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { LogIn, MailCheck } from "lucide-react";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { authApi } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle } from "../../hooks/useAsync";

export function Login() {
  useDocumentTitle("Connexion");
  const { login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const state = location.state as { from?: string; expired?: boolean } | null;
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState(false);
  const [resent, setResent] = useState(false);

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
      setResent(true);
    } catch {
      setResent(true); // 202 in every case; never reveal whether the address exists
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit} noValidate>
        <div>
          <h1>Connexion</h1>
          <p className="muted">Patients, médecins, secrétariat et administration utilisent la même page.</p>
        </div>
        {state?.expired && !error && <div className="alert info">Votre session a expiré. Reconnectez-vous.</div>}
        {error && (
          <div className="alert bad" role="alert">
            <div>
              {messageFor(error)}
              {error.code === "EMAIL_NOT_VERIFIED" && !resent && (
                <div style={{ marginTop: 6 }}><button type="button" className="link-btn" onClick={resend} disabled={busy}>Renvoyer l'e-mail de confirmation</button></div>
              )}
            </div>
          </div>
        )}
        {resent && <div className="alert ok"><MailCheck size={16} />Si l'adresse correspond à un compte, un nouvel e-mail de confirmation vient d'être envoyé (lien valable 24 h).</div>}
        <label className="field">Adresse e-mail
          <input type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} data-testid="login-email" />
        </label>
        <label className="field">Mot de passe
          <input type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} data-testid="login-password" />
        </label>
        <p className="small muted" style={{ margin: 0 }}>Email ou mot de passe incorrect ? Après plusieurs échecs, le compte est temporairement bloqué (15 minutes, ou réinitialisez votre mot de passe).</p>
        <button className="btn block" disabled={busy || !email || !password} data-testid="login-submit">{busy ? <span className="spinner" /> : <LogIn size={16} />} Se connecter</button>
        <div className="row" style={{ justifyContent: "space-between" }}>
          <Link to="/forgot-password">Mot de passe oublié ?</Link>
          <Link to="/register">Créer un compte patient</Link>
        </div>
      </form>
    </div>
  );
}
