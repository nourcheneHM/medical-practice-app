import { t } from "../i18n";
import { useEffect, useRef, useState } from "react";
import { ShieldCheck } from "lucide-react";
import { authApi } from "../services/api/account";
import { messageFor } from "../services/errors";
import { firebaseConfigured, firebaseMessage, startPhoneVerification, type PendingVerification } from "../services/phoneAuth";

/**
 * Verification of the ACCOUNT phone (G-08): Firebase sends the SMS and checks the code, then the Firebase ID token is
 * sent to POST /auth/phone/verify with the user's Bearer token (within 5 minutes). Optional for the user.
 */
export function PhoneVerification({ phone, onVerified }: { phone: string; onVerified: () => void }) {
  const recaptcha = useRef<HTMLDivElement>(null);
  const [pending, setPending] = useState<PendingVerification | null>(null);
  const [code, setCode] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => () => pending?.cancel(), [pending]);
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  if (!firebaseConfigured) return <div className="alert info">{t("La vérification par SMS n'est pas configurée sur cette installation.")}</div>;

  async function send() {
    if (!recaptcha.current) return;
    setBusy(true);
    setError(null);
    setPending(null); // the effect above releases the previous attempt
    try {
      const started = await startPhoneVerification(phone, recaptcha.current);
      if (!mounted.current) return started.cancel(); // the screen was left while the code was being sent
      setPending(started);
      setCode("");
    } catch (e) {
      setError(firebaseMessage(e) ?? messageFor(e));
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
      const idToken = await pending.confirm(code);
      await authApi.verifyPhone(idToken);
      onVerified();
    } catch (err) {
      setError(firebaseMessage(err) ?? messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="form">
      {error && <div className="alert bad" role="alert">{error}</div>}
      {!pending ? (
        <button type="button" className="btn" onClick={send} disabled={busy || !phone}>{busy && <span className="spinner" />}{t("Recevoir un code au")} {phone}</button>
      ) : (
        <form className="form" onSubmit={confirm}>
          <div className="alert info">{t("Un code à 6 chiffres a été envoyé par SMS au")} {phone}.</div>
          <label className="field">{t("Code reçu")}
            <input inputMode="numeric" autoComplete="one-time-code" maxLength={6} value={code} onChange={(e) => setCode(e.target.value.replace(/\D/g, ""))} autoFocus />
          </label>
          <div className="row">
            <button className="btn" disabled={busy || code.length !== 6}>{busy ? <span className="spinner" /> : <ShieldCheck size={16} />} {t("Vérifier")}</button>
            <button type="button" className="btn ghost" onClick={send} disabled={busy}>{t("Renvoyer un code")}</button>
          </div>
        </form>
      )}
      <div ref={recaptcha} />
      <p className="small muted" style={{ margin: 0 }}>{t("Les codes sont envoyés par Firebase Authentication. Ce site est protégé par reCAPTCHA.")}</p>
    </div>
  );
}
