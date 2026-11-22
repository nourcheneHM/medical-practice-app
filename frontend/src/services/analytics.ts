import type { Appointment, Availability, Invoice, TimeOff } from "../types/domain";
import { addDays, isoWeekday, localDateKey, tunisInstant } from "../utils/format";

/**
 * The read-only analytics functions of FR-6.2 (noShowRate, cancellationsByWeekday, appointmentsCount, occupancyRate,
 * revenueByPeriod). They only return aggregates: counts, rates and sums, never names or medical content.
 * Definitions: rag-knowledge-base/docs/assistant/analytics-definitions.md.
 */

export interface Period {
  from: string; // yyyy-mm-dd, inclusive
  to: string; // yyyy-mm-dd, inclusive
  label: string;
}

const MONTHS = ["january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december"];
export const WEEKDAYS = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];

const monthLabel = (y: number, m: number) => `${MONTHS[m][0].toUpperCase()}${MONTHS[m].slice(1)} ${y}`;
const lastDay = (y: number, m: number) => new Date(Date.UTC(y, m + 1, 0)).getUTCDate();
const key = (y: number, m: number, d: number) => `${y}-${String(m + 1).padStart(2, "0")}-${String(d).padStart(2, "0")}`;

/** Understands "last month", "this month", "this week", "last week", "this year", "last 30 days" and month names. */
export function resolvePeriod(text: string, today: string): Period {
  const t = text.toLowerCase();
  const [y, m] = today.split("-").map(Number);
  const mi = m - 1;
  if (/last month|previous month|mois dernier/.test(t)) {
    const py = mi === 0 ? y - 1 : y;
    const pm = mi === 0 ? 11 : mi - 1;
    return { from: key(py, pm, 1), to: key(py, pm, lastDay(py, pm)), label: monthLabel(py, pm) };
  }
  if (/this month|current month|ce mois/.test(t)) return { from: key(y, mi, 1), to: today, label: `${monthLabel(y, mi)} so far` };
  if (/last week|previous week|semaine dernière/.test(t)) {
    const monday = addDays(today, 1 - isoWeekday(today) - 7);
    return { from: monday, to: addDays(monday, 6), label: "last week" };
  }
  if (/this week|cette semaine/.test(t)) {
    const monday = addDays(today, 1 - isoWeekday(today));
    return { from: monday, to: addDays(monday, 6), label: "this week" };
  }
  if (/next week|semaine prochaine/.test(t)) {
    const monday = addDays(today, 8 - isoWeekday(today));
    return { from: monday, to: addDays(monday, 6), label: "next week" };
  }
  if (/this year|cette année/.test(t)) return { from: key(y, 0, 1), to: today, label: `${y} so far` };
  const month = MONTHS.findIndex((name) => t.includes(name));
  if (month >= 0) {
    const yy = month > mi ? y - 1 : y;
    return { from: key(yy, month, 1), to: key(yy, month, lastDay(yy, month)), label: monthLabel(yy, month) };
  }
  return { from: addDays(today, -29), to: today, label: "the last 30 days" };
}

const inPeriod = (iso: string, p: Period) => {
  const k = localDateKey(iso);
  return k >= p.from && k <= p.to;
};

/** No-shows ÷ (completed + no-shows). Cancelled and future appointments are left out. */
export function noShowRate(appts: Appointment[], p: Period) {
  const done = appts.filter((a) => inPeriod(a.start, p) && (a.status === "COMPLETED" || a.status === "NO_SHOW"));
  const noShows = done.filter((a) => a.status === "NO_SHOW").length;
  return { rate: done.length ? noShows / done.length : 0, noShows, attendedOrMissed: done.length };
}

/** No-show rate for each weekday of the period. */
export function noShowByWeekday(appts: Appointment[], p: Period) {
  return WEEKDAYS.map((label, i) => {
    const day = appts.filter((a) => isoWeekday(localDateKey(a.start)) === i + 1);
    const r = noShowRate(day, p);
    return { label, value: r.rate, count: r.attendedOrMissed };
  }).filter((d) => d.count > 0);
}

/** Cancelled appointments, grouped by the weekday of the appointment. */
export function cancellationsByWeekday(appts: Appointment[], p: Period) {
  return WEEKDAYS.map((label, i) => ({
    label,
    value: appts.filter((a) => a.status === "CANCELLED" && inPeriod(a.start, p) && isoWeekday(localDateKey(a.start)) === i + 1).length,
  }));
}

export function appointmentsCount(appts: Appointment[], p: Period) {
  const inP = appts.filter((a) => inPeriod(a.start, p));
  const byStatus: Record<string, number> = { SCHEDULED: 0, CONFIRMED: 0, COMPLETED: 0, CANCELLED: 0, NO_SHOW: 0 };
  inP.forEach((a) => byStatus[a.status]++);
  return { total: inP.length, byStatus };
}

/** Booked time ÷ available time (working hours minus breaks minus time off). */
export function occupancyRate(appts: Appointment[], availability: Availability[], timeOff: TimeOff[], p: Period, doctorIds: string[]) {
  let available = 0;
  let booked = 0;
  for (let d = p.from; d <= p.to; d = addDays(d, 1)) {
    for (const doctorId of doctorIds) {
      for (const row of availability.filter((a) => a.doctorId === doctorId && a.dayOfWeek === isoWeekday(d))) {
        const s = tunisInstant(d, row.startTime).getTime();
        const e = tunisInstant(d, row.endTime).getTime();
        let minutes = (e - s) / 60_000;
        if (row.breakStart && row.breakEnd) minutes -= (tunisInstant(d, row.breakEnd).getTime() - tunisInstant(d, row.breakStart).getTime()) / 60_000;
        for (const off of timeOff.filter((o) => o.doctorId === doctorId)) {
          const os = Math.max(s, Date.parse(off.start));
          const oe = Math.min(e, Date.parse(off.end));
          if (oe > os) minutes -= (oe - os) / 60_000;
        }
        available += Math.max(0, minutes);
      }
    }
  }
  appts
    .filter((a) => a.status !== "CANCELLED" && doctorIds.includes(a.doctorId) && inPeriod(a.start, p))
    .forEach((a) => (booked += (Date.parse(a.end) - Date.parse(a.start)) / 60_000));
  return { rate: available ? Math.min(1, booked / available) : 0, bookedMinutes: booked, availableMinutes: available };
}

/** Successful payments received in the period, minus refunds, grouped by month (or by day for short periods). */
export function revenueByPeriod(invoices: Invoice[], p: Period) {
  const byDay = Date.parse(p.to) - Date.parse(p.from) <= 31 * 86_400_000;
  const buckets = new Map<string, number>();
  let total = 0;
  for (const inv of invoices) {
    for (const pay of inv.payments) {
      if (!pay.paidAt || !inPeriod(pay.paidAt, p) || (pay.status !== "SUCCEEDED" && pay.status !== "REFUNDED")) continue;
      const amount = pay.status === "REFUNDED" ? 0 : pay.amount;
      const k = byDay ? localDateKey(pay.paidAt).slice(5) : localDateKey(pay.paidAt).slice(0, 7);
      buckets.set(k, (buckets.get(k) ?? 0) + amount);
      total += amount;
    }
  }
  const series = [...buckets.entries()].sort(([a], [b]) => a.localeCompare(b)).map(([label, value]) => ({ label, value }));
  return { total, series, groupedBy: byDay ? "day" : "month" };
}
