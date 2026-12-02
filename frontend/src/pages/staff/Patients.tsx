import { useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { Search, UserPlus } from "lucide-react";
import { doctorsApi, patientsApi } from "../../services/api/people";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useDocumentTitle, usePaged } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { Empty, ErrorBox, Field, Loading, Modal, PageHeader, Pager } from "../../components/ui";
import { DateField } from "../../components/DateField";
import type { PatientInput, PatientSecretaryView } from "../../types/domain";
import { addDays, age, fmtLocalDate, isValidE164, nameProblem, toE164, todayKey } from "../../utils/format";
import { t } from "../../i18n";

export function Patients() {
  useDocumentTitle(t("Patients"));
  const { user } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const isSecretary = user?.role === "SECRETARY";
  const [q, setQ] = useState(((location.state as { q?: string } | null)?.q ?? "").trim());
  const [archived, setArchived] = useState(false);
  const [creating, setCreating] = useState(false);
  const list = usePaged(
    (page) => (isSecretary ? patientsApi.list({ q: q.trim() || undefined, active: !archived, page, size: 20 }) : doctorsApi.myPatients({ q: q.trim() || undefined, page, size: 20 })),
    [q, archived, isSecretary],
  );

  return (
    <div>
      <PageHeader title={t("Patients")} sub={isSecretary ? t("Dossiers administratifs du cabinet. Aucun contenu médical ici.") : t("Les patients que vous suivez (attribution ou rendez-vous).")}
        actions={isSecretary && <button className="btn" onClick={() => setCreating(true)}><UserPlus size={16} /> {t("Nouveau patient")}</button>} />
      <div className="card">
        <div className="card-head">
          <div className="input-icon" style={{ flex: 1, maxWidth: 420 }}><Search size={15} /><input value={q} onChange={(e) => setQ(e.target.value)} placeholder={isSecretary ? t("Nom, n° de dossier, téléphone, e-mail…") : t("Nom ou n° de dossier…")} aria-label={t("Rechercher")} /></div>
          {isSecretary && (
            <div className="tabs">
              <button className={!archived ? "on" : ""} onClick={() => setArchived(false)}>{t("Actifs")}</button>
              <button className={archived ? "on" : ""} onClick={() => setArchived(true)}>{t("Archivés")}</button>
            </div>
          )}
        </div>
        {list.loading && !list.data && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.content.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>{t("Patient")}</th><th>{t("Dossier")}</th><th>{t("Naissance")}</th>{isSecretary && <><th>{t("Téléphone")}</th><th>{t("Compte en ligne")}</th></>}</tr></thead>
              <tbody>
                {list.data.content.map((p) => (
                  <tr key={p.id} className="clickable" onClick={() => navigate(`/app/patients/${p.id}`)}>
                    <td className="strong">{p.lastName.toUpperCase()} {p.firstName}</td>
                    <td className="num">{p.fileNumber}</td>
                    <td>{fmtLocalDate(p.birthDate)} <span className="small muted">{t("({n} ans)", { n: age(p.birthDate) })}</span></td>
                    {isSecretary && <><td className="muted">{(p as PatientSecretaryView).phone ?? "-"}</td><td>{(p as PatientSecretaryView).linked ? <span className="chip c-ok">{t("Oui")}</span> : <span className="chip c-grey">{t("Non")}</span>}</td></>}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty text={q ? t("Aucun patient ne correspond.") : t("Aucun patient.")} />)}
        {list.data && <Pager {...list.data} onPage={list.setPage} />}
      </div>
      {creating && <PatientForm onClose={() => setCreating(false)} onSaved={(p) => { setCreating(false); navigate(`/app/patients/${p.id}`); }} />}
    </div>
  );
}

type FormState = { firstName: string; lastName: string; birthDate: string; phone: string; email: string; addressLine: string; city: string; postalCode: string };

/** Create (with the mandatory consent box) or edit a patient file (SECRETARY). 409 DUPLICATE_PATIENT asks before resending with confirmDuplicate. */
export function PatientForm({ patient, onClose, onSaved }: { patient?: PatientSecretaryView; onClose: () => void; onSaved: (p: PatientSecretaryView) => void }) {
  const toast = useToast();
  const [f, setF] = useState<FormState>({
    firstName: patient?.firstName ?? "", lastName: patient?.lastName ?? "", birthDate: patient?.birthDate ?? "", phone: patient?.phone ?? "",
    email: patient?.email ?? "", addressLine: patient?.addressLine ?? "", city: patient?.city ?? "", postalCode: patient?.postalCode ?? "",
  });
  const [consent, setConsent] = useState(false);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [duplicates, setDuplicates] = useState<string[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const set = (k: keyof FormState) => (e: React.ChangeEvent<HTMLInputElement>) => setF({ ...f, [k]: e.target.value });

  async function save(confirmDuplicate = false) {
    const found: Record<string, string> = {};
    const fn = nameProblem(f.firstName), ln = nameProblem(f.lastName);
    if (fn) found.firstName = fn;
    if (ln) found.lastName = ln;
    if (!f.birthDate || f.birthDate < "1900-01-01" || f.birthDate >= todayKey()) found.birthDate = t("Date de naissance invalide.");
    if (f.phone.trim() && !isValidE164(toE164(f.phone))) found.phone = t("Numéro invalide (format international).");
    if (!patient && !consent) found.consentRecorded = t("Le consentement du patient est obligatoire.");
    setErrors(found);
    if (Object.keys(found).length) return;
    const clean = (s: string) => (s.trim() ? s.trim() : null);
    const input: PatientInput = {
      firstName: f.firstName.trim(), lastName: f.lastName.trim(), birthDate: f.birthDate, phone: f.phone.trim() ? toE164(f.phone) : null,
      email: clean(f.email), addressLine: clean(f.addressLine), city: clean(f.city), postalCode: clean(f.postalCode), confirmDuplicate: confirmDuplicate || undefined,
    };
    setBusy(true);
    setError(null);
    try {
      const saved = patient ? await patientsApi.update(patient.id, input) : await patientsApi.create({ ...input, consentRecorded: true });
      toast(patient ? t("Dossier mis à jour.") : t("Dossier {file} créé.", { file: saved.fileNumber }));
      onSaved(saved);
    } catch (err) {
      if (err instanceof ApiError && err.code === "DUPLICATE_PATIENT") setDuplicates((err.extra.duplicateFileNumbers as string[] | undefined) ?? []);
      else {
        if (err instanceof ApiError) setErrors(err.fieldErrors);
        setError(messageFor(err));
      }
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={patient ? t("Modifier le dossier {file}", { file: patient.fileNumber }) : t("Nouveau dossier patient")} wide onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>{t("Annuler")}</button><button className="btn" onClick={() => save()} disabled={busy}>{busy && <span className="spinner" />}{patient ? t("Enregistrer") : t("Créer le dossier")}</button></>
    }>
      <div className="form">
        {error && <div className="alert bad" role="alert">{error}</div>}
        {duplicates && (
          <div className="alert warn" role="alert">
            <div>
              <b>{t("Un dossier existe déjà avec les mêmes nom, prénom et date de naissance")}{duplicates.length ? ` : ${duplicates.join(", ")}` : ""}.</b>
              <div>{t("Est-ce bien une autre personne ?")}</div>
              <div className="row" style={{ marginTop: 8 }}>
                <button className="btn small" onClick={() => { setDuplicates(null); save(true); }} disabled={busy}>{t("Oui, c'est une autre personne")}</button>
                <button className="btn secondary small" onClick={() => setDuplicates(null)}>{t("Non, vérifier")}</button>
              </div>
            </div>
          </div>
        )}
        <div className="form-grid">
          <Field label={t("Prénom")} error={errors.firstName}><input value={f.firstName} onChange={set("firstName")} /></Field>
          <Field label={t("Nom")} error={errors.lastName}><input value={f.lastName} onChange={set("lastName")} /></Field>
          <DateField label={t("Date de naissance")} birth min="1900-01-01" max={addDays(todayKey(), -1)} value={f.birthDate} onChange={(v) => setF((prev) => ({ ...prev, birthDate: v }))} error={errors.birthDate} />
          <Field label={t("Téléphone de contact")} error={errors.phone}><input type="tel" value={f.phone} onChange={set("phone")} placeholder="+216 20 123 456" /></Field>
          <Field label={t("E-mail")} error={errors.email}><input type="email" maxLength={254} value={f.email} onChange={set("email")} /></Field>
          <Field label={t("Adresse")} error={errors.addressLine}><input maxLength={200} value={f.addressLine} onChange={set("addressLine")} /></Field>
          <Field label={t("Code postal")} error={errors.postalCode}><input maxLength={20} value={f.postalCode} onChange={set("postalCode")} /></Field>
          <Field label={t("Ville")} error={errors.city}><input maxLength={100} value={f.city} onChange={set("city")} /></Field>
        </div>
        {!patient && (
          <>
            <label className="check"><input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} /> <span><b>{t("Le patient a donné son consentement")}</b> {t("au traitement de ses données personnelles et de santé.")}</span></label>
            {errors.consentRecorded && <span className="error-text">{errors.consentRecorded}</span>}
          </>
        )}
      </div>
    </Modal>
  );
}
