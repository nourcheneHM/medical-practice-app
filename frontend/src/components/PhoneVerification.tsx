import { useEffect, useRef, useState } from "react";
import { ShieldCheck } from "lucide-react";
import { api } from "../services/api";
import { ApiError } from "../services/http";
import { firebaseConfigured, startPhoneVerification, toE164, type PendingVerification } from "../services/phoneAuth";

/**
 * Phone verification by one-time code through Firebase Authentication (CDC 3.1).
 * Firebase sends the SMS and checks the code; the backend then verifies the Firebase ID token.
 * It is NOT the SMS reminder service.
 */
export function PhoneVerification({ phone, onVerified }: { phone: string; onVerified: () => void }) {
  const recaptcha = useRef<HTMLDivElement>(null);
  const [pending, setPending] = useState<PendingVerification | null>(null);
  const [code, setCode] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => () => pending?.cancel(), [pending]);

  async function send() {
    if (!recaptcha.current) return;
    setBusy(true);
    setError(null);
    pending?.cancel();
    setPending(null);
    try {
      setPending(await startPhoneVerification(phone, recaptcha.current));
      setCode("");
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "The code could not be sent.");
    } finally {
      setBusy(false);
    }
  }

  async function confirm(e: React.FormEvent) {
    e.preventDefault();
    if (!pending) return;
    setBusy(true);
    setError(null);
    try {
      const token = await pending.confirm(code);
      await api.verifyPhone(token);
      onVerified();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : "Verification failed.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="form">
      {error && <div className="alert bad" role="alert">{error}</div>}
      {!pending ? (
        <button type="button" className="btn" onClick={send} disabled={busy || !phone}>{busy && <span className="spinner" />}Send a code to {phone ? toE164(phone) : "my phone"}</button>
      ) : (
        <form className="form" onSubmit={confirm}>
          <div className="alert info">{pending.hint ?? `A 6-digit code was sent by SMS to ${toE164(phone)}.`}</div>
          <label className="field">6-digit code
            <input inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))} autoFocus />
          </label>
          <div className="row">
            <button className="btn" disabled={busy || code.length !== 6}>{busy ? <span className="spinner" /> : <ShieldCheck size={16} />} Verify</button>
            <button type="button" className="btn ghost" onClick={send} disabled={busy}>Send a new code</button>
          </div>
        </form>
      )}
      <div ref={recaptcha} />
      {firebaseConfigured && <p className="small muted">Codes are sent by Firebase Authentication. This site is protected by reCAPTCHA.</p>}
    </div>
  );
}
