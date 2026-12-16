import { config } from "../config";
import { getLanguage, getLocale, t } from "../i18n";

const tz = config.timeZone;
const asDate = (v: string | Date) => (v instanceof Date ? v : new Date(v));

/** Every instant is shown in the practice's time zone (Africa/Tunis), whatever the computer's zone. */
export const fmtDate = (iso: string | Date) => new Intl.DateTimeFormat(getLocale(), { timeZone: tz, day: "numeric", month: "short", year: "numeric" }).format(asDate(iso));
export const fmtDay = (iso: string | Date) => new Intl.DateTimeFormat(getLocale(), { timeZone: tz, weekday: "long", day: "numeric", month: "long", year: "numeric" }).format(asDate(iso));
export const fmtShortDay = (iso: string | Date) => new Intl.DateTimeFormat(getLocale(), { timeZone: tz, weekday: "short", day: "numeric", month: "short" }).format(asDate(iso));
export const fmtTime = (iso: string | Date) => new Intl.DateTimeFormat(getLocale(), { timeZone: tz, hour: "2-digit", minute: "2-digit", hour12: false }).format(asDate(iso));
export const fmtDateTime = (iso: string | Date) => t("{date} à {time}", { date: fmtDate(iso), time: fmtTime(iso) });

/** A calendar date (YYYY-MM-DD: birth date, service date) shown without any time-zone shift. */
export function fmtLocalDate(dateKey: string | null | undefined): string {
  if (!dateKey) return "-";
  const [y, m, d] = dateKey.split("-").map(Number);
  return new Intl.DateTimeFormat(getLocale(), { timeZone: "UTC", day: "numeric", month: "short", year: "numeric" }).format(new Date(Date.UTC(y, m - 1, d)));
}

/** YYYY-MM-DD of an instant, in Africa/Tunis. */
export function localDateKey(iso: string | Date): string {
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(asDate(iso));
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}

/** HH:mm of an instant, in Africa/Tunis. */
export const localTime = (iso: string | Date) => fmtTime(iso);

export const todayKey = () => localDateKey(new Date());

