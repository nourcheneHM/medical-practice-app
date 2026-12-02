import { t } from "../../i18n";
import { useState, type ReactNode } from "react";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { ErrorBox, Loading, PageHeader } from "../../components/ui";
import {
  DEFAULT_MONTHS, statisticsApi, type DoctorStatistics as DoctorStats, type LeadTime, type Months, type Outcomes,
  type SecretaryStatistics as SecretaryStats,
} from "../../services/api/statistics";
import { NOTIFICATION_STATUS, NOTIFICATION_TYPE, label } from "../../i18n/labels";
import type { NotificationStatus } from "../../types/domain";
import {
  AppointmentsByStatusCard, Bars, ChartCard, Lines, PeriodSelect, SERIES_1, Section, StatGrid, StatTile, TableCard,
  fmtCount, fmtHours, fmtMonth, fmtRate, fmtWeek, monthsBetween, rate, sum,
} from "./parts";

function usePeriodStats<T>(load: (m: Months) => Promise<T>) {
  const [months, setMonths] = useState<Months>(DEFAULT_MONTHS);
  const stats = useAsync(() => load(months), [months]);
  return { months, setMonths, stats };
}

function OutcomeTiles({ outcomes }: { outcomes: Outcomes[] }) {
  const booked = sum(outcomes, (o) => o.booked);
  const completed = sum(outcomes, (o) => o.completed);
  const noShow = sum(outcomes, (o) => o.noShow);
  const cancelled = sum(outcomes, (o) => o.cancelled);
  return (
    <>
      <StatTile label={t("Rendez-vous pris")} value={fmtCount(booked)} />
      <StatTile label={t("Terminés")} value={fmtCount(completed)} />
      <StatTile label={t("Taux d'absence")} value={fmtRate(rate(noShow, completed + noShow))} hint={t("{n} absences", { n: fmtCount(noShow) })} />
      <StatTile label={t("Taux d'annulation")} value={fmtRate(rate(cancelled, booked))} hint={t("{n} annulations", { n: fmtCount(cancelled) })} />
    </>
  );
}

const outcomeColumns = () => [{ label: t("Mois") }, { label: t("Pris"), num: true }, { label: t("Terminés"), num: true }, { label: t("Absences"), num: true },
  { label: t("Annulés"), num: true }, { label: t("Taux d'absence"), num: true }, { label: t("Taux d'annulation"), num: true }];
const outcomeRows = (rows: Outcomes[]) => rows.map((o) => [fmtMonth(o.month), fmtCount(o.booked), fmtCount(o.completed), fmtCount(o.noShow),
  fmtCount(o.cancelled), fmtRate(o.noShowRate), fmtRate(o.cancellationRate)]);

function LeadTimeTable({ rows }: { rows: LeadTime[] }) {
  return (
    <TableCard title={t("Délai de réservation")} sub={t("Temps entre la prise du rendez-vous et le rendez-vous : médiane et 90ᵉ centile.")}
      columns={[{ label: t("Mois") }, { label: t("Rendez-vous"), num: true }, { label: t("Médiane"), num: true }, { label: t("90ᵉ centile"), num: true }]}
      rows={rows.map((l) => [fmtMonth(l.month), fmtCount(l.appointments), fmtHours(l.medianLeadHours), fmtHours(l.p90LeadHours)])} />
  );
}

function Frame({ title, sub, months, setMonths, children }: { title: string; sub: string; months: Months; setMonths: (m: Months) => void; children: ReactNode }) {
  return (
    <div>
      <PageHeader title={title} sub={sub} actions={<div className="stats-actions"><PeriodSelect value={months} onChange={setMonths} /></div>} />
      {children}
    </div>
  );
}

// ================================================================== DOCTOR

