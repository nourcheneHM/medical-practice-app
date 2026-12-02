import { useRef, useState } from "react";
import { ArrowRight, Sparkles } from "lucide-react";
import { askAnalytics, type AnalyticsAnswer } from "../../services/api/assistant";
import { messageFor } from "../../services/errors";
import { useAuth } from "../../contexts/AuthContext";
import { BarChart, type ChartSpec } from "./BarChart";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { getLocale, t } from "../../i18n";
import { fmtLocalDate, fmtTnd } from "../../utils/format";

const DOCTOR_SUGGESTIONS = [
  "Quel a été mon taux d'absence le mois dernier, par jour de la semaine ?",
  "Combien de rendez-vous ai-je eus ce mois-ci ?",
  "Quels jours ont le plus d'annulations ?",
  "Quel est le taux d'occupation de mon agenda ?",
  "Combien de temps à l'avance mes patients réservent-ils ?",
];
const ADMIN_SUGGESTIONS = [
  "Quel est le chiffre d'affaires des 3 derniers mois ?",
  "Quel a été le taux d'absence du cabinet ce mois-ci ?",
  "Combien de rendez-vous par mois cette année ?",
  "Quels jours ont le plus d'annulations ?",
  "Quel est le taux d'occupation des médecins ?",
];

const PERIOD: Record<string, string> = {
  THIS_WEEK: "Cette semaine", LAST_WEEK: "Semaine dernière", THIS_MONTH: "Ce mois-ci", LAST_MONTH: "Mois dernier",
  LAST_3_MONTHS: "3 derniers mois", LAST_6_MONTHS: "6 derniers mois", THIS_YEAR: "Cette année", LAST_12_MONTHS: "12 derniers mois",
};

interface Turn {
  question: string;
  answer?: AnalyticsAnswer;
  error?: string;
}

const num = (v: unknown) => (typeof v === "number" ? v : typeof v === "string" ? Number(v) : NaN);
const pct = (v: unknown) => (v === null || v === undefined || Number.isNaN(num(v)) ? "–" : `${new Intl.NumberFormat(getLocale(), { maximumFractionDigits: 1 }).format(num(v) * 100)} %`);
const int = (v: unknown) => new Intl.NumberFormat(getLocale()).format(Number.isNaN(num(v)) ? 0 : num(v));

/** Label of a point: a month (YYYY-MM), an ISO weekday (1–7), a week (its Monday) or an appointment status. */
function pointLabel(a: AnalyticsAnswer, label: string): string {
  if (a.breakdown === "WEEKDAY") return new Intl.DateTimeFormat(getLocale(), { weekday: "short", timeZone: "UTC" }).format(new Date(Date.UTC(2024, 0, Number(label)))); // 2024-01-01 was a Monday
  if (a.breakdown === "STATUS") return APPOINTMENT_STATUS[label as keyof typeof APPOINTMENT_STATUS] ?? label;
  if (a.breakdown === "WEEK") return new Intl.DateTimeFormat(getLocale(), { day: "numeric", month: "short", timeZone: "UTC" }).format(new Date(`${label}T12:00:00Z`));
  const [y, m] = label.split("-").map(Number);
  return new Intl.DateTimeFormat(getLocale(), { month: "short", year: "2-digit", timeZone: "UTC" }).format(new Date(Date.UTC(y, m - 1, 15)));
}

