import { getLocale, t } from "../../i18n";
import { useRef, type ReactNode } from "react";
import { Area, AreaChart, Bar, BarChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import { Card, Empty } from "../../components/ui";
import { CountUp } from "../../components/CountUp";
import { Reveal } from "../../components/Reveal";
import { motionAllowed, useInView } from "../../hooks/motion";
import { PERIODS, type AdminStatistics, type AppointmentsByYear, type Months } from "../../services/api/statistics";
import type { AppointmentStatus } from "../../types/domain";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { fmtTnd, sumAmounts } from "../../utils/format";

// ---------------------------------------------------------------- formatting (interface language, never a hidden value as 0)

const nf = () => new Intl.NumberFormat(getLocale());
const pf = () => new Intl.NumberFormat(getLocale(), { style: "percent", minimumFractionDigits: 1, maximumFractionDigits: 1 });
const hf = () => new Intl.NumberFormat(getLocale(), { maximumFractionDigits: 1 });

/** 1234 → "1 234". */
export const fmtCount = (n: number) => nf().format(n);
/** 0.25 → "25,0 %"; null (no denominator) → "-". */
export const fmtRate = (r: number | null | undefined) => (r === null || r === undefined ? "-" : pf().format(r));
/** 48 → "48 h"; null → "-". */
export const fmtHours = (h: number | null | undefined) => (h === null || h === undefined ? "-" : `${hf().format(h)} h`);
/** numerator / denominator, or null when the denominator is 0 (same rule as the backend). */
export const rate = (num: number, den: number) => (den === 0 ? null : num / den);

/** "2026-11-01" → "nov. 2026" (a calendar month, no time-zone shift). */
export function fmtMonth(key: string): string {
  const [y, m] = key.split("-").map(Number);
  return new Intl.DateTimeFormat(getLocale(), { timeZone: "UTC", month: "short", year: "numeric" }).format(new Date(Date.UTC(y, m - 1, 1)));
}

/** "2026-11-23" (a Monday) → "23 nov." */
export function fmtWeek(key: string): string {
  const [y, m, d] = key.split("-").map(Number);
  return new Intl.DateTimeFormat(getLocale(), { timeZone: "UTC", day: "numeric", month: "short" }).format(new Date(Date.UTC(y, m - 1, d)));
}

/** Every month key ("YYYY-MM-01") from `from` to `to` included, so that a month without data shows as such. */
export function monthsBetween(from: string, to: string): string[] {
  const out: string[] = [];
  let [y, m] = from.split("-").map(Number);
  const [ty, tm] = to.split("-").map(Number);
  while (y < ty || (y === ty && m <= tm)) {
    out.push(`${y}-${String(m).padStart(2, "0")}-01`);
    m += 1;
    if (m > 12) { m = 1; y += 1; }
  }
  return out;
}

export const sum = <T,>(rows: T[], pick: (r: T) => number) => rows.reduce((s, r) => s + pick(r), 0);

// ---------------------------------------------------------------- appointment statuses (fixed colour per status)

/**
 * Stack order and colour of each status, so a status keeps its colour on every chart, whatever statuses a period
 * contains. The values are in app.css, one set per theme. Hues derived from the visual identity (teal, coral, amber) plus a blue and a violet,
 * saturated enough for marks; checked with the dataviz palette validator (lightness band, chroma floor, colour-blind and
 * normal-vision separation of neighbours: pass). Two slots are below 3:1 contrast on white (none on the dark surface): every chart has a legend
 * and its data table.
 */
export const STATUS_SERIES: { key: AppointmentStatus; color: string }[] = [
  { key: "TERMINE", color: "var(--chart-1)" },
  { key: "CONFIRME", color: "var(--chart-2)" },
  { key: "PLANIFIE", color: "var(--chart-3)" },
  { key: "ABSENT", color: "var(--chart-4)" },
  { key: "ANNULE", color: "var(--chart-5)" },
];
export const SERIES_1 = "var(--chart-1)";
export const SERIES_2 = "var(--chart-2)";

// ---------------------------------------------------------------- page pieces

export function PeriodSelect({ value, onChange }: { value: Months; onChange: (m: Months) => void }) {
  return (
    <label className="period-select">
      <span>{t("Période")}</span>
      <select value={value} onChange={(e) => onChange(Number(e.target.value) as Months)} aria-label={t("Période")}>
        {PERIODS.map((m) => <option key={m} value={m}>{t("{n} derniers mois", { n: m })}</option>)}
      </select>
    </label>
  );
}

/** The last values of a key figure as a small line. Decorative: the exact figures are on the statistics page. */
function Trend({ values }: { values: (number | null)[] }) {
  const v = values.filter((x) => x !== null);
  const lo = Math.min(...v), hi = Math.max(...v);
  if (v.length < 2 || lo === hi) return null;
  const points = v.map((n, i) => [(i * 84) / (v.length - 1), 27 - ((n - lo) / (hi - lo)) * 24]);
  const [x, y] = points[points.length - 1];
  return (
    <svg className="trend" viewBox="0 0 84 30" aria-hidden="true">
      <path pathLength={1} d={`M${points.map((p) => p.map((c) => c.toFixed(1)).join(" ")).join("L")}`} />
      <circle cx={x} cy={y} r="3" />
    </svg>
  );
}

/** A key figure; "…" is one still loading. */
export function StatTile({ label, value, hint, trend }: { label: string; value: ReactNode; hint?: ReactNode; trend?: (number | null)[] }) {
  return (
    <div className="stat-tile">
      <div className="stat-label">{label}</div>
      <div className="stat-value">{value === "…" ? <span className="skel" /> : typeof value === "string" ? <CountUp text={value} /> : value}</div>
      {hint && <div className="stat-hint">{hint}</div>}
      {trend && <Trend values={trend} />}
    </div>
  );
}

export function StatGrid({ children }: { children: ReactNode }) {
  return <div className="stat-grid">{children}</div>;
}

export function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section aria-label={title}>
      <Reveal className="stats-section">
        <h2>{title}</h2>
        {children}
      </Reveal>
    </section>
  );
}

