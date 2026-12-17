import { t } from "../../i18n";
import { Link } from "react-router-dom";
import { CalendarPlus } from "lucide-react";
import { listPatientUpcoming } from "../../services/api/scheduling";
import { statisticsApi } from "../../services/api/statistics";
import { useAsync, useDocumentTitle, useNow } from "../../hooks/useAsync";
import { AppointmentChip, Card, Empty, Loading, PageHeader } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { doctorName, fmtDay, fmtTime, fmtTnd, todayKey } from "../../utils/format";
import { AppointmentsByYearCard, StatGrid, StatTile, fmtCount } from "../statistics/parts";

const SHOWN = 4;

export function PatientHome() {
  useDocumentTitle(t("Mon espace"));
  const today = todayKey();
  const now = useNow();
  const appts = useAsync(() => listPatientUpcoming(today, "CONFIRME"), [today]);
  const stats = useAsync(() => statisticsApi.patient(), []);
  const upcoming = (appts.data ?? []).filter((a) => Date.parse(a.end) > now).sort((a, b) => a.start.localeCompare(b.start));
  const more = upcoming.length - SHOWN;
  const s = stats.data;
  const wait = stats.error ? "-" : "…";

  return (
    <div className="pub-main">
      <PageHeader hello title={t("Mon espace")} actions={<Link to="/patient/book" className="btn"><CalendarPlus size={16} /> {t("Prendre rendez-vous")}</Link>} />
      <StatGrid>
        <StatTile label={t("Rendez-vous à venir")} value={appts.data ? fmtCount(upcoming.length) : appts.error ? "-" : "…"} hint={<Link to="/patient/appointments">{t("Gérer mes rendez-vous")}</Link>} />
        <StatTile label={t("Consultations effectuées")} value={s ? fmtCount(s.completedVisits) : wait} hint={<Link to="/patient/health">{t("Mon dossier médical")}</Link>} />
        <StatTile label={t("Documents")} value={s ? fmtCount(s.documents) : wait} />
        <StatTile label={t("Reste à payer")} value={s ? fmtTnd(s.invoices.outstandingTnd) : wait} hint={<Link to="/patient/invoices">{t("Voir mes factures")}</Link>} />
      </StatGrid>
      <div className="dash">
        <Card title={t("Mes prochains rendez-vous")}>
          {appts.error ? <div className="pad"><PatientError error={appts.error} onRetry={appts.reload} /></div>
            : !appts.data ? <Loading />
            : upcoming.length === 0 ? <Empty text={t("Aucun rendez-vous à venir.")} /> : (
              <ol className="timeline moments">
                {upcoming.slice(0, SHOWN).map((a, i) => (
                  <li key={a.id} className={i === 0 ? "next" : undefined}>
                    <div>
                      <time dateTime={a.start}>{fmtDay(a.start)} {t("à")} {fmtTime(a.start)}</time>
                      <div><span>{doctorName(a.doctor)}</span> <span className="muted small">{a.doctor.specialty}</span></div>
                    </div>
                    <span className="right"><AppointmentChip status={a.status} /></span>
                  </li>
                ))}
                {more > 0 && <li className="small muted">{t(more > 1 ? "Et {n} autres à venir." : "Et {n} autre à venir.", { n: more })}</li>}
              </ol>
            )}
        </Card>
        {s && <AppointmentsByYearCard rows={s.appointmentsByYear} />}
      </div>
    </div>
  );
}
