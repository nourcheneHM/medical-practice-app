import { config } from "../config";

const tz = config.timeZone;
const locale = "en-GB";

/** Dates are stored as UTC instants and always shown in the practice's time zone (NFR-13). */
export const fmtDate = (iso: string | Date) =>
  new Intl.DateTimeFormat(locale, { timeZone: tz, day: "numeric", month: "short", year: "numeric" }).format(new Date(iso));

export const fmtDay = (iso: string | Date) =>
  new Intl.DateTimeFormat(locale, { timeZone: tz, weekday: "long", day: "numeric", month: "long", year: "numeric" }).format(new Date(iso));

export const fmtShortDay = (iso: string | Date) =>
  new Intl.DateTimeFormat(locale, { timeZone: tz, weekday: "short", day: "numeric", month: "short" }).format(new Date(iso));

export const fmtTime = (iso: string | Date) =>
  new Intl.DateTimeFormat(locale, { timeZone: tz, hour: "2-digit", minute: "2-digit", hour12: false }).format(new Date(iso));

export const fmtDateTime = (iso: string | Date) => `${fmtDate(iso)}, ${fmtTime(iso)}`;

/** TND has three decimals (millimes). */
export const fmtMoney = (amount: number, withCurrency = true) =>
  new Intl.NumberFormat(locale, { minimumFractionDigits: 3, maximumFractionDigits: 3 }).format(amount) + (withCurrency ? " TND" : "");

export const fmtPercent = (ratio: number, digits = 1) => `${(ratio * 100).toFixed(digits)}%`;

export const fmtBytes = (n: number) => (n < 1024 ? `${n} B` : n < 1048576 ? `${(n / 1024).toFixed(0)} KB` : `${(n / 1048576).toFixed(1)} MB`);

export const initials = (first?: string, last?: string) => `${(first ?? "?")[0] ?? ""}${(last ?? "")[0] ?? ""}`.toUpperCase();

export const fullName = (p: { firstName: string; lastName: string }) => `${p.firstName} ${p.lastName}`;

/** yyyy-mm-dd of an instant, in the practice's time zone. */
export function localDateKey(iso: string | Date): string {
  const parts = new Intl.DateTimeFormat("en-CA", { timeZone: tz, year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date(iso));
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}

/** Instant of a wall-clock time in Tunis (UTC+1 all year: Tunisia has no daylight saving time). */
export function tunisInstant(dateKey: string, time: string): Date {
  return new Date(`${dateKey}T${time}:00+01:00`);
}

export function addDays(dateKey: string, days: number): string {
  const d = new Date(`${dateKey}T12:00:00Z`);
  d.setUTCDate(d.getUTCDate() + days);
  return d.toISOString().slice(0, 10);
}

/** ISO weekday (1 = Monday) of a yyyy-mm-dd date. */
export function isoWeekday(dateKey: string): number {
  const d = new Date(`${dateKey}T12:00:00Z`).getUTCDay();
  return d === 0 ? 7 : d;
}

export function todayKey(): string {
  return localDateKey(new Date());
}

export function age(dateOfBirth: string): number {
  const b = new Date(dateOfBirth);
  const n = new Date();
  let a = n.getFullYear() - b.getFullYear();
  if (n.getMonth() < b.getMonth() || (n.getMonth() === b.getMonth() && n.getDate() < b.getDate())) a--;
  return a;
}

export function greeting(): string {
  const h = Number(new Intl.DateTimeFormat("en-GB", { timeZone: tz, hour: "2-digit", hour12: false }).format(new Date()));
  return h < 12 ? "Good morning" : h < 18 ? "Good afternoon" : "Good evening";
}
