import { getLocale, t } from "../i18n";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { CalendarDays, ChevronLeft, ChevronRight } from "lucide-react";
import { addDays, isoWeekday, todayKey } from "../utils/format";

/*
 * OBS-27: one date field for the whole application. The date is typed as jj/mm/aaaa (the slashes are added while
 * typing) or picked in a French calendar (Monday first, keyboard, « Aujourd'hui »). The value exchanged with the forms
 * and the API is unchanged: "YYYY-MM-DD", or "" while the text is incomplete, impossible or outside min/max.
 * Dates are calendar dates (no time zone); « today » is the practice's day (Africa/Tunis). No date library is added:
 * the arithmetic works on YYYY-MM-DD keys at noon UTC, like utils/format.
 */

/** Month names in the interface language (French: « janvier »…). */
const monthNames = () => Array.from({ length: 12 }, (_, i) => new Intl.DateTimeFormat(getLocale(), { month: "long", timeZone: "UTC" }).format(Date.UTC(2024, i, 15)));
/** [short, long] weekday names, Monday first (French: « lun. », « lundi »). 1 January 2024 was a Monday. */
const weekdayNames = () => Array.from({ length: 7 }, (_, i) => (["short", "long"] as const).map((weekday) =>
  new Intl.DateTimeFormat(getLocale(), { weekday, timeZone: "UTC" }).format(Date.UTC(2024, 0, 1 + i))));

const pad = (n: number) => String(n).padStart(2, "0");
const daysIn = (y: number, m: number) => new Date(Date.UTC(y, m, 0)).getUTCDate();

/** Digits typed → "jj/mm/aaaa" with the slashes inserted (at most 8 digits). */
export function maskDate(text: string): string {
  const d = text.replace(/\D/g, "").slice(0, 8);
  if (d.length <= 2) return d;
  if (d.length <= 4) return `${d.slice(0, 2)}/${d.slice(2)}`;
  return `${d.slice(0, 2)}/${d.slice(2, 4)}/${d.slice(4)}`;
}

/** "02/04/1990" → "1990-04-02"; null for anything that is not a real calendar date. */
export function parseFrDate(text: string): string | null {
  const m = /^(\d{2})\/(\d{2})\/(\d{4})$/.exec(text.trim());
  if (!m) return null;
  const [d, mo, y] = [Number(m[1]), Number(m[2]), Number(m[3])];
  if (y < 1000 || mo < 1 || mo > 12 || d < 1 || d > daysIn(y, mo)) return null;
  return `${m[3]}-${m[2]}-${m[1]}`;
}

/** "1990-04-02" → "02/04/1990" ("" for anything else). */
export function formatFrDate(key: string): string {
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(key);
  return m ? `${m[3]}/${m[2]}/${m[1]}` : "";
}

/** Long French label of a date key, e.g. "lundi 2 avril 1990" (for screen readers and messages). */
export function longFrDate(key: string): string {
  const [y, m, d] = key.split("-").map(Number);
  return new Intl.DateTimeFormat(getLocale(), { weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "UTC" }).format(Date.UTC(y, m - 1, d));
}

/** The 6 × 7 days shown for a month, Monday first (days of the neighbouring months included). */
export function monthGrid(year: number, month: number): string[] {
  const first = `${year}-${pad(month)}-01`;
  const start = addDays(first, 1 - isoWeekday(first));
  return Array.from({ length: 42 }, (_, i) => addDays(start, i));
}

const shiftMonth = (key: string, months: number) => {
  const [y, m, d] = key.split("-").map(Number);
  const total = y * 12 + (m - 1) + months;
  const ny = Math.floor(total / 12), nm = (total % 12) + 1;
  return `${ny}-${pad(nm)}-${pad(Math.min(d, daysIn(ny, nm)))}`;
};
const clamp = (key: string, min?: string, max?: string) => (min && key < min ? min : max && key > max ? max : key);

