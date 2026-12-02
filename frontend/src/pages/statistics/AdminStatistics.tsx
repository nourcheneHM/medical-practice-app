import { t } from "../../i18n";
import { useState } from "react";
import { Link } from "react-router-dom";
import { ExternalLink, FileSpreadsheet } from "lucide-react";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { ErrorBox, Loading, PageHeader } from "../../components/ui";
import { DEFAULT_MONTHS, statisticsApi, type AdminStatistics as Stats, type Months } from "../../services/api/statistics";
import { NOTIFICATION_STATUS, NOTIFICATION_TYPE, PAYMENT_METHOD, label } from "../../i18n/labels";
import type { NotificationStatus } from "../../types/domain";
import { fmtTnd, sumAmounts } from "../../utils/format";
import { config } from "../../config";
import {
  AppointmentsByStatusCard, Bars, ChartCard, PeriodSelect, SERIES_1, SERIES_2, Section, StatGrid, StatTile, TableCard,
  fmtCount, fmtHours, fmtMonth, fmtRate, monthsBetween, rate, sum,
} from "./parts";

/** ADMIN: practice-wide statistics, the same figures as the reporting views (and the CSV export). */
export function AdminStatistics() {
  useDocumentTitle(t("Statistiques"));
  const [months, setMonths] = useState<Months>(DEFAULT_MONTHS);
  const stats = useAsync(() => statisticsApi.admin(months), [months]);
  return (
    <div>
      <PageHeader title={t("Statistiques du cabinet")} sub={t("Chiffres agrégés et anonymes : aucun patient n'est identifiable.")}
        actions={(
          <div className="stats-actions">
            <PeriodSelect value={months} onChange={setMonths} />
            <Link className="btn secondary small" to="/app/reporting"><FileSpreadsheet size={15} /> {t("Export CSV")}</Link>
            {config.metabaseUrl && (
              <a className="btn secondary small" href={config.metabaseUrl} target="_blank" rel="noopener noreferrer">
                {t("Ouvrir Metabase")} <ExternalLink size={13} aria-hidden="true" /><span className="sr-only"> {t("(nouvel onglet)")}</span>
              </a>
            )}
          </div>
        )} />
      {stats.loading && !stats.data && <Loading label={t("Chargement des statistiques…")} />}
      {stats.error && <ErrorBox error={stats.error} onRetry={stats.reload} />}
      {stats.data && !stats.error && <AdminBody s={stats.data} busy={stats.loading} />}
    </div>
  );
}