/** The sentence of an answer, written by the screen from the figures (never by the model). */
export function describe(a: AnalyticsAnswer): string {
  const s = a.summary;
  const period = `${t(PERIOD[a.period.key])} (${fmtLocalDate(a.period.from)} – ${fmtLocalDate(a.period.to)})`;
  if (a.refused === "AMOUNTS_ADMIN_ONLY") return t("Les montants sont réservés à l'administrateur. Vos statistiques portent sur les rendez-vous, les absences, l'occupation et les délais de réservation.");
  switch (a.function) {
    case "APPOINTMENTS":
      return t("{period} : {total} rendez-vous, dont {completed} terminés et {noShow} absences ; annulés en plus : {cancelled}.", { total: int(s.total), period, completed: int(s.completed), noShow: int(s.noShow), cancelled: int(s.cancelled) });
    case "NO_SHOW_RATE":
      return s.rate === null
        ? t("{period} : aucun rendez-vous passé, donc pas de taux d'absence.", { period })
        : t("{period} : taux d'absence de {rate} ({noShow} absences sur {seen} rendez-vous passés).", { period, rate: pct(s.rate), noShow: int(s.noShow), seen: int(s.seen) });
    case "CANCELLATIONS":
      return t("{period} : {cancelled} annulations sur {booked} rendez-vous pris ({rate}).", { cancelled: int(s.cancelled), booked: int(s.booked), period, rate: pct(s.rate) });
    case "OCCUPANCY":
      return s.rate === null
        ? t("{period} : aucun horaire de travail, donc pas de taux d'occupation.", { period })
        : t("{period} : taux d'occupation de {rate} ({booked} h réservées sur {working} h de consultation).", { period, rate: pct(s.rate), booked: int(Math.round(num(s.bookedMinutes) / 60)), working: int(Math.round(num(s.workingMinutes) / 60)) });
    case "LEAD_TIME":
      return s.medianHours === null || s.medianHours === undefined
        ? t("{period} : pas assez de rendez-vous pour calculer le délai de réservation.", { period })
        : t("{period} : délai médian de {hours} h entre la réservation et le rendez-vous (mois le plus récent).", { hours: int(s.medianHours), period });
    case "REVENUE":
      return t("{period} : {invoiced} facturés, {paid} encaissés, {outstanding} restant à encaisser.", { period, invoiced: fmtTnd(String(s.invoiced)), paid: fmtTnd(String(s.paid)), outstanding: fmtTnd(String(s.outstanding)) });
  }
}

const TITLES: Record<string, string> = {
  APPOINTMENTS: "Rendez-vous", NO_SHOW_RATE: "Taux d'absence", CANCELLATIONS: "Annulations", OCCUPANCY: "Taux d'occupation",
  LEAD_TIME: "Délai médian de réservation (h)", REVENUE: "Montant facturé (TND)",
};

export function chartOf(a: AnalyticsAnswer): ChartSpec | null {
  if (a.refused || !a.series.length) return null;
  const values = a.series.map((p) => (p.value === null ? 0 : num(p.value)));
  const percent = a.unit === "PERCENT";
  return {
    title: t(TITLES[a.function]),
    labels: a.series.map((p) => pointLabel(a, p.label)),
    values: percent ? values.map((v) => v * 100) : values,
    display: (v) => (percent ? `${new Intl.NumberFormat(getLocale(), { maximumFractionDigits: 0 }).format(v)}%` : a.unit === "TND" && v >= 1000 ? `${new Intl.NumberFormat(getLocale(), { maximumFractionDigits: 1 }).format(v / 1000)}k` : int(Math.round(v))),
    reference: percent && a.summary.rate !== null && a.summary.rate !== undefined ? { value: num(a.summary.rate) * 100, label: t("ligne pointillée = moyenne de la période") } : undefined,
  };
}

/** Rows of "View data": label and every figure of the point. */
function tableOf(a: AnalyticsAnswer) {
  const extraKeys = [...new Set(a.series.flatMap((p) => Object.keys(p.extra)))];
  const head = { noShow: "Absences", seen: "Passés", cancelled: "Annulés", booked: "Pris", bookedMinutes: "Minutes réservées", workingMinutes: "Minutes de consultation", appointments: "Rendez-vous", paid: "Encaissé", outstanding: "Reste à encaisser" } as Record<string, string>;
  const fmt = (v: unknown) => (a.unit === "TND" && typeof v === "string" ? fmtTnd(v) : a.unit === "PERCENT" && typeof v !== "string" ? pct(v) : v === null ? "–" : int(v));
  return {
    columns: ["", t(TITLES[a.function]), ...extraKeys.map((k) => t(head[k] ?? k))],
    rows: a.series.map((p) => [pointLabel(a, p.label), fmt(p.value), ...extraKeys.map((k) => (k === "paid" || k === "outstanding" ? fmtTnd(String(p.extra[k])) : int(p.extra[k])))]),
  };
}

/**
 * Statistics assistant (optional AI, G-33): plain-language questions answered with aggregated figures, a chart and the
 * data. A doctor gets their own figures only; amounts are for the administrator.
 */
