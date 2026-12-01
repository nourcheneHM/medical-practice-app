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
  useDocumentTitle("Statistiques");
  const [months, setMonths] = useState<Months>(DEFAULT_MONTHS);
  const stats = useAsync(() => statisticsApi.admin(months), [months]);
  return (
    <div>
      <PageHeader title="Statistiques du cabinet" sub="Chiffres agrégés et anonymes : aucun patient n'est identifiable."
        actions={(
          <div className="stats-actions">
            <PeriodSelect value={months} onChange={setMonths} />
            <Link className="btn secondary small" to="/app/reporting"><FileSpreadsheet size={15} /> Export CSV</Link>
            {config.metabaseUrl && (
              <a className="btn secondary small" href={config.metabaseUrl} target="_blank" rel="noopener noreferrer">
                Ouvrir Metabase <ExternalLink size={13} aria-hidden="true" /><span className="sr-only"> (nouvel onglet)</span>
              </a>
            )}
          </div>
        )} />
      {stats.loading && !stats.data && <Loading label="Chargement des statistiques…" />}
      {stats.error && <ErrorBox error={stats.error} onRetry={stats.reload} />}
      {stats.data && !stats.error && <AdminBody s={stats.data} busy={stats.loading} />}
    </div>
  );
}

function AdminBody({ s, busy }: { s: Stats; busy: boolean }) {
  const months = monthsBetween(s.period.from, s.period.to);
  const doctorName = (id: string) => s.doctors.find((d) => d.doctorId === id)?.displayName ?? "Médecin";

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
      <Section title="Rendez-vous">
        <StatGrid>
          <StatTile label="Rendez-vous pris" value={fmtCount(booked)} hint={`${fmtCount(completed)} terminés`} />
          <StatTile label="Taux d'absence" value={fmtRate(rate(noShow, completed + noShow))} hint={`${fmtCount(noShow)} absences`} />
          <StatTile label="Taux d'annulation" value={fmtRate(rate(cancelled, booked))} hint={`${fmtCount(cancelled)} annulations`} />
          <StatTile label="Nouveaux dossiers patients" value={fmtCount(sum(s.patients, (p) => p.newFiles))} />
        </StatGrid>
        <AppointmentsByStatusCard rows={s.appointmentsByStatus} months={months} sub="Tous les médecins, selon la date du rendez-vous." />
        <TableCard title="Par médecin" sub="Sur la période. Taux d'occupation : minutes réservées / minutes de travail (horaires actuels)."
          columns={[{ label: "Médecin" }, { label: "Pris", num: true }, { label: "Terminés", num: true }, { label: "Absences", num: true },
            { label: "Annulés", num: true }, { label: "Taux d'absence", num: true }, { label: "Taux d'annulation", num: true },
            { label: "Reports", num: true }, { label: "Occupation", num: true }]}
          rows={perDoctor.map((r) => [r.d.displayName, fmtCount(r.booked), fmtCount(r.completed), fmtCount(r.noShow), fmtCount(r.cancelled),
            fmtRate(rate(r.noShow, r.completed + r.noShow)), fmtRate(rate(r.cancelled, r.booked)), fmtCount(r.reschedules), fmtRate(r.utilisation)])} />
        <TableCard title="Délai de réservation" sub="Temps entre la prise du rendez-vous et le rendez-vous : médiane et 90ᵉ centile, par mois."
          columns={[{ label: "Mois" }, { label: "Médecin" }, { label: "Rendez-vous", num: true }, { label: "Médiane", num: true }, { label: "90ᵉ centile", num: true }]}
          rows={s.leadTimes.map((l) => [fmtMonth(l.month), doctorName(l.doctorId), fmtCount(l.appointments), fmtHours(l.medianLeadHours), fmtHours(l.p90LeadHours)])} />
      </Section>

      <Section title="Patients">
        <div className="grid cols-2 stats-pair">
          <ChartCard title="Patients par tranche d'âge" sub="Âge actuel, tous les dossiers."
            isEmpty={bands.length === 0}
            chart={<Bars data={bands.map((b) => ({ label: b.ageBand, patients: b.suppressed ? null : b.patients }))}
              series={[{ key: "patients", label: "Patients", color: SERIES_1 }]} />}
            note={hiddenBands.length > 0
              ? `Masqué (moins de 5 patients, règle k = 5) : ${hiddenBands.map((b) => b.ageBand).join(", ")}.`
              : undefined}
            columns={[{ label: "Tranche d'âge" }, { label: "Patients", num: true }]}
            rows={bands.map((b) => [b.ageBand, b.suppressed || b.patients === null
              ? <span className="muted" key="m">Masqué (moins de 5)</span>
              : fmtCount(b.patients)])} />
          <TableCard title="Nouveaux dossiers par mois" sub="« Compte en ligne » et « inactifs » : état actuel des dossiers créés ce mois-là."
            columns={[{ label: "Mois" }, { label: "Nouveaux", num: true }, { label: "Avec compte en ligne", num: true }, { label: "Inactifs", num: true }]}
            rows={s.patients.map((p) => [fmtMonth(p.month), fmtCount(p.newFiles), fmtCount(p.withOnlineAccount), fmtCount(p.inactive)])} />
        </div>
      </Section>

      <Section title="Activité médicale (nombres uniquement)">
        <TableCard title="Par médecin" sub="Aucun contenu médical : seulement des nombres."
          columns={[{ label: "Médecin" }, { label: "Consultations finalisées", num: true }, { label: "Brouillons", num: true },
            { label: "Ordonnances émises", num: true }, { label: "Ordonnances annulées", num: true }, { label: "Documents déposés", num: true }]}
          rows={medical.map((r) => [r.d.displayName, fmtCount(r.finalized), fmtCount(r.drafts), fmtCount(r.issued), fmtCount(r.rxCancelled), fmtCount(r.documents)])} />
      </Section>

      <Section title="Finances">
        <StatGrid>
          <StatTile label="Facturé" value={fmtTnd(invoiced)} hint="Factures émises, hors annulées" />
          <StatTile label="Encaissé" value={fmtTnd(collected)} hint="Paiements, hors paiements corrigés" />
          <StatTile label="Restant dû aujourd'hui" value={fmtTnd(outstanding)} hint="Toutes les factures émises non soldées" />
          <StatTile label="Paiements en ligne" value={fmtTnd(online)} />
        </StatGrid>
        <ChartCard title="Facturé et encaissé par mois" sub="Facturé : selon le mois d'émission. Encaissé : selon le mois du paiement."
          isEmpty={s.invoicing.length === 0 && s.payments.length === 0}
          chart={<Bars data={moneyData} integer={false} series={[
            { key: "invoiced", label: "Facturé", color: SERIES_1, format: (r) => fmtTnd(r.invoicedTnd as string) },
            { key: "collected", label: "Encaissé", color: SERIES_2, format: (r) => fmtTnd(r.collectedTnd as string) },
          ]} />}
          columns={[{ label: "Mois" }, { label: "Facturé", num: true }, { label: "Encaissé", num: true }]}
          rows={moneyData.map((r) => [r.label, fmtTnd(r.invoicedTnd), fmtTnd(r.collectedTnd)])} />
        <div className="grid cols-2 stats-pair">
          <TableCard title="Encaissements par mode de paiement" sub="Sur la période."
            columns={[{ label: "Mode" }, { label: "Paiements", num: true }, { label: "Montant", num: true }, { label: "Corrigés", num: true }]}
            rows={methods.map((m) => {
              const rows = s.payments.filter((p) => p.method === m);
              return [label(PAYMENT_METHOD, m), fmtCount(sum(rows, (p) => p.payments)), fmtTnd(sumAmounts(rows.map((p) => p.collectedTnd))),
                `${fmtCount(sum(rows, (p) => p.correctedPayments))} (${fmtTnd(sumAmounts(rows.map((p) => p.correctedTnd)))})`];
            })} />
          <TableCard title="Ancienneté des impayés" sub="Aujourd'hui, en jours depuis l'émission."
            columns={[{ label: "Ancienneté" }, { label: "Factures", num: true }, { label: "Restant dû", num: true }]}
            rows={[...s.receivables].sort((a, b) => a.bucketOrder - b.bucketOrder).map((r) => [`${r.bucket} jours`, fmtCount(r.invoices), fmtTnd(r.outstandingTnd)])} />
        </div>
        <TableCard title="Facturation par mois et par médecin"
          columns={[{ label: "Mois" }, { label: "Médecin" }, { label: "Émises", num: true }, { label: "Annulées", num: true },
            { label: "Facturé", num: true }, { label: "Payé", num: true }, { label: "Restant dû", num: true }]}
          rows={s.invoicing.map((r) => [fmtMonth(r.month), doctorName(r.doctorId), fmtCount(r.invoicesIssued), fmtCount(r.invoicesCancelled),
            fmtTnd(r.invoicedTnd), fmtTnd(r.paidTnd), fmtTnd(r.outstandingTnd)])} />
        <TableCard title="Paiements en ligne (Stripe, mode test)" sub="Montant crédité en TND et montant débité en USD ; tentatives selon leur issue."
          columns={[{ label: "Mois" }, { label: "Paiements", num: true }, { label: "Montant", num: true }, { label: "Débité", num: true },
            { label: "Tentatives", num: true }, { label: "Abouties", num: true }, { label: "Expirées", num: true }, { label: "Échouées", num: true }, { label: "En cours", num: true }]}
          rows={s.onlinePayments.map((r) => [fmtMonth(r.month), fmtCount(r.payments), fmtTnd(r.amountTnd), fmtTnd(r.providerAmountUsd, "USD"),
            fmtCount(r.checkoutAttempts), fmtCount(r.attemptsCompleted), fmtCount(r.attemptsExpired), fmtCount(r.attemptsFailed), fmtCount(r.attemptsOpen)])} />
      </Section>

      <Section title="E-mails">
        <TableCard title="E-mails par type et par statut" sub="Sur la période."
          columns={[{ label: "Type" }, ...notifStatuses.map((st) => ({ label: label(NOTIFICATION_STATUS, st), num: true }))]}
          rows={notifKeys.map((t) => [label(NOTIFICATION_TYPE, t), ...notifStatuses.map((st) =>
            fmtCount(sum(s.notifications.filter((n) => n.type === t && n.status === st), (n) => n.notifications)))])} />
      </Section>
    </div>
  );
}
