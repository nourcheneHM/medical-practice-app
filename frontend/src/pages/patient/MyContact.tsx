import { useState } from "react";
import { Link } from "react-router-dom";
import { Pencil } from "lucide-react";
import { patientsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { Field, KeyValue, Loading } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import type { PatientOwnView } from "../../types/domain";
import { fmtLocalDate, isValidE164, toE164 } from "../../utils/format";
import { t } from "../../i18n";

/**
 * G-15: the patient's own contact details (GET/PUT /patients/me). This phone is the PATIENT-FILE phone the practice uses
 * to contact the patient: never verified, independent of the account phone (decision B-02).
 */
export function MyContact() {
  useDocumentTitle(t("Mes coordonnées"));
  const toast = useToast();
  const file = useAsync(() => patientsApi.me(), []);
  const [editing, setEditing] = useState(false);
  const p = file.data;
  return (
    <div className="pub-main">
      <div className="page-head"><div><h1>{t("Mes coordonnées")}</h1><div className="sub">{t("Les informations que le cabinet utilise pour vous contacter. Vos nom, prénom, date de naissance et e-mail sont corrigés par le cabinet.")}</div></div></div>
      {file.loading && <Loading />}
      {file.error && <PatientError error={file.error} onRetry={file.reload} />}
      {p && (
        <div className="grid cols-2" style={{ alignItems: "start" }}>
          <div className="card">
            <div className="card-head"><h2>{t("Dossier")} {p.fileNumber}</h2><div className="spacer" />{!editing && <button className="btn secondary small" onClick={() => setEditing(true)}><Pencil size={14} /> {t("Modifier mes coordonnées")}</button>}</div>
            <div className="pad" style={{ paddingTop: 4 }}>
              {editing ? (
                <ContactForm patient={p} onCancel={() => setEditing(false)} onSaved={(np) => { file.setData(np); setEditing(false); toast(t("Coordonnées enregistrées.")); }} />
              ) : (
                <KeyValue items={[
                  [t("Nom"), `${p.firstName} ${p.lastName}`],
                  [t("Date de naissance"), fmtLocalDate(p.birthDate)],
                  ["E-mail", p.email ?? "-"],
                  [t("Téléphone de contact"), p.phone ?? "-"],
                  [t("Adresse"), [p.addressLine, [p.postalCode, p.city].filter(Boolean).join(" ")].filter(Boolean).join(", ") || "-"],
                ]} />
              )}
            </div>
          </div>
          <div className="card pad form">
            <h2>{t("Deux numéros distincts")}</h2>
            <p className="muted" style={{ margin: 0 }}>{t("Le")} <b>{t("téléphone de contact")}</b> {t("ci-contre sert au cabinet pour vous joindre. Le")} <b>{t("téléphone de votre compte")}</b>{t(", vérifié par SMS, se modifie dans")} <Link to="/account">{t("Mon compte")}</Link>{t(". Modifier l'un ne change jamais l'autre.")}</p>
          </div>
        </div>
      )}
    </div>
  );
}

function ContactForm({ patient, onCancel, onSaved }: { patient: PatientOwnView; onCancel: () => void; onSaved: (p: PatientOwnView) => void }) {
  const [phone, setPhone] = useState(patient.phone ?? "");
  const [addressLine, setAddress] = useState(patient.addressLine ?? "");
  const [city, setCity] = useState(patient.city ?? "");
  const [postalCode, setPostal] = useState(patient.postalCode ?? "");
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function save(e: React.FormEvent) {
    e.preventDefault();
    if (phone.trim() && !isValidE164(toE164(phone))) return setErrors({ phone: t("Numéro invalide (format international, ex. +216 20 123 456).") });
    setBusy(true);
    setError(null);
    setErrors({});
    const clean = (s: string) => (s.trim() ? s.trim() : null);
    try {
      onSaved(await patientsApi.updateMe({ phone: phone.trim() ? toE164(phone) : null, addressLine: clean(addressLine), city: clean(city), postalCode: clean(postalCode) }));
    } catch (err) {
      if (err instanceof ApiError) setErrors(err.fieldErrors);
      setError(messageFor(err));
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="form" onSubmit={save} noValidate>
      {error && <div className="alert bad" role="alert">{error}</div>}
      <Field label={t("Téléphone de contact")} hint={t("Ce numéro sert au cabinet pour vous contacter. Le téléphone de votre compte se modifie dans Mon compte.")} error={errors.phone}>
        <input type="tel" autoComplete="tel" value={phone} onChange={(e) => setPhone(e.target.value)} placeholder="+216 20 123 456" />
      </Field>
      <Field label={t("Adresse")} error={errors.addressLine}><input autoComplete="street-address" maxLength={200} value={addressLine} onChange={(e) => setAddress(e.target.value)} /></Field>
      <div className="form-grid">
        <Field label={t("Code postal")} error={errors.postalCode}><input autoComplete="postal-code" maxLength={20} value={postalCode} onChange={(e) => setPostal(e.target.value)} /></Field>
        <Field label={t("Ville")} error={errors.city}><input autoComplete="address-level2" maxLength={100} value={city} onChange={(e) => setCity(e.target.value)} /></Field>
      </div>
      <div className="row">
        <button className="btn" disabled={busy}>{busy && <span className="spinner" />}{t("Enregistrer")}</button>
        <button type="button" className="btn secondary" onClick={onCancel} disabled={busy}>{t("Annuler")}</button>
      </div>
    </form>
  );
}
