import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { CheckCircle2, Info } from "lucide-react";
import { doctorsApi } from "../../services/api/people";
import { appointmentsApi } from "../../services/api/scheduling";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { Avatar, ErrorBox, KeyValue, Loading, PracticePhone } from "../../components/ui";
import { PendingProfile, isPending } from "../../components/PendingProfile";
import { SlotPicker } from "../../components/SlotPicker";
import type { Appointment, Slot } from "../../types/domain";
import { cancellableUntil, doctorName, fmtDateTime, fmtDay, fmtTime } from "../../utils/format";
import { t } from "../../i18n";

/** G-17: the patient books {doctorId, startAt} with a slot start as received; every booking is CONFIRME at once. */
export function BookAppointment() {
  useDocumentTitle(t("Prendre rendez-vous"));
  const doctors = useAsync(() => doctorsApi.list(), []);
  const [doctorId, setDoctorId] = useState("");
  const [slot, setSlot] = useState<Slot | null>(null);
  const [error, setError] = useState<ApiError | null>(null);
  const [busy, setBusy] = useState(false);
  const [booked, setBooked] = useState<Appointment | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => {
    if (!doctorId && doctors.data?.length) setDoctorId(doctors.data[0].id);
  }, [doctors.data, doctorId]);
  const doctor = doctors.data?.find((d) => d.id === doctorId);

  async function confirm() {
    if (!slot) return;
    setBusy(true);
    setError(null);
    try {
      setBooked(await appointmentsApi.book({ doctorId, startAt: slot.start }));
    } catch (e) {
      setError(e instanceof ApiError ? e : null);
      // SLOT_CONFLICT / SLOT_UNAVAILABLE: someone took it meanwhile, reload the free slots.
      setSlot(null);
      setReloadKey((k) => k + 1);
    } finally {
      setBusy(false);
    }
  }

  if (booked) {
    return (
      <div className="pub-main">
        <div className="card pad form" style={{ maxWidth: 580, margin: "40px auto" }}>
          <CheckCircle2 size={36} color="var(--ok)" />
          <h1>{t("Votre rendez-vous est confirmé")}</h1>
          <p>{t("Avec")} <b>{doctorName(booked.doctor)}</b><br />{fmtDay(booked.start)} {t("à")} {fmtTime(booked.start)}</p>
          <div className="alert info"><Info size={16} /><div>{t("Un e-mail de confirmation vous est envoyé. Annulation en ligne possible jusqu'au")} <b>{fmtDateTime(new Date(cancellableUntil(booked.start)))}</b>{t(". Pour déplacer un rendez-vous, appelez le cabinet")}<PracticePhone />.</div></div>
          <div className="row">
            <Link to="/patient/appointments" className="btn">{t("Mes rendez-vous")}</Link>
            <button className="btn secondary" onClick={() => { setBooked(null); setSlot(null); setReloadKey((k) => k + 1); }}>{t("Prendre un autre rendez-vous")}</button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="pub-main">
      <h1>{t("Prendre rendez-vous")}</h1>
      <div className="sub muted">{t("Seuls les créneaux libres sont proposés, de 2 heures à 90 jours à l'avance. Heures du cabinet (Tunis).")}</div>
      <div className="stepper">
        <div className={`step ${doctorId ? "done" : "on"}`}><b>{doctorId ? "✓" : 1}</b>{t("Médecin")}</div>
        <div className={`step ${slot ? "done" : "on"}`}><b>{slot ? "✓" : 2}</b>{t("Créneau")}</div>
        <div className={`step ${slot ? "on" : ""}`}><b>3</b>{t("Confirmation")}</div>
      </div>
      {doctors.loading && <Loading />}
      {doctors.error && <ErrorBox error={doctors.error} onRetry={doctors.reload} />}
      {error && isPending(error) && <PendingProfile />}
      {doctors.data && (
        <div className="dash" style={{ "--aside": "360px" } as React.CSSProperties}>
          <div className="card">
            <div className="row" style={{ padding: "16px 18px", borderBottom: "1px solid var(--bd)", gap: 14 }}>
              {doctor && <Avatar first={doctor.firstName} last={doctor.lastName} large />}
              <div style={{ flex: 1, minWidth: 160 }}>
                <b>{doctor ? doctorName(doctor) : "…"}</b>
                <div className="small muted">{doctor?.specialty ?? ""}{doctor ? ` · ${doctor.appointmentDurationMinutes} min` : ""}</div>
              </div>
              <label className="field">{t("Médecin")}
                <select value={doctorId} onChange={(e) => { setDoctorId(e.target.value); setSlot(null); }}>
                  {doctors.data.map((d) => <option key={d.id} value={d.id}>{doctorName(d)}{d.specialty ? ` · ${d.specialty}` : ""}</option>)}
                </select>
              </label>
            </div>
            {doctorId && <SlotPicker doctor={doctorId} picked={slot?.start} onPick={setSlot} reloadKey={reloadKey} />}
            {doctors.data.length === 0 && <p className="pad muted">{t("Aucun médecin n'est disponible pour le moment.")}</p>}
          </div>
          <aside className="card pad form">
            <h2>{t("Votre rendez-vous")}</h2>
            {error && !isPending(error) && <div className="alert bad" role="alert">{messageFor(error)}</div>}
            <KeyValue items={[
              [t("Médecin"), doctor ? doctorName(doctor) : "-"],
              [t("Durée"), doctor ? t("{n} min", { n: doctor.appointmentDurationMinutes }) : "-"],
              [t("Date"), slot ? fmtDay(slot.start) : t("Choisissez un créneau")],
              [t("Heure"), slot ? `${fmtTime(slot.start)} – ${fmtTime(slot.end)}` : "-"],
            ]} />
            <button className="btn block" onClick={confirm} disabled={!slot || busy} data-testid="book-confirm">{busy && <span className="spinner" />}{t("Réserver ce créneau")}</button>
            <div className="alert info small"><Info size={15} /><div>{t("Annulation en ligne possible jusqu'à 24 h avant le rendez-vous. Pour le déplacer, appelez le cabinet")}<PracticePhone />{t(". Le tarif est indiqué sur la facture après la consultation.")}</div></div>
          </aside>
        </div>
      )}
    </div>
  );
}