export function DateField({ label, value, onChange, min, max, error, hint, birth = false, testId }: {
  label: string; value: string; onChange: (v: string) => void; min?: string; max?: string; error?: string; hint?: string;
  /** Date of birth: the calendar starts on a past year and the year list goes back to 1900. */
  birth?: boolean; testId?: string;
}) {
  const id = useId();
  const [text, setText] = useState(formatFrDate(value));
  const [touched, setTouched] = useState(false);
  const [open, setOpen] = useState(false);
  const wrapRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLInputElement>(null);

  // A value set from outside (reset, record loaded) replaces the text; the value this field just sent does not, so an
  // incomplete or out-of-range text (sent as "") stays on screen with its message.
  const emitted = useRef(value);
  useEffect(() => {
    if (value === emitted.current) return;
    emitted.current = value;
    setText(formatFrDate(value));
  }, [value]);
  const emit = (v: string) => { emitted.current = v; onChange(v); };

  const parsed = parseFrDate(text);
  const outOfRange = !!parsed && ((min && parsed < min) || (max && parsed > max));
  const ownError = !text ? undefined
    : text.length === 10 && !parsed ? t("Cette date n'existe pas.")
      : outOfRange ? (min && parsed! < min ? t("La date doit être au plus tôt le {date}.", { date: formatFrDate(min) }) : t("La date doit être au plus tard le {date}.", { date: formatFrDate(max!) }))
        : touched && text.length < 10 ? t("Format attendu : jj/mm/aaaa.")
          : undefined;
  const shownError = error ?? ownError;

  const type = (raw: string) => {
    const masked = maskDate(raw);
    setText(masked);
    const p = parseFrDate(masked);
    emit(p && !((min && p < min) || (max && p > max)) ? p : "");
  };
  const pick = (key: string) => {
    setText(formatFrDate(key));
    setTouched(false);
    emit(key);
    setOpen(false);
    inputRef.current?.focus();
  };

  // Outside click closes the calendar.
  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => { if (!wrapRef.current?.contains(e.target as Node)) setOpen(false); };
    document.addEventListener("mousedown", onDown);
    return () => document.removeEventListener("mousedown", onDown);
  }, [open]);

  const described = [hint ? `${id}-hint` : "", shownError ? `${id}-err` : "", `${id}-fmt`].filter(Boolean).join(" ");
  return (
    <div className="field date-field" ref={wrapRef}>
      <label htmlFor={id}>{label}</label>
      {hint && <span className="hint" id={`${id}-hint`}>{hint}</span>}
      <div className="date-input">
        <input ref={inputRef} id={id} inputMode="numeric" autoComplete={birth ? "bday" : "off"} placeholder={t("jj/mm/aaaa")} maxLength={10}
          value={text} onChange={(e) => type(e.target.value)} onBlur={() => setTouched(true)}
          onKeyDown={(e) => { if (e.altKey && e.key === "ArrowDown") { e.preventDefault(); setOpen(true); } }}
          aria-invalid={!!shownError} aria-describedby={described} data-testid={testId} />
        <button type="button" className="date-btn" onClick={() => setOpen((o) => !o)} aria-haspopup="dialog" aria-expanded={open}
          aria-label={t("Choisir dans le calendrier : {label}", { label })} title={t("Ouvrir le calendrier")}><CalendarDays size={16} /></button>
      </div>
      <span className="sr-only" id={`${id}-fmt`}>{t("Format jj/mm/aaaa. Alt + flèche bas ouvre le calendrier.")}</span>
      {shownError && <span className="error-text" id={`${id}-err`}>{shownError}</span>}
      {open && (
        <Calendar label={label} selected={parsed && !outOfRange ? parsed : ""} min={min} max={max} birth={birth}
          onPick={pick} onClose={() => { setOpen(false); inputRef.current?.focus(); }} />
      )}
    </div>
  );
}

