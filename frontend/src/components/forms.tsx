import { t } from "../i18n";
import { useEffect, useId, useState, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { useNavigate } from "react-router-dom";
import { Check, Eye, EyeOff, X } from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { ConfirmDialog } from "./ui";

/**
 * Password field with a show/hide button (OBS-02, OBS-16). The label is a real <label for>, not a wrapper, so the
 * button's name never becomes part of the field's name. Showing the value only changes the input type: nothing is
 * stored or sent differently, and the value is hidden again when the field is left empty.
 */
export function PasswordField({ label, hint, error, value, onChange, autoComplete, testId, footer }: {
  label: string; hint?: ReactNode; error?: string; value: string; onChange: (v: string) => void;
  autoComplete: "current-password" | "new-password"; testId?: string; footer?: ReactNode;
}) {
  const id = useId();
  const [shown, setShown] = useState(false);
  useEffect(() => { if (!value) setShown(false); }, [value]);
  const described = [hint ? `${id}-hint` : "", error ? `${id}-error` : ""].filter(Boolean).join(" ") || undefined;
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      {hint && <span className="hint" id={`${id}-hint`}>{hint}</span>}
      <div className="pw-wrap">
        <input id={id} type={shown ? "text" : "password"} autoComplete={autoComplete} value={value} onChange={(e) => onChange(e.target.value)}
          aria-invalid={!!error} aria-describedby={described} spellCheck={false} autoCapitalize="off" data-testid={testId} />
        <button type="button" className="pw-toggle" onClick={() => setShown((s) => !s)} aria-pressed={shown}
          aria-label={shown ? t("Masquer : {label}", { label }) : t("Afficher : {label}", { label })} title={shown ? t("Masquer le mot de passe") : t("Afficher le mot de passe")}>
          {shown ? <EyeOff size={16} /> : <Eye size={16} />}
        </button>
      </div>
      {footer}
      {error && <span className="error-text" id={`${id}-error`}>{error}</span>}
    </div>
  );
}

/** Live confirmation feedback (OBS-17): says whether the two values match, never what they contain. */
export function PasswordMatch({ password, confirm }: { password: string; confirm: string }) {
  if (!confirm) return null;
  const same = password === confirm;
  return (
    <span className={`pw-match ${same ? "ok" : "bad"}`} role="status" aria-live="polite" data-testid="password-match">
      {same ? <Check size={14} /> : <X size={14} />}
      {same ? t("Les deux mots de passe correspondent.") : t("Les deux mots de passe ne correspondent pas.")}
    </span>
  );
}

/**
 * Live password rules (OBS-14): the same rules as utils/format passwordProblem and the backend (10–128 characters, a
 * letter, a digit), plus "different from the current one" when it is known. Says which rule is met, never the value.
 */
export function passwordRules(password: string, current?: string): { label: string; ok: boolean }[] {
  const length = [...password].length;   // Unicode code points, as the backend counts them
  const rules = [
    { label: t("10 à 128 caractères"), ok: length >= 10 && length <= 128 },
    { label: t("Au moins une lettre"), ok: /\p{L}/u.test(password) },
    { label: t("Au moins un chiffre"), ok: /\p{Nd}/u.test(password) },
  ];
  if (current !== undefined) rules.push({ label: t("Différent du mot de passe actuel"), ok: password.length > 0 && password !== current });
  return rules;
}

export function PasswordRules({ password, current }: { password: string; current?: string }) {
  if (!password) return null;
  const rules = passwordRules(password, current);
  return (
    <ul className="pw-rules" aria-label={t("Règles du mot de passe")} data-testid="password-rules">
      {rules.map((r) => (
        <li key={r.label} className={r.ok ? "ok" : "todo"}>
          {r.ok ? <Check size={13} aria-hidden="true" /> : <X size={13} aria-hidden="true" />}
          <span>{r.label}</span>
          <span className="sr-only">{r.ok ? t(" : respectée") : t(" : pas encore respectée")}</span>
        </li>
      ))}
    </ul>
  );
}

/** Where every logout lands (OBS-03): the public home page, for patients and staff alike. */
export const LOGOUT_DESTINATION = "/";

/**
 * Logout with a confirmation (OBS-01). `render` draws the trigger, so each layout keeps its own button style.
 * Only the explicit logout asks: an ended or expired session still goes straight to the login page.
 */
export function LogoutAction({ render }: { render: (open: () => void) => ReactNode }) {
  const { logout } = useAuth();
  const navigate = useNavigate();
  const [asking, setAsking] = useState(false);
  return (
    <>
      {render(() => setAsking(true))}
      {/* Portal: the trigger sits in the sidebar or header, whose button styles must not reach the dialog. */}
      {asking && createPortal(
        <ConfirmDialog title={t("Se déconnecter ?")} confirmLabel={t("Se déconnecter")} cancelLabel={t("Rester connecté")}
          message={t("Vous devrez saisir à nouveau votre adresse e-mail et votre mot de passe pour revenir.")}
          onCancel={() => setAsking(false)}
          onConfirm={() => { setAsking(false); logout(); navigate(LOGOUT_DESTINATION, { replace: true }); }} />,
        document.body,
      )}
    </>
  );
}

/** Seconds between two e-mails of the same kind (backend `resend-cooldown-seconds`, application.yml). */
export const RESEND_COOLDOWN_SECONDS = 60;

/** Countdown after a send (OBS-11): `start()` begins it, `left` is the number of seconds still to wait. */
export function useCooldown(seconds = RESEND_COOLDOWN_SECONDS) {
  const [until, setUntil] = useState<number | null>(null);
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (until === null) return;
    const t = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(t);
  }, [until]);
  const left = until === null ? 0 : Math.max(0, Math.ceil((until - now) / 1000));
  return {
    left,
    start: () => { const t = Date.now(); setNow(t); setUntil(t + seconds * 1000); },
  };
}

/**
 * Neutral explanation shown after any e-mail request (OBS-11). It is the same whether or not an account exists and
 * whether or not an e-mail actually left, so it reveals nothing; it only tells why a second e-mail may not arrive.
 */
export function ResendNote({ left }: { left: number }) {
  return (
    <p className="small muted" style={{ margin: 0 }} data-testid="resend-note">
      {t("Pour éviter les envois répétés, un nouvel e-mail n'est envoyé que")} {RESEND_COOLDOWN_SECONDS} {t("secondes après le précédent : une demande plus rapprochée est ignorée.")}
      {left > 0 ? ` ${t("Vous pourrez redemander un e-mail dans {s} s.", { s: left })}` : t(" Vous pouvez redemander un e-mail si rien n'est arrivé (pensez à vérifier les indésirables).")}
    </p>
  );
}