/** DOCTOR: the doctor's own figures only (the backend filters on the token's user); no amounts. */
export function DoctorStatistics() {
  useDocumentTitle(t("Mes statistiques"));
  const { months, setMonths, stats } = usePeriodStats(statisticsApi.doctor);
  return (
    <Frame title={t("Mes statistiques")} sub={t("Votre activité uniquement : rendez-vous, occupation et activité médicale (nombres).")} months={months} setMonths={setMonths}>
      {stats.loading && !stats.data && <Loading label={t("Chargement des statistiques…")} />}
      {stats.error && <ErrorBox error={stats.error} onRetry={stats.reload} />}
      {stats.data && !stats.error && <DoctorBody s={stats.data} busy={stats.loading} />}
    </Frame>
  );
}

function DoctorBody({ s, busy }: { s: DoctorStats; busy: boolean }) {
  const months = monthsBetween(s.period.from, s.period.to);
  const utilisation = rate(sum(s.workload, (w) => w.bookedMinutes), sum(s.workload, (w) => w.workingMinutes));
  const weeks = s.workload.map((w) => ({ label: fmtWeek(w.week), week: w.week, rate: w.utilisationRate }));
  return (
    <div className={`stats-body${busy ? " is-busy" : ""}`} aria-busy={busy}>
      <Section title={t("Rendez-vous")}>
        <StatGrid>
          <OutcomeTiles outcomes={s.outcomes} />
          <StatTile label={t("Taux d'occupation")} value={fmtRate(utilisation)} hint={t("Minutes réservées / minutes de travail")} />
        </StatGrid>
        <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={months} sub={t("Vos rendez-vous, selon leur date.")} />
        <TableCard title={t("Résultats par mois")} columns={outcomeColumns()} rows={outcomeRows(s.outcomes)} />
        <LeadTimeTable rows={s.leadTimes} />
      </Section>
      <Section title={t("Occupation")}>
        <ChartCard title={t("Taux d'occupation par semaine")} sub={t("Minutes réservées (hors annulations) / minutes de travail ; vos horaires actuels sont appliqués à chaque semaine.")}
          isEmpty={s.workload.length === 0}
          chart={<Lines percent data={weeks} series={[{ key: "rate", label: t("Occupation"), color: SERIES_1, format: (r) => fmtRate(r.rate as number | null) }]} />}
          columns={[{ label: t("Semaine du") }, { label: t("Réservé (min)"), num: true }, { label: t("Travail (min)"), num: true }, { label: t("Occupation"), num: true }]}
          rows={s.workload.map((w) => [fmtWeek(w.week), fmtCount(w.bookedMinutes), fmtCount(w.workingMinutes), fmtRate(w.utilisationRate)])} />
      </Section>
      <Section title={t("Activité médicale (nombres uniquement)")}>
        <TableCard title={t("Consultations et ordonnances par mois")}
          columns={[{ label: t("Mois") }, { label: t("Consultations finalisées"), num: true }, { label: t("Brouillons"), num: true },
            { label: t("Ordonnances émises"), num: true }, { label: t("Ordonnances annulées"), num: true }]}
          rows={s.clinicalActivity.map((c) => [fmtMonth(c.month), fmtCount(c.consultationsFinalized), fmtCount(c.consultationDrafts),
            fmtCount(c.prescriptionsIssued), fmtCount(c.prescriptionsCancelled)])} />
      </Section>
    </div>
  );
}

// ================================================================== SECRETARY

/** SECRETARY: practice-wide scheduling, patient files and e-mails; no amounts, no medical activity, no doctor breakdown. */
export function SecretaryStatistics() {
  useDocumentTitle(t("Statistiques"));
  const { months, setMonths, stats } = usePeriodStats(statisticsApi.secretary);
  return (
    <Frame title={t("Statistiques du cabinet")} sub={t("Rendez-vous, dossiers patients et e-mails, tous médecins confondus.")} months={months} setMonths={setMonths}>
      {stats.loading && !stats.data && <Loading label={t("Chargement des statistiques…")} />}
      {stats.error && <ErrorBox error={stats.error} onRetry={stats.reload} />}
      {stats.data && !stats.error && <SecretaryBody s={stats.data} busy={stats.loading} />}
    </Frame>
  );
}

