import type { AnalyticsAnswer } from "../assistant";
import { ApiError } from "../http";
import { getUser } from "../session";
import { getDb, persist } from "./db";
import {
  appointmentsCount, cancellationsByWeekday, noShowByWeekday, noShowRate, occupancyRate, resolvePeriod, revenueByPeriod,
} from "../analytics";
import { fmtMoney, fmtPercent, todayKey } from "../../utils/format";

const pct = (x: number) => Math.round(x * 1000) / 10;

/**
 * Rule-based stand-in for the analytics assistant (FR-6) while the backend endpoint does not exist.
 * Same contract and same rules: a whitelist of read-only functions, doctors see their own data only,
 * patients and secretaries are refused, only aggregates are used, and every question is audited (FR-6.5).
 * It does NOT use a language model, so answers are labelled as a rule-based preview.
 */
export async function askAnalyticsMock(question: string): Promise<AnalyticsAnswer> {
  await new Promise((r) => setTimeout(r, 450));
  const u = getUser();
  if (!u) throw new ApiError(401, "NOT_AUTHENTICATED", "Authentication is required.");
  if (u.role !== "DOCTOR" && u.role !== "ADMIN") throw new ApiError(403, "ACCESS_DENIED", "The analytics assistant is available to doctors and the administrator.");
  const q = question.trim();
  if (!q) throw new ApiError(400, "EMPTY_QUESTION", "Please type a question.");

  const db = getDb();
  const doctor = u.role === "DOCTOR" ? db.doctors.find((d) => d.userId === u.id) : undefined;
  const doctorIds = doctor ? [doctor.id] : db.doctors.map((d) => d.id);
  const appts = db.appointments.filter((a) => doctorIds.includes(a.doctorId));
  const invoices = db.invoices.filter((i) => doctorIds.includes(i.doctorId));
  const t = q.toLowerCase();
  const period = resolvePeriod(t, todayKey());
  const scope = doctor ? "your" : "the practice's";
  const source = `${doctor ? "your appointments" : "all appointments"}, ${period.from} to ${period.to}`;

  // AC-12: a doctor asking about a colleague gets their own figures, with a note.
  const otherDoctor = doctor && db.doctors.find((d) => d.id !== doctor.id && t.includes(d.lastName.toLowerCase()));
  const note = otherDoctor ? " You can only see your own figures, so this answer covers your appointments." : "";

  const record = (tool: string) => {
    db.audit.unshift({ id: `au-q-${Date.now().toString(36)}`, occurredAt: new Date().toISOString(), actorId: u.id, actorName: `${u.role === "DOCTOR" ? "Dr. " : ""}${u.firstName} ${u.lastName}`, actorRole: u.role, action: "ANALYTICS_QUERY", entityType: "Assistant", entityId: null, patientId: null, success: true, details: { tool, period: `${period.from}..${period.to}` } });
    persist();
  };
  const base = { period: period.label, source, aiGenerated: false } as const;

  if (/no.?show|absen|missed/.test(t)) {
    const r = noShowRate(appts, period);
    record("noShowRate");
    const byDay = noShowByWeekday(appts, period);
    const worst = byDay.reduce((m, d) => (d.value > m.value ? d : m), byDay[0] ?? { label: "-", value: 0, count: 0 });
    return {
      ...base, tool: "noShowRate",
      answer: `In ${period.label}, ${scope} no-show rate was **${fmtPercent(r.rate)}** (${r.noShows} of ${r.attendedOrMissed} appointments).` +
        (byDay.length ? ` **${worst.label}** was the highest at ${fmtPercent(worst.value)}.` : "") +
        (worst.value > r.rate * 1.3 ? " An extra reminder before those days could help." : "") + note,
      chart: { title: `No-show rate by weekday (%) · ${period.label}`, unit: "%", labels: byDay.map((d) => d.label), values: byDay.map((d) => pct(d.value)), reference: { value: pct(r.rate), label: `overall ${fmtPercent(r.rate)}` }, highlightMax: true },
      table: { columns: ["Weekday", "No-show rate", "Appointments"], rows: byDay.map((d) => [d.label, fmtPercent(d.value), d.count]) },
    };
  }
  if (/cancel|annul/.test(t)) {
    const series = cancellationsByWeekday(appts, period);
    const total = series.reduce((s, d) => s + d.value, 0);
    const top = series.reduce((m, d) => (d.value > m.value ? d : m), series[0]);
    record("cancellationsByWeekday");
    return {
      ...base, tool: "cancellationsByWeekday",
      answer: `In ${period.label}, ${total} appointments were cancelled${doctor ? " in your agenda" : ""}. **${top.label}** had the most (${top.value}).${note}`,
      chart: { title: `Cancellations by weekday · ${period.label}`, unit: "count", labels: series.map((d) => d.label), values: series.map((d) => d.value), highlightMax: true },
      table: { columns: ["Weekday", "Cancellations"], rows: series.map((d) => [d.label, d.value]) },
    };
  }
  if (/occupan|full|busy|booked|remplissage|occupation/.test(t)) {
    const r = occupancyRate(appts, db.availability, db.timeOff, period, doctorIds);
    record("occupancyRate");
    return {
      ...base, tool: "occupancyRate",
      answer: `${period.label[0].toUpperCase()}${period.label.slice(1)}, ${scope} agenda is **${fmtPercent(r.rate)}** full: ${Math.round(r.bookedMinutes / 60)} booked hours out of ${Math.round(r.availableMinutes / 60)} available.${note}`,
      table: { columns: ["Booked hours", "Available hours", "Occupancy"], rows: [[Math.round(r.bookedMinutes / 60), Math.round(r.availableMinutes / 60), fmtPercent(r.rate)]] },
    };
  }
  if (/revenue|income|earn|chiffre|money|paid/.test(t)) {
    const r = revenueByPeriod(invoices, period);
    record("revenueByPeriod");
    return {
      ...base, tool: "revenueByPeriod",
      answer: `${scope[0].toUpperCase()}${scope.slice(1)} revenue in ${period.label} was **${fmtMoney(r.total)}** (payments received, refunds deducted).${note}`,
      chart: r.series.length > 1 ? { title: `Revenue by ${r.groupedBy} (TND) · ${period.label}`, unit: "TND", labels: r.series.map((d) => d.label), values: r.series.map((d) => Math.round(d.value)) } : undefined,
      table: { columns: [r.groupedBy === "day" ? "Day" : "Month", "Revenue"], rows: r.series.map((d) => [d.label, fmtMoney(d.value)]) },
    };
  }
  if (/how many|number of|count|appointments|rendez/.test(t)) {
    const r = appointmentsCount(appts, period);
    record("appointmentsCount");
    const labels = ["Scheduled", "Confirmed", "Completed", "Cancelled", "No-show"];
    const values = [r.byStatus.SCHEDULED, r.byStatus.CONFIRMED, r.byStatus.COMPLETED, r.byStatus.CANCELLED, r.byStatus.NO_SHOW];
    return {
      ...base, tool: "appointmentsCount",
      answer: `${scope[0].toUpperCase()}${scope.slice(1)} agenda had **${r.total} appointments** in ${period.label}: ${r.byStatus.COMPLETED} completed, ${r.byStatus.CANCELLED} cancelled and ${r.byStatus.NO_SHOW} no-shows.${note}`,
      chart: { title: `Appointments by status · ${period.label}`, unit: "count", labels, values },
      table: { columns: ["Status", "Appointments"], rows: labels.map((l, i) => [l, values[i]]) },
    };
  }
  return {
    ...base, refused: true, source: "no data used",
    answer: "I can only answer questions about the no-show rate, cancellations by weekday, the number of appointments, occupancy and revenue. Try one of the suggestions below.",
  };
}
