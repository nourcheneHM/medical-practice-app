import { useState, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { AlertTriangle, BarChart3, Link2, MailWarning } from "lucide-react";
import { appointmentsApi } from "../../services/api/scheduling";
import { billingAdminApi, notificationsApi } from "../../services/api/billing";
import { adminPeopleApi } from "../../services/api/people";
import { statisticsApi, type StatsPeriod } from "../../services/api/statistics";
import type { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle, useNow } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { Card, Empty, ErrorBox, Loading, PageHeader } from "../../components/ui";
import { AppointmentModal } from "../../components/staff/AppointmentModal";
import { BusyHours } from "../../components/staff/BusyHours";
import { DayTimeline } from "../../components/staff/DayTimeline";
import { AnalyticsAssistant } from "../../components/ai/AnalyticsAssistant";
import { PAYMENT_METHOD, PAYMENT_STATUS } from "../../i18n/labels";
import type { Appointment } from "../../types/domain";
import { addDays, fmtTime, fmtTnd, sumAmounts, toInstantParam, todayKey } from "../../utils/format";
import { config } from "../../config";
import { t } from "../../i18n";
import { AppointmentsByStatusCard, MoneyCard, StatGrid, StatTile, fmtCount, fmtRate, monthsBetween, rate, sum } from "../statistics/parts";

const MONTHS = 6;

interface Loaded<T> { data?: T; error: ApiError | null; reload: () => void }

/** A key figure of a request: "…" while it loads, "-" when it failed (never 0). */
const figure = <T,>(r: Loaded<T>, pick: (d: T) => ReactNode) => (r.data !== undefined ? pick(r.data) : r.error ? "-" : "…");

/** Operational home; the full figures have their own page, « Statistiques » (OBS-25). */
export function Dashboard() {
  useDocumentTitle(t("Accueil"));
  const { user } = useAuth();
  return (
    <div>
      <PageHeader hello title={t("Aujourd'hui")} actions={<Link className="btn secondary small" to="/app/statistics"><BarChart3 size={15} /> {t("Statistiques")}</Link>} />
      {user?.role === "ADMIN" ? <AdminHome /> : user?.role === "SECRETARY" ? <SecretaryHome /> : <DoctorHome />}
    </div>
  );
}

function DoctorHome() {
  const today = useToday();
  const stats = useAsync(() => statisticsApi.doctor(MONTHS), []);
  const period = t("{n} derniers mois", { n: MONTHS });
  return (
    <>
      <StatGrid>
        <TodayTile today={today} />
        <StatTile label={t("Taux d'occupation")} hint={period} trend={stats.data?.workload.slice(-12).map((w) => w.utilisationRate)}
          value={figure(stats, (s) => fmtRate(rate(sum(s.workload, (w) => w.bookedMinutes), sum(s.workload, (w) => w.workingMinutes))))} />
        <StatTile label={t("Taux d'absence")} hint={period} trend={stats.data?.outcomes.map((o) => o.noShowRate)} value={figure(stats, (s) => noShowRate(s.outcomes))} />
        <StatTile label={t("Consultations finalisées")} hint={t("Ce mois-ci")} trend={stats.data?.clinicalActivity.map((c) => c.consultationsFinalized)}
          value={figure(stats, (s) => fmtCount(sum(s.clinicalActivity.filter((c) => isLastMonth(c, s.period)), (c) => c.consultationsFinalized)))} />
      </StatGrid>
      <div className="dash">
        <TodayCard today={today} />
        <div className="stack">
          <StatsCard stats={stats}>{(s) => <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={monthsBetween(s.period.from, s.period.to)} />}</StatsCard>
          <BusyHours />
          {config.assistantEnabled && <AnalyticsAssistant compact />}
        </div>
      </div>
    </>
  );
}

function SecretaryHome() {
  const today = useToday();
  const stats = useAsync(() => statisticsApi.secretary(MONTHS), []);
  const failed = useAsync(() => notificationsApi.list({ status: "FAILED", size: 1 }), []);
  const alerts = useAsync(() => billingAdminApi.alerts(false), []);
  const period = t("{n} derniers mois", { n: MONTHS });
  return (
    <>
      <StatGrid>
        <TodayTile today={today} />
        <StatTile label={t("Nouveaux dossiers")} hint={t("Ce mois-ci")} trend={stats.data?.patients.map((p) => p.newFiles)} value={figure(stats, newFiles)} />
        <StatTile label={t("Taux d'absence")} hint={period} trend={stats.data?.outcomes.map((o) => o.noShowRate)} value={figure(stats, (s) => noShowRate(s.outcomes))} />
        <StatTile label={t("Taux d'annulation")} hint={period} trend={stats.data?.outcomes.map((o) => o.cancellationRate)} value={figure(stats, (s) => fmtRate(rate(sum(s.outcomes, (o) => o.cancelled), sum(s.outcomes, (o) => o.booked))))} />
      </StatGrid>
      <div className="dash">
        <TodayCard today={today} byDoctor />
        <div className="stack">
          <Card title={t("À traiter")}>
            <div className="task-list">
              <Link to="/app/notifications" state={{ status: "FAILED" }}><MailWarning size={18} color="var(--bad)" /><span>{t("E-mails en échec")}</span><b>{figure(failed, (d) => d.totalElements)}</b></Link>
              <Link to="/app/invoices" state={{ tab: "alerts" }}><AlertTriangle size={18} color="var(--warn)" /><span>{t("Alertes de paiement non traitées")}</span><b>{figure(alerts, (d) => d.length)}</b></Link>
            </div>
          </Card>
          <StatsCard stats={stats}>{(s) => <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={monthsBetween(s.period.from, s.period.to)} />}</StatsCard>
          <BusyHours />
        </div>
      </div>
    </>
  );
}

function AdminHome() {
  const today = todayKey();
  const stats = useAsync(() => statisticsApi.admin(MONTHS), []);
  const links = useAsync(() => adminPeopleApi.pendingLinks({ size: 1 }), []);
  const alerts = useAsync(() => billingAdminApi.alerts(false), []);
  // An administrator has no access to the appointments: their day is the money received.
  const payments = useAsync(() => billingAdminApi.ledger({ from: today, to: today, size: 8 }), [today]);
  return (
    <>
      <StatGrid>
        <StatTile label={t("Rendez-vous pris")} hint={t("Ce mois-ci")} value={figure(stats, (s) => fmtCount(sum(s.outcomes.filter((o) => isLastMonth(o, s.period)), (o) => o.booked)))} />
        <StatTile label={t("Nouveaux dossiers")} hint={t("Ce mois-ci")} value={figure(stats, newFiles)} />
        <StatTile label={t("Encaissé")} hint={t("Ce mois-ci")} value={figure(stats, (s) => fmtTnd(sumAmounts(s.payments.filter((p) => isLastMonth(p, s.period)).map((p) => p.collectedTnd))))} />
        <StatTile label={t("Restant dû")} hint={t("Aujourd'hui")} value={figure(stats, (s) => fmtTnd(sumAmounts(s.receivables.map((r) => r.outstandingTnd))))} />
      </StatGrid>
      <div className="dash">
        <StatsCard stats={stats}>{(s) => <MoneyCard s={s} />}</StatsCard>
        <div className="stack">
          <Card title={t("À traiter")}>
            <div className="task-list">
              <Link to="/app/patient-links"><Link2 size={18} color="var(--p)" /><span>{t("Comptes à rattacher")}</span><b>{figure(links, (d) => d.totalElements)}</b></Link>
              <Link to="/app/billing" state={{ tab: "alerts" }}><AlertTriangle size={18} color="var(--warn)" /><span>{t("Alertes de paiement non traitées")}</span><b>{figure(alerts, (d) => d.length)}</b></Link>
            </div>
          </Card>
          <Card title={t("Encaissements du jour")} actions={<Link to="/app/billing" state={{ tab: "ledger" }}>{t("Registre des paiements")}</Link>}>
            {payments.error ? <div className="pad"><ErrorBox error={payments.error} onRetry={payments.reload} /></div>
              : !payments.data ? <Loading />
              : payments.data.content.length === 0 ? <Empty text={t("Aucun encaissement aujourd'hui.")} /> : (
                <ol className="timeline moments">
                  {payments.data.content.map((p) => (
                    <li key={p.paymentId}>
                      <time dateTime={p.paidAt}>{fmtTime(p.paidAt)}</time>
                      <span>{PAYMENT_METHOD[p.method]} <span className="muted small">{p.invoiceNumber}</span></span>
                      {p.status === "CORRECTED" && <span className="chip c-grey">{PAYMENT_STATUS[p.status]}</span>}
                      <b className="right num">{fmtTnd(p.amount, p.currency)}</b>
                    </li>
                  ))}
                </ol>
              )}
          </Card>
        </div>
      </div>
    </>
  );
}

// ---------------------------------------------------------------- shared pieces

/** Today's appointments without the cancelled ones, in order. */
function useToday() {
  const today = todayKey();
  return useAsync(async () => (await appointmentsApi.list({ from: toInstantParam(today), to: toInstantParam(addDays(today, 1)) }))
    .filter((a) => a.status !== "ANNULE").sort((a, b) => a.start.localeCompare(b.start)), [today]);
}

const isLastMonth = (row: { month: string }, period: StatsPeriod) => row.month.slice(0, 7) === period.to.slice(0, 7);
const noShowRate = (o: { completed: number; noShow: number }[]) => fmtRate(rate(sum(o, (x) => x.noShow), sum(o, (x) => x.completed + x.noShow)));
const newFiles = (s: { period: StatsPeriod; patients: { month: string; newFiles: number }[] }) => fmtCount(sum(s.patients.filter((p) => isLastMonth(p, s.period)), (p) => p.newFiles));

function TodayTile({ today }: { today: Loaded<Appointment[]> }) {
  const now = useNow();
  const next = today.data?.find((a) => Date.parse(a.start) > now && a.status === "CONFIRME");
  return (
    <StatTile label={t("Rendez-vous aujourd'hui")} value={figure(today, (d) => fmtCount(d.length))}
      hint={next && t("Prochain à {time}", { time: fmtTime(next.start) })} />
  );
}

function TodayCard({ today, byDoctor }: { today: Loaded<Appointment[]>; byDoctor?: boolean }) {
  const [open, setOpen] = useState<Appointment | null>(null);
  return (
    <Card title={t("Rendez-vous du jour")} actions={<Link to="/app/agenda">{t("Ouvrir l'agenda")}</Link>}>
      {today.error ? <div className="pad"><ErrorBox error={today.error} onRetry={today.reload} /></div>
        : !today.data ? <Loading />
        : today.data.length === 0 ? <Empty text={t("Aucun rendez-vous aujourd'hui.")} />
        : <DayTimeline items={today.data} byDoctor={byDoctor} onOpen={setOpen} />}
      {open && <AppointmentModal a={open} onClose={() => setOpen(null)} onChanged={today.reload} />}
    </Card>
  );
}

function StatsCard<T>({ stats, children }: { stats: Loaded<T>; children: (s: T) => ReactNode }) {
  if (stats.data !== undefined) return <>{children(stats.data)}</>;
  return stats.error ? <ErrorBox error={stats.error} onRetry={stats.reload} /> : <Card><Loading label={t("Chargement des statistiques…")} /></Card>;
}
