import { t } from "../../i18n";
import { useState } from "react";
import { Link } from "react-router-dom";
import { CalendarPlus, XCircle } from "lucide-react";
import { appointmentsApi, listPatientUpcoming } from "../../services/api/scheduling";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle, useNow } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, ConfirmDialog, Empty, Loading, PracticePhone } from "../../components/ui";
import { PatientError } from "../../components/PendingProfile";
import type { Appointment } from "../../types/domain";
import { addDays, canPatientCancel, cancellableUntil, doctorName, fmtDateTime, fmtDay, fmtTime, toInstantParam, todayKey } from "../../utils/format";

/**
 * G-18 (rule of 23 nov. 2026): a patient cancels their own confirmed appointment until 24 hours before its start, after
 * a confirmation; no rescheduling. The button rule is computed on instants and re-evaluated every minute; the backend
 * still decides (409 CANCELLATION_TOO_LATE).
 */
export function MyAppointments() {
  useDocumentTitle(t("Mes rendez-vous"));
  const toast = useToast();
  const now = useNow(60_000);
  const today = todayKey();
  // "Upcoming" = the next 365 days, staff bookings included (calls of ≤ 62 days); "recent" = the past 62 days.
  const upcoming = useAsync(() => listPatientUpcoming(today), [today]);
  const recent = useAsync(() => appointmentsApi.list({ from: toInstantParam(addDays(today, -62)), to: toInstantParam(today) }), [today]);
  const [cancelling, setCancelling] = useState<Appointment | null>(null);
  const [busy, setBusy] = useState(false);

  const future = (upcoming.data ?? []).filter((a) => Date.parse(a.end) > now).sort((a, b) => a.start.localeCompare(b.start));
  const past = [...(recent.data ?? []), ...(upcoming.data ?? []).filter((a) => Date.parse(a.end) <= now)].sort((a, b) => b.start.localeCompare(a.start));

  async function cancel() {
    if (!cancelling || busy) return;
    setBusy(true);
    try {
      await appointmentsApi.setStatus(cancelling.id, "ANNULE");
      toast(t("Rendez-vous annulé. Un e-mail de confirmation vous a été envoyé."));
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setCancelling(null);
      upcoming.reload();
    }
  }

  return (
    <div className="pub-main">
      <div className="page-head">
        <div>
          <h1>{t("Mes rendez-vous")}</h1>
          <div className="sub">{t("Annulation en ligne possible jusqu'à 24 h avant le rendez-vous. Pour déplacer un rendez-vous, appelez le cabinet")}<PracticePhone />.</div>
        </div>
        <div className="spacer" />
        <Link to="/patient/book" className="btn"><CalendarPlus size={16} /> {t("Prendre rendez-vous")}</Link>
      </div>

      <div className="card">
        <div className="card-head"><h2>{t("À venir")}</h2></div>
        {upcoming.loading && <Loading />}
        {upcoming.error && <div className="pad"><PatientError error={upcoming.error} onRetry={upcoming.reload} /></div>}
        {upcoming.data && (future.length ? (
          <ul className="appt-list">
            {future.map((a) => (
              <li key={a.id} data-testid="upcoming-appointment">
                <div className="when"><b>{fmtDay(a.start)}</b><span>{fmtTime(a.start)} – {fmtTime(a.end)}</span></div>
                <div className="who"><b>{doctorName(a.doctor)}</b><span className="small muted">{a.doctor.specialty ?? ""}</span></div>
                <AppointmentChip status={a.status} />
                <div className="act">
                  {canPatientCancel(a, now) ? (
                    <button className="btn secondary small" onClick={() => setCancelling(a)}><XCircle size={14} /> {t("Annuler")}</button>
                  ) : a.status === "CONFIRME" ? (
                    <span className="small muted">{t("Annulation en ligne possible jusqu'à 24 h avant le rendez-vous. Pour annuler ou déplacer, appelez le cabinet")}<PracticePhone />.</span>
                  ) : null}
                </div>
              </li>
            ))}
          </ul>
        ) : <Empty text={t("Aucun rendez-vous à venir.")}><Link to="/patient/book">{t("Prendre rendez-vous")}</Link></Empty>)}
      </div>

      <div className="card" style={{ marginTop: 18 }}>
        <div className="card-head"><h2>{t("Récents")}</h2><span className="small muted right">{t("62 derniers jours")}</span></div>
        {recent.loading && <Loading />}
        {recent.error && <div className="pad"><PatientError error={recent.error} onRetry={recent.reload} /></div>}
        {recent.data && (past.length ? (
          <ul className="appt-list">
            {past.map((a) => (
              <li key={a.id}>
                <div className="when"><b>{fmtDay(a.start)}</b><span>{fmtTime(a.start)}</span></div>
                <div className="who"><b>{doctorName(a.doctor)}</b><span className="small muted">{a.doctor.specialty ?? ""}</span></div>
                <AppointmentChip status={a.status} />
                <div className="act" />
              </li>
            ))}
          </ul>
        ) : <Empty text={t("Aucun rendez-vous récent.")} />)}
      </div>

      {cancelling && (
        <ConfirmDialog title={t("Annuler ce rendez-vous ?")} danger busy={busy} confirmLabel={t("Annuler le rendez-vous")} cancelLabel={t("Garder le rendez-vous")}
          onCancel={() => !busy && setCancelling(null)} onConfirm={cancel}
          message={<>
            <p>{t("Rendez-vous avec")} <b>{doctorName(cancelling.doctor)}</b> {t("le")} <b>{fmtDay(cancelling.start)} {t("à")} {fmtTime(cancelling.start)}</b> {t("(heure de Tunis).")}</p>
            <p>{t("Cette action est définitive. Un e-mail de confirmation vous sera envoyé.")}</p>
            <p className="small muted">{t("Annulation possible jusqu'au")} {fmtDateTime(new Date(cancellableUntil(cancelling.start)))}.</p>
          </>} />
      )}
    </div>
  );
}
