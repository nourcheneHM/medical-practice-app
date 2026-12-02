import { useId, useMemo } from "react";
import { doctorsApi } from "../services/api/people";
import { useAsync } from "../hooks/useAsync";
import { t } from "../i18n";

/** OBS-05 (approved C1): common specialties offered as suggestions; any other text stays accepted. */
export const COMMON_SPECIALTIES = [
  "Médecine générale", "Cardiologie", "Dermatologie", "Gynécologie", "Pédiatrie", "Ophtalmologie", "ORL", "Psychiatrie",
  "Radiologie", "Rhumatologie",
];
export const SPECIALTY_MAX = 100;

const key = (s: string) => s.trim().normalize("NFD").replace(/\p{Diacritic}/gu, "").toLocaleLowerCase("fr");

/**
 * The common list plus the specialties already in use, without duplicates (case and accents ignored; the common
 * spelling wins, then the first one met), sorted in French order. Blank values are ignored.
 */
export function specialtySuggestions(inUse: (string | null | undefined)[]): string[] {
  const seen = new Map<string, string>();
  for (const s of [...COMMON_SPECIALTIES, ...inUse]) {
    if (!s || !s.trim()) continue;
    const k = key(s);
    if (!seen.has(k)) seen.set(k, s.trim());
  }
  return [...seen.values()].sort((a, b) => a.localeCompare(b, "fr"));
}

/**
 * Specialty input with suggestions (OBS-05): a native datalist, so typing stays free and keyboard-accessible. The
 * specialties in use come from GET /doctors (readable by every signed-in role); if it fails, the common list remains.
 */
export function SpecialtyField({ value, onChange, label = t("Spécialité"), error }: { value: string; onChange: (v: string) => void; label?: string; error?: string }) {
  const id = useId();
  const doctors = useAsync(() => doctorsApi.list(), []);
  const suggestions = useMemo(() => specialtySuggestions((doctors.data ?? []).map((d) => d.specialty)), [doctors.data]);
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <span className="hint" id={`${id}-hint`}>{t("Choisissez une proposition ou saisissez librement (")}{SPECIALTY_MAX} {t("caractères max.).")}</span>
      <input id={id} list={`${id}-list`} maxLength={SPECIALTY_MAX} value={value} onChange={(e) => onChange(e.target.value)} placeholder={t("Médecine générale")}
        autoComplete="off" aria-describedby={`${id}-hint`} aria-invalid={!!error} data-testid="specialty-input" />
      <datalist id={`${id}-list`} data-testid="specialty-suggestions">
        {suggestions.map((s) => <option key={s} value={s} />)}
      </datalist>
      {error && <span className="error-text">{error}</span>}
    </div>
  );
}
