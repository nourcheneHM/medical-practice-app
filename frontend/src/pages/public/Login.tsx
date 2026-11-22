import { useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { LogIn } from "lucide-react";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { ApiError } from "../../services/http";
import { isMock } from "../../config";
import { DEMO } from "../../services/mock/seed";
import { useDocumentTitle } from "../../hooks/useAsync";

const DEMO_ACCOUNTS = [
  { label: "Patient", email: DEMO.patient, who: "Amine Gharbi" },
  { label: "Doctor", email: DEMO.doctor1, who: "Dr. Salma Ben Ali" },
  { label: "Secretary", email: DEMO.secretary, who: "Rim Ouertani" },
  { label: "Administrator", email: DEMO.admin, who: "Admin User" },
];

export function Login() {
  useDocumentTitle("Log in");
  const { login } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const from = (location.state as { from?: string } | null)?.from;
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e?: React.FormEvent, demoEmail?: string) {
    e?.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const user = await login(demoEmail ?? email, demoEmail ? "demo" : password);
      navigate(from && from.startsWith(homeFor(user.role)) ? from : homeFor(user.role), { replace: true });
    } catch (err) {
      setError(err instanceof ApiError ? err : new ApiError(0, "ERROR", "Login failed."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="auth-wrap">
      <div className="auth-card stack">
        <form className="card pad form" onSubmit={submit} noValidate>
          <div>
            <h1>Log in</h1>
            <p className="muted">Patients, doctors, secretaries and the administrator use the same page.</p>
          </div>
          {error && (
            <div className="alert bad" role="alert">
              <div>
                {error.message}
                {error.code === "EMAIL_NOT_VERIFIED" && <div className="small">The confirmation link is valid for 24 hours.</div>}
                {error.code === "ACCOUNT_LOCKED" && <div className="small"><Link to="/forgot-password">Reset your password</Link> to unlock it now.</div>}
              </div>
            </div>
          )}
          <label className="field">Email address
            <input type="email" autoComplete="username" required value={email} onChange={(e) => setEmail(e.target.value)} />
          </label>
          <label className="field">Password
            <input type="password" autoComplete="current-password" required value={password} onChange={(e) => setPassword(e.target.value)} />
          </label>
          <button className="btn block" disabled={busy || !email || !password}>{busy ? <span className="spinner" /> : <LogIn size={16} />} Log in</button>
          <div className="row" style={{ justifyContent: "space-between" }}>
            <Link to="/forgot-password">Forgot your password?</Link>
            <Link to="/register">Create an account</Link>
          </div>
        </form>

        {isMock && (
          <div className="card pad">
            <h2>Demo accounts</h2>
            <p className="muted small">Demo mode only: one click logs you in with a synthetic account. On the real backend, use the demo accounts of the dev seeder.</p>
            <div className="grid cols-2" style={{ gap: 8 }}>
              {DEMO_ACCOUNTS.map((a) => (
                <button key={a.email} className="btn secondary" style={{ flexDirection: "column", alignItems: "flex-start", gap: 0 }} disabled={busy} onClick={() => submit(undefined, a.email)}>
                  <span>{a.label}</span>
                  <span className="small muted" style={{ fontWeight: 400 }}>{a.who}</span>
                </button>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
