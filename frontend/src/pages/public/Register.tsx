import { useState } from "react";
import { Link } from "react-router-dom";
import { MailCheck, Smartphone } from "lucide-react";
import { api, type RegisterInput } from "../../services/api";
import { ApiError } from "../../services/http";
import { isMock } from "../../config";
import { getDb } from "../../services/mock/db";
import { useDocumentTitle } from "../../hooks/useAsync";

const COMMON = ["password", "password1", "12345678", "123456789", "azerty123", "qwerty123", "motdepasse", "admin123"];

/** Same rules as the backend PasswordPolicy, checked early to help the user (the backend checks again). */
export function passwordProblem(password: string, email: string): string | null {
  if (password.length < 8) return "The password must have at least 8 characters.";
  if (password.length > 128) return "The password must have at most 128 characters.";
  if (COMMON.includes(password.toLowerCase())) return "This password is too common. Choose another one.";
  if (email && password.toLowerCase() === email.trim().toLowerCase()) return "The password must not be your email address.";
  return null;
}

export function Register() {
  useDocumentTitle("Create an account");
  const [form, setForm] = useState<RegisterInput>({ firstName: "", lastName: "", email: "", password: "", phone: "", dateOfBirth: "", consentAccepted: false });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [step, setStep] = useState<"form" | "email">("form");
  const set = (k: keyof RegisterInput, v: string | boolean) => setForm((f) => ({ ...f, [k]: v }));

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const errs: Record<string, string> = {};
    if (!form.firstName.trim()) errs.firstName = "Required.";
    if (!form.lastName.trim()) errs.lastName = "Required.";
    if (!/^\S+@\S+\.\S+$/.test(form.email)) errs.email = "Enter a valid email address.";
    if (!form.dateOfBirth || form.dateOfBirth >= new Date().toISOString().slice(0, 10)) errs.dateOfBirth = "Enter your date of birth.";
    const pw = passwordProblem(form.password, form.email);
    if (pw) errs.password = pw;
    if (!form.consentAccepted) errs.consentAccepted = "You must accept the privacy notice.";
    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setError(null);
    try {
      await api.register({ ...form, phone: form.phone || undefined });
      setStep("email");
    } catch (err) {
      if (err instanceof ApiError) {
        setErrors(err.fieldErrors ?? {});
        setError(err.message);
      } else setError("Registration failed.");
    } finally {
      setBusy(false);
    }
  }

  // Demo mode: the confirmation "email" is shown in the page instead of being sent.
  const demoLink = isMock && step === "email" ? getDb().pendingRegistrations.find((r) => r.email === form.email.toLowerCase())?.token : undefined;

  if (step !== "form") {
    return (
      <div className="auth-wrap">
        <div className="card pad auth-card form">
          <div className="stepper" aria-label="Registration steps">
            <div className="step done"><b>✓</b>Account</div>
            <div className="step on"><b>2</b>Email</div>
            <div className="step"><b>3</b>Phone</div>
          </div>
          {step === "email" && (
            <>
              <MailCheck size={34} color="var(--p)" />
              <h1>Check your inbox</h1>
              <p>If the address can be used, a confirmation email has been sent to <b>{form.email}</b>. Click the link to activate your account. It is valid for 24 hours.</p>
              {demoLink && (
                <div className="alert info"><div><b>Demo mode</b>: no email is sent. <Link to={`/verify-email?token=${demoLink}`}>Open the confirmation link</Link>.</div></div>
              )}
              {form.phone && (
                <div className="alert info"><Smartphone size={16} /><div>Once logged in, verify your phone number from <b>My profile</b>: a code is sent by SMS (Firebase). It is needed for SMS reminders.</div></div>
              )}
              <Link to="/login" className="btn secondary">Go to the login page</Link>
            </>
          )}
        </div>
      </div>
    );
  }

  const field = (k: keyof RegisterInput, label: string, props: React.InputHTMLAttributes<HTMLInputElement> = {}, hint?: string) => (
    <label className="field">{label}
      {hint && <span className="hint">{hint}</span>}
      <input value={String(form[k] ?? "")} onChange={(e) => set(k, e.target.value)} aria-invalid={!!errors[k]} {...props} />
      {errors[k] && <span className="error-text">{errors[k]}</span>}
    </label>
  );

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit} noValidate style={{ maxWidth: 560 }}>
        <div>
          <h1>Create a patient account</h1>
          <p className="muted">Staff accounts are created by the administrator.</p>
        </div>
        {error && <div className="alert bad" role="alert">{error}</div>}
        <div className="form-grid">
          {field("firstName", "First name", { autoComplete: "given-name" })}
          {field("lastName", "Last name", { autoComplete: "family-name" })}
        </div>
        {field("email", "Email address", { type: "email", autoComplete: "email" })}
        <div className="form-grid">
          {field("dateOfBirth", "Date of birth", { type: "date" })}
          {field("phone", "Phone (optional)", { type: "tel", autoComplete: "tel", placeholder: "+216 20 123 456" })}
        </div>
        {field("password", "Password", { type: "password", autoComplete: "new-password" }, "At least 8 characters, not a common password, not your email.")}
        <label className="check">
          <input type="checkbox" checked={form.consentAccepted} onChange={(e) => set("consentAccepted", e.target.checked)} aria-invalid={!!errors.consentAccepted} />
          <span>I have read and I accept the <a href="#privacy" onClick={(e) => e.preventDefault()}>privacy notice</a>: the practice processes my personal and health data to provide care (GDPR, art. 9).</span>
        </label>
        {errors.consentAccepted && <span className="error-text">{errors.consentAccepted}</span>}
        <button className="btn block" disabled={busy}>{busy && <span className="spinner" />}Create my account</button>
        <p className="small muted">Already registered? <Link to="/login">Log in</Link></p>
      </form>
    </div>
  );
}