export function AnalyticsAssistant({ compact = false }: { compact?: boolean }) {
  const { user } = useAuth();
  const [turns, setTurns] = useState<Turn[]>([]);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [showData, setShowData] = useState<number | null>(null);
  const thread = useRef<HTMLDivElement>(null);
  const suggestions = user?.role === "ADMIN" ? ADMIN_SUGGESTIONS : DOCTOR_SUGGESTIONS;

  async function ask(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setText("");
    setBusy(true);
    setTurns((all) => [...all, { question: q }]);
    try {
      const answer = await askAnalytics(q);
      setTurns((all) => all.map((x, i) => (i === all.length - 1 ? { ...x, answer } : x)));
    } catch (e) {
      setTurns((all) => all.map((x, i) => (i === all.length - 1 ? { ...x, error: messageFor(e) } : x)));
    } finally {
      setBusy(false);
      setTimeout(() => thread.current?.scrollTo?.({ top: thread.current.scrollHeight, behavior: "smooth" }), 50);
    }
  }

  return (
    <section className="card ai-panel" aria-label={t("Assistant statistiques")} style={compact ? { minHeight: 0 } : undefined}>
      <div className="ai-head">
        <div className="spark"><Sparkles size={16} /></div>
        <h2>{t("Assistant statistiques")}</h2>
        <span className="pill">{user?.role === "ADMIN" ? t("Tout le cabinet") : t("Vos chiffres uniquement")}</span>
      </div>
      <div className="thread" ref={thread} aria-live="polite">
        {turns.length === 0 && <p className="muted small" style={{ margin: 0 }}>{t("Posez une question sur les rendez-vous, les absences, les annulations, l'occupation ou les délais de réservation. Les réponses utilisent uniquement des chiffres agrégés.")}</p>}
        {turns.map((turn, i) => {
          const a = turn.answer;
          const chart = a ? chartOf(a) : null;
          return (
            <div key={i} className="stack" style={{ gap: 10 }}>
              <div className="bubble-q">{turn.question}</div>
              {!a && !turn.error && <div className="bubble-a muted"><span className="spinner" /> {t("Calcul…")}</div>}
              {turn.error && <div className="bubble-a"><span className="kind k-ERROR">{t("Erreur")}</span> {turn.error}</div>}
              {a && (
                <div className="bubble-a" data-testid="analytics-answer">
                  <div>{describe(a)}</div>
                  {chart && <BarChart spec={chart} />}
                  {!a.refused && (
                    <div className="src">
                      <span className="lbl">{a.method === "MODEL" ? t("Question comprise par l'IA") : t("Question comprise par les règles")}</span>
                      <span>{t("Source : vues statistiques agrégées")}</span>
                      {a.series.length > 0 && <button className="link-btn right" onClick={() => setShowData(showData === i ? null : i)}>{showData === i ? t("Masquer les données") : t("Voir les données")}</button>}
                    </div>
                  )}
                  {showData === i && (
                    <div className="table-wrap" style={{ padding: 0 }}>
                      <table className="datatable">
                        <thead><tr>{tableOf(a).columns.map((c, k) => <th key={k}>{c}</th>)}</tr></thead>
                        <tbody>{tableOf(a).rows.map((r, k) => <tr key={k}>{r.map((v, j) => <td key={j}>{v}</td>)}</tr>)}</tbody>
                      </table>
                    </div>
                  )}
                </div>
              )}
            </div>
          );
        })}
      </div>
      <div className="chips">
        {suggestions.slice(0, compact ? 3 : 5).map((s) => <button key={s} onClick={() => ask(t(s))} disabled={busy}>{t(s)}</button>)}
      </div>
      <form className="ask" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
        <label className="sr-only" htmlFor="analytics-q">{t("Question sur les statistiques")}</label>
        <textarea id="analytics-q" rows={1} value={text} placeholder={t("Posez une question sur les statistiques…")} onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); ask(text); } }} maxLength={500} data-testid="analytics-input" />
        <button className="send" type="submit" disabled={busy || !text.trim()} aria-label={t("Envoyer")}><ArrowRight size={16} /></button>
      </form>
      <div className="priv">{t("Chiffres agrégés uniquement : aucun nom, aucune donnée médicale. Le modèle tourne sur le serveur du cabinet.")}</div>
    </section>
  );
}