export interface Column { label: string; num?: boolean }

/** A plain data table, scrollable inside its card on small screens (never the page). */
export function DataTable({ caption, columns, rows }: { caption: string; columns: Column[]; rows: ReactNode[][] }) {
  return (
    <div className="table-wrap">
      <table className="table stats-table">
        <caption className="sr-only">{caption}</caption>
        <thead><tr>{columns.map((c) => <th key={c.label} scope="col" className={c.num ? "num" : undefined}>{c.label}</th>)}</tr></thead>
        <tbody>
          {rows.map((r, i) => (
            <tr key={i}>{r.map((cell, j) => <td key={j} className={columns[j]?.num ? "num" : undefined}>{cell}</td>)}</tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

/** A table in a card, or an empty message when there are no rows. */
export function TableCard({ title, sub, columns, rows, empty = t("Aucune donnée sur la période.") }: {
  title: string; sub?: ReactNode; columns: Column[]; rows: ReactNode[][]; empty?: string;
}) {
  return (
    <Card title={title}>
      {sub && <p className="muted small stats-sub">{sub}</p>}
      {rows.length === 0 ? <Empty text={empty} /> : <DataTable caption={title} columns={columns} rows={rows} />}
    </Card>
  );
}

/** Draws its chart when it enters the screen, so that the drawing is seen. */
function ChartBox({ label, children }: { label: string; children: ReactNode }) {
  const ref = useRef<HTMLDivElement>(null);
  const seen = useInView(ref);
  return <div className="chart" ref={ref} role="img" aria-label={label}>{seen && children}</div>;
}

/**
 * A chart with its table alternative (the same figures, exact values) under « Voir le tableau ». When `isEmpty`, only
 * the empty message is shown.
 */
export function ChartCard({ title, sub, isEmpty, chart, columns, rows, note }: {
  title: string; sub?: ReactNode; isEmpty: boolean; chart: ReactNode; columns: Column[]; rows: ReactNode[][]; note?: ReactNode;
}) {
  return (
    <Card title={title}>
      {sub && <p className="muted small stats-sub">{sub}</p>}
      {isEmpty ? <Empty text={t("Aucune donnée sur la période.")} /> : (
        <>
          <ChartBox label={t("{title} (graphique ; les valeurs sont dans le tableau)", { title })}>{chart}</ChartBox>
          {note && <p className="muted small stats-sub">{note}</p>}
          <details className="chart-table">
            <summary>{t("Voir le tableau")}</summary>
            <DataTable caption={title} columns={columns} rows={rows} />
          </details>
        </>
      )}
    </Card>
  );
}

// ---------------------------------------------------------------- charts (Recharts)

const AXIS = { fontSize: 13, fill: "var(--mut)" };
const GRID = "var(--bd)";

const TOOLTIP = {
  cursor: { fill: "var(--p50)", stroke: "var(--mut)", strokeDasharray: "4 4" },
  contentStyle: { background: "var(--toast-bg)", border: 0, borderRadius: 7, padding: "8px 14px" },
  labelStyle: { color: "var(--toast-ink)", fontWeight: 600 },
  itemStyle: { color: "var(--toast-ink)", padding: 0 },
};

/** The marks draw in once, slowly. */
const draw = () => ({ isAnimationActive: motionAllowed(), animationDuration: 1100, animationEasing: "ease-out" }) as const;

export interface Series { key: string; label: string; color: string; format?: (row: Record<string, unknown>) => string }

/**
 * Vertical bars, stacked (one stack per category) or side by side. `data` rows hold the plotted numbers under each
 * series key and the axis label under `label`. A null value draws no bar (it is never drawn as 0).
 */
export function Bars({ data, series, stacked = false, integer = true }: {
  data: Record<string, unknown>[]; series: Series[]; stacked?: boolean; integer?: boolean;
}) {
  const last = series.length - 1;
  return (
    <ResponsiveContainer width="100%" height="100%">
      <BarChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: 0 }} barCategoryGap="22%">
        <CartesianGrid vertical={false} stroke={GRID} />
        <XAxis dataKey="label" tick={AXIS} tickLine={false} axisLine={{ stroke: "var(--bd)" }} interval="preserveStartEnd" minTickGap={8} />
        <YAxis tick={AXIS} tickLine={false} axisLine={false} allowDecimals={!integer} width={56} tickFormatter={(v: number) => nf().format(v)} />
        <Tooltip {...TOOLTIP} formatter={tooltipFormatter(series)} />
        {series.length > 1 && <Legend itemSorter={null} iconType="square" wrapperStyle={{ fontSize: 12.5 }} />}
        {series.map((s, i) => (
          <Bar key={s.key} dataKey={s.key} name={s.label} fill={s.color} stackId={stacked ? "s" : undefined} maxBarSize={36}
            stroke="var(--card)" strokeWidth={stacked ? 1 : 0} radius={!stacked || i === last ? [3, 3, 0, 0] : undefined} {...draw()} />
        ))}
      </BarChart>
    </ResponsiveContainer>
  );
}

/** One or more lines over time, each over a light tint of its colour. */
export function Lines({ data, series, percent = false }: { data: Record<string, unknown>[]; series: Series[]; percent?: boolean }) {
  return (
    <ResponsiveContainer width="100%" height="100%">
      <AreaChart data={data} margin={{ top: 8, right: 12, bottom: 0, left: 0 }}>
        <CartesianGrid vertical={false} stroke={GRID} />
        <XAxis dataKey="label" tick={AXIS} tickLine={false} axisLine={{ stroke: "var(--bd)" }} interval="preserveStartEnd" minTickGap={12} />
        <YAxis tick={AXIS} tickLine={false} axisLine={false} width={56} tickFormatter={(v: number) => (percent ? pf().format(v) : nf().format(v))} />
        <Tooltip {...TOOLTIP} formatter={tooltipFormatter(series)} />
        {series.length > 1 && <Legend itemSorter={null} iconType="plainline" wrapperStyle={{ fontSize: 12.5 }} />}
        {series.map((s) => (
          <Area key={s.key} dataKey={s.key} name={s.label} stroke={s.color} strokeWidth={2} strokeLinejoin="round" fill={s.color} fillOpacity={0.1} dot={{ r: 2.5, fill: s.color, fillOpacity: 1 }}
            activeDot={{ r: 5, stroke: "var(--card)", strokeWidth: 2 }} connectNulls={false} {...draw()} />
        ))}
      </AreaChart>
    </ResponsiveContainer>
  );
}

/** Tooltip values: the series' own exact formatter (e.g. fmtTnd of the decimal string), else a French number. */
function tooltipFormatter(series: Series[]) {
  return (value: unknown, _name: unknown, item: { dataKey?: unknown; payload?: Record<string, unknown> }) => {
    const s = series.find((x) => x.key === item.dataKey);
    if (s?.format && item.payload) return s.format(item.payload);
    return typeof value === "number" ? nf().format(value) : String(value ?? "-");
  };
}

/** Rows of « Rendez-vous par mois et par statut »: one row per month of the period, one column per status. */
export function statusByMonth(rows: { month: string; status: AppointmentStatus; appointments: number }[], months: string[]) {
  return months.map((month) => {
    const row: Record<string, unknown> = { month, label: fmtMonth(month) };
    for (const s of STATUS_SERIES) row[s.key] = 0;
    for (const r of rows) if (r.month === month) row[r.status] = (row[r.status] as number) + r.appointments;
    return row;
  });
}

/** Status series with their label in the current language (read at render, so a language change applies). */
export const statusLabelled = (): Series[] => STATUS_SERIES.map((s) => ({ ...s, label: APPOINTMENT_STATUS[s.key] }));

/** Chart and table of appointments per month and status (staff pages). */
export function AppointmentsByStatusCard({ rows, months, sub }: {
  rows: { month: string; status: AppointmentStatus; appointments: number }[]; months: string[]; sub?: ReactNode;
}) {
  const data = statusByMonth(rows, months);
  return (
    <ChartCard title={t("Rendez-vous par mois et par statut")} sub={sub} isEmpty={rows.length === 0}
      chart={<Bars data={data} series={statusLabelled()} stacked />}
      columns={[{ label: t("Mois") }, ...statusLabelled().map((s) => ({ label: s.label, num: true })), { label: t("Total"), num: true }]}
      rows={data.map((r) => [
        r.label as string,
        ...STATUS_SERIES.map((s) => fmtCount(r[s.key] as number)),
        fmtCount(sum(STATUS_SERIES, (s) => r[s.key] as number)),
      ])} />
  );
}

/** Chart and table of the appointments per year and status (patient pages). */
export function AppointmentsByYearCard({ rows }: { rows: AppointmentsByYear[] }) {
  const years = [...new Set(rows.map((r) => r.year))].sort((a, b) => a - b);
  const data = years.map((year) => {
    const row: Record<string, unknown> = { label: String(year), year };
    for (const st of STATUS_SERIES) row[st.key] = sum(rows.filter((r) => r.year === year && r.status === st.key), (r) => r.appointments);
    return row;
  });
  return (
    <ChartCard title={t("Mes rendez-vous par année")} isEmpty={rows.length === 0}
      chart={<Bars data={data} series={statusLabelled()} stacked />}
      columns={[{ label: t("Année") }, ...statusLabelled().map((st) => ({ label: st.label, num: true })), { label: t("Total"), num: true }]}
      rows={data.map((r) => [r.label as string, ...STATUS_SERIES.map((st) => fmtCount(r[st.key] as number)),
        fmtCount(sum(STATUS_SERIES, (st) => r[st.key] as number))])} />
  );
}

/** Chart and table of the amounts invoiced and collected per month (administrator). */
export function MoneyCard({ s }: { s: Pick<AdminStatistics, "period" | "invoicing" | "payments"> }) {
  // Exact decimal strings summed in millimes; numbers are used only for bar heights.
  const data = monthsBetween(s.period.from, s.period.to).map((m) => {
    const invoicedTnd = sumAmounts(s.invoicing.filter((x) => x.month === m).map((x) => x.invoicedTnd));
    const collectedTnd = sumAmounts(s.payments.filter((x) => x.month === m).map((x) => x.collectedTnd));
    return { label: fmtMonth(m), invoiced: Number(invoicedTnd), collected: Number(collectedTnd), invoicedTnd, collectedTnd };
  });
  return (
    <ChartCard title={t("Facturé et encaissé par mois")}
      isEmpty={s.invoicing.length === 0 && s.payments.length === 0}
      chart={<Bars data={data} integer={false} series={[
        { key: "invoiced", label: t("Facturé"), color: SERIES_1, format: (r) => fmtTnd(r.invoicedTnd as string) },
        { key: "collected", label: t("Encaissé"), color: SERIES_2, format: (r) => fmtTnd(r.collectedTnd as string) },
      ]} />}
      columns={[{ label: t("Mois") }, { label: t("Facturé"), num: true }, { label: t("Encaissé"), num: true }]}
      rows={data.map((r) => [r.label, fmtTnd(r.invoicedTnd), fmtTnd(r.collectedTnd)])} />
  );
}
