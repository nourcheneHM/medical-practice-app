import { Link } from "react-router-dom";
import { CalendarPlus } from "lucide-react";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { Card, Loading, PageHeader } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { statisticsApi, type PatientStatistics as Stats } from "../../services/api/statistics";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { fmtDay, fmtTime, fmtTnd } from "../../utils/format";
import { Bars, ChartCard, STATUS_LABELLED, STATUS_SERIES, Section, StatGrid, StatTile, fmtCount, sum } from "./parts";

/** PATIENT: counts and totals of the patient's own records only (the backend resolves the patient from the token). */
export function PatientStatistics() {
  useDocumentTitle("Mes statistiques");
  const stats = useAsync(() => statisticsApi.patient(), []);
  return (
    <div>
      <PageHeader title="Mes statistiques" sub="Vos rendez-vous, vos factures et vos documents, en chiffres." />
      {stats.loading && !stats.data && <Loading label="Chargement de vos statistiques…" />}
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
      <Section title="Mes rendez-vous">
        <Card title="Prochain rendez-vous" pad>
          {next ? (
            <div className="next-appt">
              <b>{fmtDay(next.start)} à {fmtTime(next.start)}</b>
              <span>{next.doctorName} · {APPOINTMENT_STATUS[next.status]}</span>
            </div>
          ) : (
            <div className="next-appt">
              <span className="muted">Aucun rendez-vous à venir.</span>
              <Link className="btn small" to="/patient/book"><CalendarPlus size={15} /> Prendre rendez-vous</Link>
            </div>
          )}
        </Card>
        <StatGrid>
          <StatTile label="Rendez-vous à venir" value={fmtCount(s.upcomingAppointments)} />
          <StatTile label="Rendez-vous au total" value={fmtCount(s.totalAppointments)} hint="Tous statuts confondus" />
          <StatTile label="Consultations effectuées" value={fmtCount(s.completedVisits)} hint="Rendez-vous terminés" />
          <StatTile label="Documents" value={fmtCount(s.documents)} hint="Dans « Mon dossier médical »" />
        </StatGrid>
        <ChartCard title="Mes rendez-vous par année" sub="Par statut." isEmpty={s.appointmentsByYear.length === 0}
          chart={<Bars data={data} series={STATUS_LABELLED} stacked />}
          columns={[{ label: "Année" }, ...STATUS_LABELLED.map((st) => ({ label: st.label, num: true })), { label: "Total", num: true }]}
          rows={data.map((r) => [r.label as string, ...STATUS_SERIES.map((st) => fmtCount(r[st.key] as number)),
            fmtCount(sum(STATUS_SERIES, (st) => r[st.key] as number))])} />
      </Section>
      <Section title="Mes factures">
        <StatGrid>
          <StatTile label="Factures" value={fmtCount(s.invoices.invoices)} hint={s.invoices.cancelled > 0 ? `dont ${fmtCount(s.invoices.cancelled)} annulée(s)` : undefined} />
          <StatTile label="Montant facturé" value={fmtTnd(s.invoices.invoicedTnd)} hint="Hors factures annulées" />
          <StatTile label="Montant payé" value={fmtTnd(s.invoices.paidTnd)} />
          <StatTile label="Reste à payer" value={fmtTnd(s.invoices.outstandingTnd)} hint={<Link to="/patient/invoices">Voir mes factures</Link>} />
        </StatGrid>
      </Section>
    </div>
  );
}
