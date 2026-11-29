import { useEffect, useId, useState } from "react";

const MONTHS = ["janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre"];

/** Number of days of a month (1–12); February of a leap year has 29. */
export function daysInMonth(year: number, month: number): number {
  return new Date(Date.UTC(year, month, 0)).getUTCDate();
}

/** "YYYY-MM-DD" when the three parts form a real calendar date, otherwise "" (the form then reports it as missing). */
export function composeDate(day: string, month: string, year: string): string {
  if (!/^\d{4}$/.test(year) || !day || !month) return "";
  const y = Number(year), m = Number(month), d = Number(day);
  if (m < 1 || m > 12 || d < 1 || d > daysInMonth(y, m)) return "";
  return `${year}-${String(m).padStart(2, "0")}-${String(d).padStart(2, "0")}`;
}

const split = (value: string) => {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(value);
  return m ? { year: m[1], month: String(Number(m[2])), day: String(Number(m[3])) } : { year: "", month: "", day: "" };
};

/**
 * Date of birth as day + month + year (OBS-04): the day and month are picked from short lists and the year is typed,
 * instead of paging through a calendar decades back. The value given to the form is unchanged ("YYYY-MM-DD", or ""
 * while incomplete or impossible), so the existing checks (1900 to yesterday) and the API contract stay the same.
 */
export function BirthDateField({ label = "Date de naissance", value, onChange, error }: { label?: string; value: string; onChange: (v: string) => void; error?: string }) {
  const id = useId();
  const [parts, setParts] = useState(() => split(value));
  // A value set from outside (form reset, record loaded) replaces what is shown.
  useEffect(() => {
    if (value && value !== composeDate(parts.day, parts.month, parts.year)) setParts(split(value));
  }, [value]); // eslint-disable-line react-hooks/exhaustive-deps

  const update = (patch: Partial<typeof parts>) => {
    const next = { ...parts, ...patch };
    setParts(next);
    onChange(composeDate(next.day, next.month, next.year));
  };
  const maxDay = /^\d{4}$/.test(parts.year) && parts.month ? daysInMonth(Number(parts.year), Number(parts.month)) : 31;
  const impossible = !!(parts.day && parts.month && /^\d{4}$/.test(parts.year) && Number(parts.day) > maxDay);
  const shownError = error ?? (impossible ? `Le ${parts.day} ${MONTHS[Number(parts.month) - 1]} ${parts.year} n'existe pas.` : undefined);

  return (
    <fieldset className="field date-parts" aria-describedby={shownError ? `${id}-err` : undefined}>
      <legend>{label}</legend>
      <div className="date-parts-row">
        <label className="sr-only" htmlFor={`${id}-d`}>Jour</label>
        <select id={`${id}-d`} value={parts.day} onChange={(e) => update({ day: e.target.value })} aria-invalid={!!shownError}>
          <option value="">Jour</option>
          {Array.from({ length: 31 }, (_, i) => String(i + 1)).map((d) => <option key={d} value={d} disabled={Number(d) > maxDay}>{d}</option>)}
        </select>
        <label className="sr-only" htmlFor={`${id}-m`}>Mois</label>
        <select id={`${id}-m`} value={parts.month} onChange={(e) => update({ month: e.target.value })} aria-invalid={!!shownError}>
          <option value="">Mois</option>
          {MONTHS.map((m, i) => <option key={m} value={String(i + 1)}>{m}</option>)}
        </select>
        <label className="sr-only" htmlFor={`${id}-y`}>Année (4 chiffres)</label>
        <input id={`${id}-y`} inputMode="numeric" autoComplete="bday-year" placeholder="Année" maxLength={4} value={parts.year}
          onChange={(e) => update({ year: e.target.value.replace(/\D/g, "").slice(0, 4) })} aria-invalid={!!shownError} />
      </div>
      {shownError && <span className="error-text" id={`${id}-err`}>{shownError}</span>}
    </fieldset>
  );
}