function SecretaryBody({ s, busy }: { s: SecretaryStats; busy: boolean }) {
  const months = monthsBetween(s.period.from, s.period.to);
  const failed = sum(s.notifications.filter((n) => n.status === "FAILED"), (n) => n.notifications);
  const notifTypes = [...new Set(s.notifications.map((n) => n.type))];
  const notifStatuses = [...new Set(s.notifications.map((n) => n.status))] as NotificationStatus[];
  const newFiles = months.map((m) => ({ label: fmtMonth(m), month: m, files: sum(s.patients.filter((p) => p.month === m), (p) => p.newFiles) }));
  return (
    <div className={`stats-body${busy ? " is-busy" : ""}`} aria-busy={busy}>
      <Section title={t("Rendez-vous")}>
        <StatGrid>
          <OutcomeTiles outcomes={s.outcomes} />
          <StatTile label={t("Reports")} value={fmtCount(sum(s.reschedules, (r) => r.reschedules))} />
        </StatGrid>
        <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={months} sub={t("Tous les médecins, selon la date du rendez-vous.")} />
        <TableCard title={t("Résultats par mois")} columns={outcomeColumns()} rows={outcomeRows(s.outcomes)} />
        <div className="grid cols-2 stats-pair">
          <LeadTimeTable rows={s.leadTimes} />
          <TableCard title={t("Reports par mois")} sub={t("Rendez-vous déplacés, dont vers un autre médecin.")}
            columns={[{ label: t("Mois") }, { label: t("Reports"), num: true }, { label: t("Autre médecin"), num: true }]}
            rows={s.reschedules.map((r) => [fmtMonth(r.month), fmtCount(r.reschedules), fmtCount(r.doctorChanges)])} />
        </div>
      </Section>
      <Section title={t("Dossiers patients")}>
        <StatGrid>
          <StatTile label={t("Nouveaux dossiers")} value={fmtCount(sum(s.patients, (p) => p.newFiles))} />
          <StatTile label={t("Avec compte en ligne")} value={fmtCount(sum(s.patients, (p) => p.withOnlineAccount))} hint={t("Parmi les nouveaux dossiers")} />
        </StatGrid>
        <ChartCard title={t("Nouveaux dossiers par mois")} isEmpty={s.patients.length === 0}
          chart={<Bars data={newFiles} series={[{ key: "files", label: t("Nouveaux dossiers"), color: SERIES_1 }]} />}
          columns={[{ label: t("Mois") }, { label: t("Nouveaux"), num: true }, { label: t("Avec compte en ligne"), num: true }, { label: t("Inactifs"), num: true }]}
          rows={s.patients.map((p) => [fmtMonth(p.month), fmtCount(p.newFiles), fmtCount(p.withOnlineAccount), fmtCount(p.inactive)])} />
      </Section>
      <Section title={t("E-mails")}>
        <StatGrid>
          <StatTile label={t("E-mails envoyés")} value={fmtCount(sum(s.notifications.filter((n) => n.status === "SENT"), (n) => n.notifications))} />
          <StatTile label={t("En échec")} value={fmtCount(failed)} hint={failed > 0 ? t("À suivre dans « Suivi des e-mails »") : undefined} />
        </StatGrid>
        <TableCard title={t("E-mails par type et par statut")} sub={t("Sur la période.")}
          columns={[{ label: t("Type") }, ...notifStatuses.map((st) => ({ label: label(NOTIFICATION_STATUS, st), num: true }))]}
          rows={notifTypes.map((t) => [label(NOTIFICATION_TYPE, t), ...notifStatuses.map((st) =>
            fmtCount(sum(s.notifications.filter((n) => n.type === t && n.status === st), (n) => n.notifications)))])} />
      </Section>
    </div>
  );
}
