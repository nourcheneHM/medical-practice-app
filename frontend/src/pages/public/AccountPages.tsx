import { useEffect, useState } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { CheckCircle2, KeyRound, MailQuestion } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useDocumentTitle } from "../../hooks/useAsync";
import { passwordProblem } from "./Register";

/** Landing page of the confirmation link sent by email (/verify-email?token=...). */
export function VerifyEmail() {
  useDocumentTitle("Confirm your email");
  const [params] = useSearchParams();
  const [state, setState] = useState<"busy" | "ok" | "bad">("busy");
  const [message, setMessage] = useState("");
  useEffect(() => {
    api.verifyEmail(params.get("token") ?? "")
      .then(() => setState("ok"))
      .catch((e) => { setState("bad"); setMessage(e instanceof ApiError ? e.message : "Verification failed."); });
  }, [params]);
  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form">
        {state === "busy" && <p><span className="spinner" /> Confirming your address…</p>}
        {state === "ok" && (<><CheckCircle2 size={34} color="var(--ok)" /><h1>Email confirmed</h1><p>Your account is active.</p><Link className="btn" to="/login">Log in</Link></>)}
        {state === "bad" && (<><h1>Link not valid</h1><div className="alert bad">{message}</div><p className="muted">Resetting your password also confirms your address.</p><Link className="btn secondary" to="/forgot-password">Reset my password</Link></>)}
      </div>
    </div>
  );
}

export function ForgotPassword() {
  useDocumentTitle("Forgot your password");
  const [email, setEmail] = useState("");
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);
  async function submit(e: React.FormEvent) {
    e.preventDefault();
    setBusy(true);
    try {
      await api.forgotPassword(email);
    } finally {
      setBusy(false);
      setSent(true); // same answer whether the account exists or not
    }
  }
  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <MailQuestion size={32} color="var(--p)" />
        <h1>Forgot your password?</h1>
        {sent ? (
          <div className="alert ok">If an account exists, an email has been sent. The link is valid for 1 hour and also unlocks a locked account.</div>
        ) : (
          <>
            <p className="muted">Enter your email address. We will send you a link to choose a new password.</p>
            <label className="field">Email address<input type="email" required value={email} onChange={(e) => setEmail(e.target.value)} /></label>
            <button className="btn block" disabled={busy || !email}>{busy && <span className="spinner" />}Send the link</button>
          </>
        )}
        <Link to="/login">Back to login</Link>
      </form>
    </div>
  );
}

export function ResetPassword() {
  useDocumentTitle("Choose a new password");
  const [params] = useSearchParams();
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const problem = passwordProblem(password, "");
    if (problem) return setError(problem);
    setBusy(true);
    setError(null);
    try {
      await api.resetPassword(params.get("token") ?? "", password);
      setDone(true);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Reset failed.");
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit}>
        <KeyRound size={32} color="var(--p)" />
        <h1>Choose a new password</h1>
        {done ? (
          <><div className="alert ok">Your password has been changed. You have been signed out on every device.</div><Link className="btn" to="/login">Log in</Link></>
        ) : (
          <>
            {error && <div className="alert bad" role="alert">{error}</div>}
            <label className="field">New password<span className="hint">At least 8 characters, not a common password.</span>
              <input type="password" autoComplete="new-password" value={password} onChange={(e) => setPassword(e.target.value)} />
            </label>
            <button className="btn block" disabled={busy || !password}>{busy && <span className="spinner" />}Change my password</button>
          </>
        )}
      </form>
    </div>
  );
}

export function NotFound() {
  useDocumentTitle("Page not found");
  return (
    <div className="auth-wrap">
      <div className="card pad auth-card form" style={{ textAlign: "center" }}>
        <h1>Page not found</h1>
        <p className="muted">The page you asked for does not exist.</p>
        <Link className="btn" to="/">Go to the home page</Link>
      </div>
    </div>
  );
}
