import { t } from "../../i18n";
import { Link } from "react-router-dom";
import { CalendarPlus, FileHeart, Receipt, UserRound } from "lucide-react";
import { listPatientUpcoming } from "../../services/api/scheduling";
import { myInvoicesApi } from "../../services/api/billing";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { AppointmentChip, Avatar, Empty, Loading, PracticePhone } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import { doctorName, fmtDateTime, fmtDay, fmtTime, isZeroAmount, todayKey } from "../../utils/format";

export function PatientHome() {
  useDocumentTitle(t("Mon espace"));
  const { user } = useAuth();
  const today = todayKey();
  const appts = useAsync(() => listPatientUpcoming(today, "CONFIRME"), [today]);
  const invoices = useAsync(() => myInvoicesApi.list(), []);
  const upcoming = (appts.data ?? []).filter((a) => Date.parse(a.end) > Date.now()).sort((a, b) => a.start.localeCompare(b.start));
  const next = upcoming[0];
  const due = (invoices.data ?? []).filter((i) => i.status === "ISSUED" && !isZeroAmount(i.balance));

  return (
    <div className="pub-main">
      <div className="page-head">
        <div>
          <h1>{t("Bonjour")} {user?.firstName}</h1>
          <div className="sub">{t("Vos rendez-vous, votre dossier médical et vos factures au même endroit.")}</div>
        </div>
        <div className="spacer" />
        <Link to="/patient/book" className="btn"><CalendarPlus size={16} /> {t("Prendre rendez-vous")}</Link>
      </div>
      <div className="grid cols-2" style={{ alignItems: "start" }}>
        <div className="card">
          <div className="card-head"><h2>{t("Prochain rendez-vous")}</h2></div>
          {appts.loading && <Loading />}
          {appts.error && <div className="pad"><PatientError error={appts.error} onRetry={appts.reload} /></div>}
          {!appts.loading && !appts.error && !next && <Empty text={t("Aucun rendez-vous à venir.")}><Link to="/patient/book">{t("Prendre rendez-vous")}</Link></Empty>}
          {next && (
            <div className="pad form" style={{ paddingTop: 0 }}>
              <div className="person">
                <Avatar first={next.doctor.firstName} last={next.doctor.lastName} large />
                <div>
                  <b>{doctorName(next.doctor)}</b>
                  <div className="small muted">{next.doctor.specialty ?? ""}</div>
                </div>
                <div className="right"><AppointmentChip status={next.status} /></div>
              </div>
              <div style={{ fontSize: 18, fontWeight: 600 }}>{fmtDay(next.start)} {t("à")} {fmtTime(next.start)}</div>
              <p className="small muted" style={{ margin: 0 }}>{t("Annulation en ligne possible jusqu'au")} {fmtDateTime(new Date(Date.parse(next.start) - 86_400_000))}{t(". Pour déplacer un rendez-vous, appelez le cabinet")}<PracticePhone />.</p>
              <Link to="/patient/appointments">{t("Gérer mes rendez-vous")}</Link>
              {upcoming.length > 1 && <span className="small muted">{t(upcoming.length > 2 ? "Et {n} autres à venir." : "Et {n} autre à venir.", { n: upcoming.length - 1 })}</span>}
            </div>
          )}
        </div>
        <div className="stack">
          <Link to="/patient/invoices" className="card pad tile">
            <div className="row"><Receipt size={18} color="var(--p)" /><b>{t("Mes factures")}</b></div>
            <p className="muted" style={{ marginTop: 8 }}>{invoices.data ? (due.length ? (due.length > 1 ? t("{n} factures à régler.", { n: due.length }) : t("{n} facture à régler.", { n: due.length })) : t("Rien à régler.")) : t("Factures, reçus et paiement en ligne.")}</p>
          </Link>
          <Link to="/patient/health" className="card pad tile">
            <div className="row"><FileHeart size={18} color="var(--p)" /><b>{t("Mon dossier médical")}</b></div>
            <p className="muted" style={{ marginTop: 8 }}>{t("Consultations, ordonnances, documents, et qui a consulté votre dossier.")}</p>
          </Link>
          <Link to="/patient/profile" className="card pad tile">
            <div className="row"><UserRound size={18} color="var(--p)" /><b>{t("Mes coordonnées")}</b></div>
            <p className="muted" style={{ marginTop: 8 }}>{t("Le téléphone et l'adresse que le cabinet utilise pour vous contacter.")}</p>
          </Link>
        </div>
      </div>
    </div>
  );
}