/** The calendar of DateField: a dialog with month/year lists and a keyboard-navigable grid of days. */
function Calendar({ label, selected, min, max, birth, onPick, onClose }: {
  label: string; selected: string; min?: string; max?: string; birth: boolean; onPick: (key: string) => void; onClose: () => void;
}) {
  const today = todayKey();
  const start = selected || clamp(birth ? `${Number(today.slice(0, 4)) - 30}-01-01` : today, min, max);
  const [focus, setFocus] = useState(start);
  const gridRef = useRef<HTMLTableElement>(null);
  const moved = useRef(false);
  const [y, m] = focus.split("-").map(Number);
  const days = monthGrid(y, m);
  const minYear = min ? Number(min.slice(0, 4)) : birth ? 1900 : Number(today.slice(0, 4)) - 10;
  const maxYear = max ? Number(max.slice(0, 4)) : Number(today.slice(0, 4)) + 10;
  const years = Array.from({ length: maxYear - minYear + 1 }, (_, i) => maxYear - i);
  const disabled = (key: string) => (!!min && key < min) || (!!max && key > max);

  // Keep the keyboard focus on the focused day once the user navigates.
  useEffect(() => {
    if (!moved.current) return;
    gridRef.current?.querySelector<HTMLButtonElement>(`button[data-day="${focus}"]`)?.focus();
  }, [focus]);
  useEffect(() => {
    gridRef.current?.querySelector<HTMLButtonElement>(`button[data-day="${start}"]`)?.focus();
  }, []); // eslint-disable-line react-hooks/exhaustive-deps

  const go = (key: string) => { moved.current = true; setFocus(clamp(key, min, max)); };
  const onKey = (e: KeyboardEvent<HTMLTableElement>) => {
    const moves: Record<string, () => string> = {
      ArrowLeft: () => addDays(focus, -1), ArrowRight: () => addDays(focus, 1), ArrowUp: () => addDays(focus, -7), ArrowDown: () => addDays(focus, 7),
      Home: () => addDays(focus, 1 - isoWeekday(focus)), End: () => addDays(focus, 7 - isoWeekday(focus)),
      PageUp: () => shiftMonth(focus, e.shiftKey ? -12 : -1), PageDown: () => shiftMonth(focus, e.shiftKey ? 12 : 1),
    };
    if (moves[e.key]) { e.preventDefault(); go(moves[e.key]()); }
  };

  return (
    <div className="calendar" role="dialog" aria-modal="false" aria-label={`Calendrier : ${label}`}
      onKeyDown={(e) => { if (e.key === "Escape") { e.stopPropagation(); onClose(); } }}>
      <div className="calendar-head">
        <button type="button" className="iconbtn" onClick={() => go(shiftMonth(focus, -1))} aria-label={t("Mois précédent")}><ChevronLeft size={16} /></button>
        <select value={m} onChange={(e) => go(`${y}-${pad(Number(e.target.value))}-${pad(Math.min(Number(focus.slice(8)), daysIn(y, Number(e.target.value))))}`)} aria-label={t("Mois")}>
          {monthNames().map((name, i) => <option key={name} value={i + 1}>{name}</option>)}
        </select>
        <select value={y} onChange={(e) => go(`${e.target.value}-${pad(m)}-${pad(Math.min(Number(focus.slice(8)), daysIn(Number(e.target.value), m)))}`)} aria-label={t("Année")}>
          {years.map((yr) => <option key={yr} value={yr}>{yr}</option>)}
        </select>
        <button type="button" className="iconbtn" onClick={() => go(shiftMonth(focus, 1))} aria-label={t("Mois suivant")}><ChevronRight size={16} /></button>
      </div>
      <table className="calendar-grid" role="grid" aria-label={`${monthNames()[m - 1]} ${y}`} ref={gridRef} onKeyDown={onKey}>
        <thead><tr>{weekdayNames().map(([short, long]) => <th key={short} scope="col" abbr={long}>{short}</th>)}</tr></thead>
        <tbody>
          {Array.from({ length: 6 }, (_, w) => (
            <tr key={w}>
              {days.slice(w * 7, w * 7 + 7).map((key) => {
                const outside = Number(key.slice(5, 7)) !== m;
                return (
                  <td key={key} role="gridcell" aria-selected={key === selected}>
                    <button type="button" data-day={key} tabIndex={key === focus ? 0 : -1} disabled={disabled(key)}
                      className={`day${outside ? " outside" : ""}${key === selected ? " selected" : ""}${key === today ? " today" : ""}`}
                      aria-label={longFrDate(key)} aria-current={key === today ? "date" : undefined} onClick={() => onPick(key)}>
                      {Number(key.slice(8))}
                    </button>
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
      <div className="calendar-foot">
        <button type="button" className="btn ghost small" onClick={() => onPick(today)} disabled={disabled(today)}>{t("Aujourd'hui")}</button>
        <button type="button" className="btn secondary small" onClick={onClose}>{t("Fermer")}</button>
      </div>
    </div>
  );
}

/** "0930" → "09:30" while typing; emits "HH:MM" only for a valid time (and on the step, in minutes, when given). */
export function maskTime(text: string): string {
  const d = text.replace(/\D/g, "").slice(0, 4);
  return d.length <= 2 ? d : `${d.slice(0, 2)}:${d.slice(2)}`;
}
export function parseTime(text: string, stepMinutes = 1): string | null {
  const m = /^(\d{2}):(\d{2})$/.exec(text);
  if (!m) return null;
  const h = Number(m[1]), mi = Number(m[2]);
  return h <= 23 && mi <= 59 && mi % stepMinutes === 0 ? text : null;
}

/**
 * Time typed as hh:mm, 24 h (OBS-27, used next to DateField). The form only receives a complete, valid time; while the
 * text is incomplete the previous value is kept and a message says what is expected.
 */
export function TimeField({ label, value, onChange, step = 1, hideLabel = false }: {
  label: string; value: string; onChange: (v: string) => void; step?: number; hideLabel?: boolean;
}) {
  const id = useId();
  const [text, setText] = useState(value.slice(0, 5));
  const [touched, setTouched] = useState(false);
  const emitted = useRef(value);
  useEffect(() => {
    if (value === emitted.current) return;
    emitted.current = value;
    setText(value.slice(0, 5));
  }, [value]);
  const valid = parseTime(text, step);
  const err = text && touched && !valid ? (step > 1 && /^\d{2}:\d{2}$/.test(text) ? t("Minutes par pas de {step}.", { step }) : t("Heure attendue : hh:mm.")) : undefined;
  return (
    <div className="field time-field">
      <label htmlFor={id} className={hideLabel ? "sr-only" : undefined}>{label}</label>
      <input id={id} inputMode="numeric" placeholder={t("hh:mm")} maxLength={5} value={text} aria-invalid={!!err} aria-describedby={err ? `${id}-err` : undefined}
        onChange={(e) => { const t = maskTime(e.target.value); setText(t); const v = parseTime(t, step); if (v) { emitted.current = v; onChange(v); } }}
        onBlur={() => setTouched(true)} />
      {err && <span className="error-text" id={`${id}-err`}>{err}</span>}
    </div>
  );
}
