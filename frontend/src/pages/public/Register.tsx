import { useState } from "react";
import { Link } from "react-router-dom";
import { MailCheck } from "lucide-react";
import { authApi, type RegisterInput } from "../../services/api/account";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle } from "../../hooks/useAsync";
import { Field } from "../../components/ui";
import { PasswordField } from "../../components/forms";
import { DateField } from "../../components/DateField";
import { addDays, isValidE164, nameProblem, passwordProblem, toE164, todayKey } from "../../utils/format";
import { t } from "../../i18n";

type Form = { firstName: string; lastName: string; email: string; birthDate: string; phone: string; password: string; consent: boolean };

/** Client-side checks mirror the backend rules (api-phase1.md); the backend checks again. */
export function validateRegistration(f: Form): Record<string, string> {
  const errors: Record<string, string> = {};
  const fn = nameProblem(f.firstName);
  if (fn) errors.firstName = fn;
  const ln = nameProblem(f.lastName);
  if (ln) errors.lastName = ln;
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(f.email.trim()) || f.email.length > 254) errors.email = t("Adresse e-mail invalide.");
  if (!f.birthDate || f.birthDate < "1900-01-01" || f.birthDate >= todayKey()) errors.birthDate = t("Date de naissance invalide.");
  if (f.phone.trim() && !isValidE164(toE164(f.phone))) errors.phone = t("Numéro invalide (format international, ex. +216 20 123 456).");
  const pw = passwordProblem(f.password);
  if (pw) errors.password = pw;
  if (!f.consent) errors.consent = t("Vous devez accepter la politique de confidentialité.");
  return errors;
}

export function Register() {
  useDocumentTitle(t("Créer un compte"));
  const [form, setForm] = useState<Form>({ firstName: "", lastName: "", email: "", birthDate: "", phone: "", password: "", consent: false });
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState(false);
  const set = <K extends keyof Form>(k: K, v: Form[K]) => setForm((f) => ({ ...f, [k]: v }));

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    const found = validateRegistration(form);
    setErrors(found);
    if (Object.keys(found).length) return;
    setBusy(true);
    setError(null);
    const input: RegisterInput = {
      email: form.email.trim(), password: form.password, firstName: form.firstName.trim(), lastName: form.lastName.trim(),
      birthDate: form.birthDate, phone: form.phone.trim() ? toE164(form.phone) : undefined, consent: true,
    };
    try {
      await authApi.register(input);
      setDone(true);
    } catch (err) {
      if (err instanceof ApiError && Object.keys(err.fieldErrors).length) setErrors(err.fieldErrors);
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  if (done) {
    return (
      <div className="auth-wrap">
        <div className="card pad auth-card form">
          <MailCheck size={34} color="var(--p)" />
          <h1>{t("Vérifiez votre boîte mail")}</h1>
          <p>{t("Si l'adresse")} <b>{form.email}</b> {t("peut être utilisée, un e-mail de confirmation vient d'être envoyé. Cliquez sur le lien qu'il contient pour activer votre compte (valable 24 heures).")}</p>
          <p className="muted small">{t("Le cabinet rattache ensuite votre compte à votre dossier patient. Vous pourrez vérifier votre numéro de téléphone depuis « Mon compte ».")}</p>
          <Link to="/login" className="btn secondary">{t("Aller à la connexion")}</Link>
        </div>
      </div>
    );
  }

  const input = (k: "firstName" | "lastName" | "email" | "phone", props: React.InputHTMLAttributes<HTMLInputElement> = {}) => (
    <input value={form[k]} onChange={(e) => set(k, e.target.value)} aria-invalid={!!errors[k]} {...props} />
  );

  return (
    <div className="auth-wrap">
      <form className="card pad auth-card form" onSubmit={submit} noValidate style={{ maxWidth: 580 }}>
        <div>
          <h1>{t("Créer un compte patient")}</h1>
          <p className="muted">{t("Les comptes du personnel sont créés par l'administrateur.")}</p>
        </div>
        {error && <div className="alert bad" role="alert">{error}</div>}
        <div className="form-grid">
          <Field label={t("Prénom")} error={errors.firstName}>{input("firstName", { autoComplete: "given-name" })}</Field>
          <Field label={t("Nom")} error={errors.lastName}>{input("lastName", { autoComplete: "family-name" })}</Field>
        </div>
        <Field label={t("Adresse e-mail")} error={errors.email}>{input("email", { type: "email", autoComplete: "email" })}</Field>
        <div className="form-grid">
          <DateField label={t("Date de naissance")} birth min="1900-01-01" max={addDays(todayKey(), -1)} value={form.birthDate} onChange={(v) => set("birthDate", v)} error={errors.birthDate} />
          <Field label={t("Téléphone (facultatif)")} error={errors.phone}>{input("phone", { type: "tel", autoComplete: "tel", placeholder: "+216 20 123 456" })}</Field>
        </div>
        <PasswordField label={t("Mot de passe")} hint={t("10 à 128 caractères, avec au moins une lettre et un chiffre.")} error={errors.password}
          autoComplete="new-password" value={form.password} onChange={(v) => set("password", v)} />
        <label className="check">
          <input type="checkbox" checked={form.consent} onChange={(e) => set("consent", e.target.checked)} aria-invalid={!!errors.consent} />
          <span>{t("J'ai lu et j'accepte la")} <Link to="/privacy" target="_blank">{t("politique de confidentialité")}</Link> {t(": le cabinet traite mes données personnelles et de santé pour assurer mes soins.")}</span>
        </label>
        {errors.consent && <span className="error-text">{errors.consent}</span>}
        <button className="btn block" disabled={busy}>{busy && <span className="spinner" />}{t("Créer mon compte")}</button>
        <p className="small muted">{t("Déjà inscrit ?")} <Link to="/login">{t("Se connecter")}</Link></p>
      </form>
    </div>
  );
}
