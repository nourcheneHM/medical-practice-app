import { t } from "../../i18n";
import { Link } from "react-router-dom";
import { CalendarPlus } from "lucide-react";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { Card, Loading, PageHeader } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { statisticsApi, type PatientStatistics as Stats } from "../../services/api/statistics";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { fmtDay, fmtTime, fmtTnd } from "../../utils/format";
import { Bars, ChartCard, statusLabelled, STATUS_SERIES, Section, StatGrid, StatTile, fmtCount, sum } from "./parts";

/** PATIENT: counts and totals of the patient's own records only (the backend resolves the patient from the token). */
export function PatientStatistics() {
  useDocumentTitle(t("Mes statistiques"));
  const stats = useAsync(() => statisticsApi.patient(), []);
  return (
    <div>
      <PageHeader title={t("Mes statistiques")} sub={t("Vos rendez-vous, vos factures et vos documents, en chiffres.")} />
      {stats.loading && !stats.data && <Loading label={t("Chargement de vos statistiques…")} />}
      {stats.error && <PatientError error={stats.error} onRetry={stats.reload} />}
      {stats.data && !stats.error && <PatientBody s={stats.data} />}
    </div>
  );
}

function PatientBody({ s }: { s: Stats }) {
  const years = [...new Set(s.appointmentsByYear.map((r) => r.year))].sort((a, b) => a - b);
  const data = years.map((year) => {
    const row: Record<string, unknown> = { label: String(year), year };
    for (const st of STATUS_SERIES) row[st.key] = sum(s.appointmentsByYear.filter((r) => r.year === year && r.status === st.key), (r) => r.appointments);
    return row;
  });
  const next = s.nextAppointment;
  return (
    <div className="stats-body">
      <Section title={t("Mes rendez-vous")}>
        <Card title={t("Prochain rendez-vous")} pad>
          {next ? (
            <div className="next-appt">
              <b>{fmtDay(next.start)} {t("à")} {fmtTime(next.start)}</b>
              <span>{next.doctorName} · {APPOINTMENT_STATUS[next.status]}</span>
            </div>
          ) : (
            <div className="next-appt">
              <span className="muted">{t("Aucun rendez-vous à venir.")}</span>
              <Link className="btn small" to="/patient/book"><CalendarPlus size={15} /> {t("Prendre rendez-vous")}</Link>
            </div>
          )}
        </Card>
        <StatGrid>
          <StatTile label={t("Rendez-vous à venir")} value={fmtCount(s.upcomingAppointments)} />
          <StatTile label={t("Rendez-vous au total")} value={fmtCount(s.totalAppointments)} hint={t("Tous statuts confondus")} />
          <StatTile label={t("Consultations effectuées")} value={fmtCount(s.completedVisits)} hint={t("Rendez-vous terminés")} />
          <StatTile label={t("Documents")} value={fmtCount(s.documents)} hint={t("Dans « Mon dossier médical »")} />
        </StatGrid>
        <ChartCard title={t("Mes rendez-vous par année")} sub={t("Par statut.")} isEmpty={s.appointmentsByYear.length === 0}
          chart={<Bars data={data} series={statusLabelled()} stacked />}
          columns={[{ label: t("Année") }, ...statusLabelled().map((st) => ({ label: st.label, num: true })), { label: t("Total"), num: true }]}
          rows={data.map((r) => [r.label as string, ...STATUS_SERIES.map((st) => fmtCount(r[st.key] as number)),
            fmtCount(sum(STATUS_SERIES, (st) => r[st.key] as number))])} />
      </Section>
      <Section title={t("Mes factures")}>
        <StatGrid>
          <StatTile label={t("Factures")} value={fmtCount(s.invoices.invoices)} hint={s.invoices.cancelled > 0 ? t("dont {n} annulée(s)", { n: fmtCount(s.invoices.cancelled) }) : undefined} />
          <StatTile label={t("Montant facturé")} value={fmtTnd(s.invoices.invoicedTnd)} hint={t("Hors factures annulées")} />
          <StatTile label={t("Montant payé")} value={fmtTnd(s.invoices.paidTnd)} />
          <StatTile label={t("Reste à payer")} value={fmtTnd(s.invoices.outstandingTnd)} hint={<Link to="/patient/invoices">{t("Voir mes factures")}</Link>} />
        </StatGrid>
      </Section>
    </div>
  );
}