function AdminBody({ s, busy }: { s: Stats; busy: boolean }) {
  const months = monthsBetween(s.period.from, s.period.to);
  const doctorName = (id: string) => s.doctors.find((d) => d.doctorId === id)?.displayName ?? t("Médecin");

  const booked = sum(s.outcomes, (o) => o.booked);
  const completed = sum(s.outcomes, (o) => o.completed);
  const noShow = sum(s.outcomes, (o) => o.noShow);
  const cancelled = sum(s.outcomes, (o) => o.cancelled);

  // Per doctor over the period: rates recomputed from the counts (never averaged).
  const perDoctor = s.doctors.map((d) => {
    const o = s.outcomes.filter((x) => x.doctorId === d.doctorId);
    const w = s.workload.filter((x) => x.doctorId === d.doctorId);
    const b = sum(o, (x) => x.booked), c = sum(o, (x) => x.completed), n = sum(o, (x) => x.noShow), k = sum(o, (x) => x.cancelled);
    return {
      d, booked: b, completed: c, noShow: n, cancelled: k,
      reschedules: sum(s.reschedules.filter((x) => x.doctorId === d.doctorId), (x) => x.reschedules),
      utilisation: rate(sum(w, (x) => x.bookedMinutes), sum(w, (x) => x.workingMinutes)),
    };
  }).filter((r) => r.booked > 0 || r.reschedules > 0 || r.utilisation !== null);

  const medical = s.doctors.map((d) => {
    const m = s.medicalActivity.filter((x) => x.doctorId === d.doctorId);
    return {
      d, finalized: sum(m, (x) => x.consultationsFinalized), drafts: sum(m, (x) => x.consultationDrafts),
      issued: sum(m, (x) => x.prescriptionsIssued), rxCancelled: sum(m, (x) => x.prescriptionsCancelled), documents: sum(m, (x) => x.documentsUploaded),
    };
  }).filter((r) => r.finalized + r.drafts + r.issued + r.rxCancelled + r.documents > 0);

  // Money: exact decimal strings summed in millimes; numbers are used only for bar heights.
  const invoicedByMonth = months.map((m) => sumAmounts(s.invoicing.filter((x) => x.month === m).map((x) => x.invoicedTnd)));
  const collectedByMonth = months.map((m) => sumAmounts(s.payments.filter((x) => x.month === m).map((x) => x.collectedTnd)));
  const moneyData = months.map((m, i) => ({
    month: m, label: fmtMonth(m), invoiced: Number(invoicedByMonth[i]), collected: Number(collectedByMonth[i]),
    invoicedTnd: invoicedByMonth[i], collectedTnd: collectedByMonth[i],
  }));
  const invoiced = sumAmounts(invoicedByMonth);
  const collected = sumAmounts(collectedByMonth);
  const outstanding = sumAmounts(s.receivables.map((r) => r.outstandingTnd));
  const online = sumAmounts(s.onlinePayments.map((r) => r.amountTnd));
  const methods = [...new Set(s.payments.map((p) => p.method))];

  const bands = [...s.ageBands].sort((a, b) => a.bandOrder - b.bandOrder);
  const hiddenBands = bands.filter((b) => b.suppressed);
  const notifKeys = [...new Set(s.notifications.map((n) => n.type))];
  const notifStatuses = [...new Set(s.notifications.map((n) => n.status))] as NotificationStatus[];

  return (
    <div className={`stats-body${busy ? " is-busy" : ""}`} aria-busy={busy}>
      <Section title={t("Rendez-vous")}>
        <StatGrid>
          <StatTile label={t("Rendez-vous pris")} value={fmtCount(booked)} hint={t("{n} terminés", { n: fmtCount(completed) })} />
          <StatTile label={t("Taux d'absence")} value={fmtRate(rate(noShow, completed + noShow))} hint={t("{n} absences", { n: fmtCount(noShow) })} />
          <StatTile label={t("Taux d'annulation")} value={fmtRate(rate(cancelled, booked))} hint={t("{n} annulations", { n: fmtCount(cancelled) })} />
          <StatTile label={t("Nouveaux dossiers patients")} value={fmtCount(sum(s.patients, (p) => p.newFiles))} />
        </StatGrid>
        <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={months} sub={t("Tous les médecins, selon la date du rendez-vous.")} />
        <TableCard title={t("Par médecin")} sub={t("Sur la période. Taux d'occupation : minutes réservées / minutes de travail (horaires actuels).")}
          columns={[{ label: t("Médecin") }, { label: t("Pris"), num: true }, { label: t("Terminés"), num: true }, { label: t("Absences"), num: true },
            { label: t("Annulés"), num: true }, { label: t("Taux d'absence"), num: true }, { label: t("Taux d'annulation"), num: true },
            { label: t("Reports"), num: true }, { label: t("Occupation"), num: true }]}
          rows={perDoctor.map((r) => [r.d.displayName, fmtCount(r.booked), fmtCount(r.completed), fmtCount(r.noShow), fmtCount(r.cancelled),
            fmtRate(rate(r.noShow, r.completed + r.noShow)), fmtRate(rate(r.cancelled, r.booked)), fmtCount(r.reschedules), fmtRate(r.utilisation)])} />
        <TableCard title={t("Délai de réservation")} sub={t("Temps entre la prise du rendez-vous et le rendez-vous : médiane et 90ᵉ centile, par mois.")}
          columns={[{ label: t("Mois") }, { label: t("Médecin") }, { label: t("Rendez-vous"), num: true }, { label: t("Médiane"), num: true }, { label: t("90ᵉ centile"), num: true }]}
          rows={s.leadTimes.map((l) => [fmtMonth(l.month), doctorName(l.doctorId), fmtCount(l.appointments), fmtHours(l.medianLeadHours), fmtHours(l.p90LeadHours)])} />
      </Section>

      <Section title={t("Patients")}>
        <div className="grid cols-2 stats-pair">
          <ChartCard title={t("Patients par tranche d'âge")} sub={t("Âge actuel, tous les dossiers.")}
            isEmpty={bands.length === 0}
            chart={<Bars data={bands.map((b) => ({ label: b.ageBand, patients: b.suppressed ? null : b.patients }))}
              series={[{ key: "patients", label: t("Patients"), color: SERIES_1 }]} />}
            note={hiddenBands.length > 0
              ? t("Masqué (moins de 5 patients, règle k = 5) : {bands}.", { bands: hiddenBands.map((b) => b.ageBand).join(", ") })
              : undefined}
            columns={[{ label: t("Tranche d'âge") }, { label: t("Patients"), num: true }]}
            rows={bands.map((b) => [b.ageBand, b.suppressed || b.patients === null
              ? <span className="muted" key="m">{t("Masqué (moins de 5)")}</span>
              : fmtCount(b.patients)])} />
          <TableCard title={t("Nouveaux dossiers par mois")} sub={t("« Compte en ligne » et « inactifs » : état actuel des dossiers créés ce mois-là.")}
            columns={[{ label: t("Mois") }, { label: t("Nouveaux"), num: true }, { label: t("Avec compte en ligne"), num: true }, { label: t("Inactifs"), num: true }]}
            rows={s.patients.map((p) => [fmtMonth(p.month), fmtCount(p.newFiles), fmtCount(p.withOnlineAccount), fmtCount(p.inactive)])} />
        </div>
      </Section>

      <Section title={t("Activité médicale (nombres uniquement)")}>
        <TableCard title={t("Par médecin")} sub={t("Aucun contenu médical : seulement des nombres.")}
          columns={[{ label: t("Médecin") }, { label: t("Consultations finalisées"), num: true }, { label: t("Brouillons"), num: true },
            { label: t("Ordonnances émises"), num: true }, { label: t("Ordonnances annulées"), num: true }, { label: t("Documents déposés"), num: true }]}
          rows={medical.map((r) => [r.d.displayName, fmtCount(r.finalized), fmtCount(r.drafts), fmtCount(r.issued), fmtCount(r.rxCancelled), fmtCount(r.documents)])} />
      </Section>

      <Section title={t("Finances")}>
        <StatGrid>
          <StatTile label={t("Facturé")} value={fmtTnd(invoiced)} hint={t("Factures émises, hors annulées")} />
          <StatTile label={t("Encaissé")} value={fmtTnd(collected)} hint={t("Paiements, hors paiements corrigés")} />
          <StatTile label={t("Restant dû aujourd'hui")} value={fmtTnd(outstanding)} hint={t("Toutes les factures émises non soldées")} />
          <StatTile label={t("Paiements en ligne")} value={fmtTnd(online)} />
        </StatGrid>
        <ChartCard title={t("Facturé et encaissé par mois")} sub={t("Facturé : selon le mois d'émission. Encaissé : selon le mois du paiement.")}
          isEmpty={s.invoicing.length === 0 && s.payments.length === 0}
          chart={<Bars data={moneyData} integer={false} series={[
            { key: "invoiced", label: t("Facturé"), color: SERIES_1, format: (r) => fmtTnd(r.invoicedTnd as string) },
            { key: "collected", label: t("Encaissé"), color: SERIES_2, format: (r) => fmtTnd(r.collectedTnd as string) },
          ]} />}
          columns={[{ label: t("Mois") }, { label: t("Facturé"), num: true }, { label: t("Encaissé"), num: true }]}
          rows={moneyData.map((r) => [r.label, fmtTnd(r.invoicedTnd), fmtTnd(r.collectedTnd)])} />
        <div className="grid cols-2 stats-pair">
          <TableCard title={t("Encaissements par mode de paiement")} sub={t("Sur la période.")}
            columns={[{ label: t("Mode") }, { label: t("Paiements"), num: true }, { label: t("Montant"), num: true }, { label: t("Corrigés"), num: true }]}
            rows={methods.map((m) => {
              const rows = s.payments.filter((p) => p.method === m);
              return [label(PAYMENT_METHOD, m), fmtCount(sum(rows, (p) => p.payments)), fmtTnd(sumAmounts(rows.map((p) => p.collectedTnd))),
                `${fmtCount(sum(rows, (p) => p.correctedPayments))} (${fmtTnd(sumAmounts(rows.map((p) => p.correctedTnd)))})`];
            })} />
          <TableCard title={t("Ancienneté des impayés")} sub={t("Aujourd'hui, en jours depuis l'émission.")}
            columns={[{ label: t("Ancienneté") }, { label: t("Factures"), num: true }, { label: t("Restant dû"), num: true }]}
            rows={[...s.receivables].sort((a, b) => a.bucketOrder - b.bucketOrder).map((r) => [t("{n} jours", { n: r.bucket }), fmtCount(r.invoices), fmtTnd(r.outstandingTnd)])} />
        </div>
        <TableCard title={t("Facturation par mois et par médecin")}
          columns={[{ label: t("Mois") }, { label: t("Médecin") }, { label: t("Émises"), num: true }, { label: t("Annulées"), num: true },
            { label: t("Facturé"), num: true }, { label: t("Payé"), num: true }, { label: t("Restant dû"), num: true }]}
          rows={s.invoicing.map((r) => [fmtMonth(r.month), doctorName(r.doctorId), fmtCount(r.invoicesIssued), fmtCount(r.invoicesCancelled),
            fmtTnd(r.invoicedTnd), fmtTnd(r.paidTnd), fmtTnd(r.outstandingTnd)])} />
        <TableCard title={t("Paiements en ligne (Stripe, mode test)")} sub={t("Montant crédité en TND et montant débité en USD ; tentatives selon leur issue.")}
          columns={[{ label: t("Mois") }, { label: t("Paiements"), num: true }, { label: t("Montant"), num: true }, { label: t("Débité"), num: true },
            { label: t("Tentatives"), num: true }, { label: t("Abouties"), num: true }, { label: t("Expirées"), num: true }, { label: t("Échouées"), num: true }, { label: t("En cours"), num: true }]}
          rows={s.onlinePayments.map((r) => [fmtMonth(r.month), fmtCount(r.payments), fmtTnd(r.amountTnd), fmtTnd(r.providerAmountUsd, "USD"),
            fmtCount(r.checkoutAttempts), fmtCount(r.attemptsCompleted), fmtCount(r.attemptsExpired), fmtCount(r.attemptsFailed), fmtCount(r.attemptsOpen)])} />
      </Section>

      <Section title={t("E-mails")}>
        <TableCard title={t("E-mails par type et par statut")} sub={t("Sur la période.")}
          columns={[{ label: t("Type") }, ...notifStatuses.map((st) => ({ label: label(NOTIFICATION_STATUS, st), num: true }))]}
          rows={notifKeys.map((t) => [label(NOTIFICATION_TYPE, t), ...notifStatuses.map((st) =>
            fmtCount(sum(s.notifications.filter((n) => n.type === t && n.status === st), (n) => n.notifications)))])} />
      </Section>
    </div>
  );
}