export function addDays(dateKey: string, days: number): string {
  const d = new Date(`${dateKey}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** ISO weekday (1 = Monday) of a YYYY-MM-DD date. */
export function isoWeekday(dateKey: string): number {
  const d = new Date(`${dateKey}T12:00:00Z`).getUTCDay();
  return d === 0 ? 7 : d;
}

/** Monday of the week of a YYYY-MM-DD date. */
export const mondayOf = (dateKey: string) => addDays(dateKey, 1 - isoWeekday(dateKey));

/**
 * Instant parameter for the API: wall-clock time in Tunis with its offset, e.g. "2026-11-20T00:00:00+01:00".
 * Africa/Tunis has no daylight saving time, so the offset is always +01:00.
 */
export function toInstantParam(dateKey: string, time = "00:00"): string {
  return `${dateKey}T${time.length === 5 ? `${time}:00` : time}+01:00`;
}

// ---------------------------------------------------------------- money (decimal strings, never floating point)

/** "1234.5" → "1 234,500 TND": formats the STRING (no Number conversion), 3 decimals for TND. */
export function fmtTnd(amount: string | null | undefined, currency = "TND"): string {
  if (amount === null || amount === undefined || amount === "") return "-";
  const negative = amount.trim().startsWith("-");
  const [int, dec = ""] = amount.trim().replace(/^[-+]/, "").split(".");
  const decimals = currency === "TND" ? 3 : 2;
  // Separators of the interface language: 1 234,500 (fr), 1,234.500 (en), 1.234,500 (de).
  const [group, point] = getLanguage() === "en" ? [",", "."] : getLanguage() === "de" ? [".", ","] : [" ", ","];
  const grouped = int.replace(/^0+(?=\d)/, "").replace(/\B(?=(\d{3})+(?!\d))/g, group);
  return `${negative ? "-" : ""}${grouped}${point}${dec.padEnd(decimals, "0").slice(0, Math.max(decimals, dec.length))} ${currency}`;
}

/** An amount as typed in a money field: digits, at most 3 decimals ("45", "45.5", "45.500"). A comma is accepted as the separator. */
export function normalizeAmount(input: string): string | null {
  const s = input.trim().replace(",", ".");
  return /^\d+(\.\d{1,3})?$/.test(s) ? s : null;
}

/** Compares two decimal strings exactly (integer millimes): -1, 0 or 1. */
export function compareAmounts(a: string, b: string): number {
  const millimes = (s: string) => {
    const [i, d = ""] = s.split(".");
    return BigInt(i || "0") * 1000n + BigInt((d + "000").slice(0, 3));
  };
  const x = millimes(a), y = millimes(b);
  return x === y ? 0 : x < y ? -1 : 1;
}

export const isZeroAmount = (s: string) => compareAmounts(s, "0") === 0;

const toMillimes = (s: string) => {
  const [i, d = ""] = s.split(".");
  return BigInt(i || "0") * 1000n + BigInt((d + "000").slice(0, 3));
};
const fromMillimes = (m: bigint) => `${m / 1000n}.${String(m % 1000n).padStart(3, "0")}`;

/** Unit price × quantity, exactly (integer millimes): "60.000" × 2 → "120.000". Display only; the backend computes the invoice. */
export const multiplyAmount = (unitPrice: string, quantity: number) => fromMillimes(toMillimes(unitPrice) * BigInt(Math.trunc(quantity)));

/** Exact sum of decimal amounts: ["60.000", "25.5"] → "85.500". */
export const sumAmounts = (amounts: string[]) => fromMillimes(amounts.reduce((s, a) => s + toMillimes(a), 0n));

// ---------------------------------------------------------------- patient cancellation (rule of 23 nov. 2026)

const DAY_MS = 24 * 3_600_000;

/** Last instant (epoch ms) at which a patient may cancel online: start − 24 h, computed on instants. */
export function cancellableUntil(start: string): number {
  return Date.parse(start) - DAY_MS;
}

/** "Annuler" is shown only for a confirmed appointment while now ≤ start − 24 h (exactly 24 h is still allowed). */
export function canPatientCancel(a: { start: string; status: string }, nowMs = Date.now()): boolean {
  return a.status === "CONFIRME" && nowMs <= cancellableUntil(a.start);
}

// ---------------------------------------------------------------- misc

export const fmtBytes = (n: number) => (n < 1024 ? `${n} o` : n < 1048576 ? `${Math.round(n / 1024)} Ko` : `${(n / 1048576).toFixed(1).replace(".", ",")} Mo`);
export const initials = (first?: string | null, last?: string | null) => `${(first ?? "?")[0] ?? ""}${(last ?? "")[0] ?? ""}`.toUpperCase();
export const fullName = (p?: { firstName: string; lastName: string } | null) => (p ? `${p.firstName} ${p.lastName}` : "-");
export const doctorName = (d?: { firstName: string; lastName: string } | null) => (d ? `Dr ${d.firstName} ${d.lastName}` : "-");

export function age(birthDate: string): number {
  const [y, m, d] = birthDate.split("-").map(Number);
  const today = todayKey().split("-").map(Number);
  let a = today[0] - y;
  if (today[1] < m || (today[1] === m && today[2] < d)) a--;
  return a;
}

export function greeting(): string {
  const h = Number(new Intl.DateTimeFormat("en-GB", { timeZone: tz, hour: "2-digit", hour12: false }).format(new Date()));
  return h < 18 ? t("Bonjour") : t("Bonsoir");
}

/** E.164 phone (+21612345678): what the backend accepts. Spaces, dots and dashes typed by the user are removed. */
export function toE164(phone: string, defaultCountry = "216"): string {
  let s = phone.trim().replace(/[\s.\-()]/g, "");
  if (!s) return "";
  if (s.startsWith("00")) s = `+${s.slice(2)}`;
  if (!s.startsWith("+")) s = `+${defaultCountry}${s.replace(/^0+/, "")}`;
  return s;
}

export const isValidE164 = (phone: string) => /^\+[1-9]\d{7,14}$/.test(phone);

/** Backend rule (api-phase1.md): 10–128 characters, at least one letter and one digit. */
export function passwordProblem(password: string): string | null {
  // Same as the backend PasswordPolicy: length in Unicode code points, any letter (\p{L}), any decimal digit (\p{Nd}).
  const length = [...password].length;
  if (length < 10) return t("Au moins 10 caractères.");
  if (length > 128) return t("128 caractères au maximum.");
  if (!/\p{L}/u.test(password) || !/\p{Nd}/u.test(password)) return t("Au moins une lettre et un chiffre.");
  return null;
}

/** Backend rule for names: 1–100 characters, letters (accents allowed), spaces, - ' ’ . and at least one letter. */
export function nameProblem(name: string): string | null {
  const s = name.trim();
  if (!s) return t("Obligatoire.");
  if (s.length > 100) return t("100 caractères au maximum.");
  if (!/^[\p{L} \-'’.]+$/u.test(s) || !/\p{L}/u.test(s)) return t("Lettres, espaces, - ' et . uniquement.");
  return null;
}
