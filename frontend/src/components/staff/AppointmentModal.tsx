import { useState } from "react";
import { useNavigate } from "react-router-dom";
import { CalendarClock, CheckCircle2, FileText, History, Mail, UserX, XCircle } from "lucide-react";
import { appointmentsApi } from "../../services/api/scheduling";
import { doctorsApi } from "../../services/api/people";
import { messageFor } from "../../services/errors";
import { useAsync } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, ConfirmDialog, KeyValue, Loading, Modal, NotificationChip } from "../ui";
import { SlotPicker } from "../SlotPicker";
import { APPOINTMENT_STATUS, NOTIFICATION_TYPE, SKIP_REASON } from "../../i18n/labels";
import type { Appointment, Slot } from "../../types/domain";
import { doctorName, fmtDateTime, fmtDay, fmtTime, fullName } from "../../utils/format";
import { t } from "../../i18n";

type Action = "ANNULE" | "TERMINE" | "ABSENT";

/**
 * One appointment for staff (G-19, G-26): before the start, cancel or move it; after the start, mark it TERMINE or
 * ABSENT. History and e-mails of the appointment. The secretary can invoice a TERMINE appointment.
 */
export function AppointmentModal({ a, onClose, onChanged }: { a: Appointment; onClose: () => void; onChanged: () => void }) {
  const { user } = useAuth();
  const toast = useToast();
  const navigate = useNavigate();
  const isSecretary = user?.role === "SECRETARY";
  const [tab, setTab] = useState<"details" | "history" | "emails">("details");
  const [confirm, setConfirm] = useState<Action | null>(null);
  const [moving, setMoving] = useState(false);
  const [busy, setBusy] = useState(false);
  const started = Date.parse(a.start) <= Date.now();
  const confirmed = a.status === "CONFIRME";

  async function setStatus(status: Action) {
    setBusy(true);
    try {
      await appointmentsApi.setStatus(a.id, status);
      toast(status === "ANNULE" ? t("Rendez-vous annulé. Le patient est prévenu par e-mail.") : t("Rendez-vous marqué « {status} ».", { status: APPOINTMENT_STATUS[status] }));
      onChanged();
      onClose();
    } catch (e) {
      toast(messageFor(e), true);
      onChanged();
    } finally {
      setBusy(false);
      setConfirm(null);
    }
  }

  return (
    <Modal title={t("Rendez-vous")} wide onClose={onClose}>
      <div className="form">
        <div className="row">
          <AppointmentChip status={a.status} />
          <b>{fmtDay(a.start)}, {fmtTime(a.start)} – {fmtTime(a.end)}</b>
        </div>
        <div className="underline-tabs" style={{ marginBottom: 0 }}>
          <button className={tab === "details" ? "on" : ""} onClick={() => setTab("details")}>{t("Détails")}</button>
          <button className={tab === "history" ? "on" : ""} onClick={() => setTab("history")}><History size={14} /> {t("Historique")}</button>
          <button className={tab === "emails" ? "on" : ""} onClick={() => setTab("emails")}><Mail size={14} /> {t("E-mails")}</button>
        </div>
        {tab === "details" && (
          <>
            <KeyValue items={[
              [t("Patient"), a.patient ? <span key="p">{fullName(a.patient)} <span className="muted small">{a.patient.fileNumber}</span></span> : "-"],
              [t("Médecin"), doctorName(a.doctor)],
              [t("Statut"), APPOINTMENT_STATUS[a.status]],
            ]} />
            {confirmed && !started && (
              <div className="row">
                <button className="btn secondary" onClick={() => setMoving(true)}><CalendarClock size={15} /> {t("Déplacer")}</button>
                <button className="btn secondary" style={{ color: "var(--bad)" }} onClick={() => setConfirm("ANNULE")}><XCircle size={15} /> {t("Annuler le rendez-vous")}</button>
              </div>
            )}
            {confirmed && started && (
              <div className="row">
                <button className="btn" onClick={() => setConfirm("TERMINE")}><CheckCircle2 size={15} /> {t("Terminé")}</button>
                <button className="btn secondary" onClick={() => setConfirm("ABSENT")}><UserX size={15} /> {t("Absent")}</button>
              </div>
            )}
            {a.status === "TERMINE" && isSecretary && (
              <button className="btn secondary" style={{ alignSelf: "flex-start" }} onClick={() => navigate("/app/invoices", { state: { invoiceFor: a } })}><FileText size={15} /> {t("Facturer ce rendez-vous")}</button>
            )}
            {a.patient && (
              <button className="btn ghost" style={{ alignSelf: "flex-start" }} onClick={() => navigate(`/app/patients/${a.patient!.id}`)}>{t("Ouvrir le dossier patient")}</button>
            )}
          </>
        )}
        {tab === "history" && <AppointmentHistory id={a.id} />}
        {tab === "emails" && <AppointmentEmails id={a.id} />}
      </div>
      {confirm && (
        <ConfirmDialog title={confirm === "ANNULE" ? t("Annuler ce rendez-vous ?") : t("Marquer « {status} » ?", { status: APPOINTMENT_STATUS[confirm] })} danger={confirm === "ANNULE"} busy={busy}
          confirmLabel={confirm === "ANNULE" ? t("Annuler le rendez-vous") : t("Confirmer")} cancelLabel={t("Retour")} onCancel={() => setConfirm(null)} onConfirm={() => setStatus(confirm)}
          message={confirm === "ANNULE" ? t("{patient} recevra un e-mail d'annulation. Cette action est définitive.", { patient: a.patient ? fullName(a.patient) : t("Le patient") }) : t("Le statut d'un rendez-vous passé ne peut être changé qu'une fois.")} />
      )}
      {moving && <RescheduleModal a={a} onClose={() => setMoving(false)} onDone={() => { setMoving(false); onChanged(); onClose(); }} />}
    </Modal>
  );
}

/** PATCH /appointments/{id}/reschedule {startAt, doctorId?}: the secretary may change the doctor, a doctor only the time. */
export function RescheduleModal({ a, onClose, onDone }: { a: Appointment; onClose: () => void; onDone: () => void }) {
  const { user } = useAuth();
  const toast = useToast();
  const isSecretary = user?.role === "SECRETARY";
  const doctors = useAsync(() => (isSecretary ? doctorsApi.list() : Promise.resolve([])), [isSecretary]);
  const [doctorId, setDoctorId] = useState(a.doctor.id);
  const [slot, setSlot] = useState<Slot | null>(null);
  const [busy, setBusy] = useState(false);
  const [reloadKey, setReloadKey] = useState(0);

  async function save() {
    if (!slot) return;
    setBusy(true);
    try {
      await appointmentsApi.reschedule(a.id, slot.start, isSecretary && doctorId !== a.doctor.id ? doctorId : undefined);
      toast(t("Rendez-vous déplacé. Le patient est prévenu par e-mail."));
      onDone();
    } catch (e) {
      toast(messageFor(e), true);
      setSlot(null);
      setReloadKey((k) => k + 1);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={t("Déplacer le rendez-vous")} wide onClose={onClose} footer={
      <><span className="small muted" style={{ marginRight: "auto" }}>{slot ? t("Nouveau créneau : {day} à {time}", { day: fmtDay(slot.start), time: fmtTime(slot.start) }) : t("Choisissez un nouveau créneau.")}</span>
        <button className="btn secondary" onClick={onClose}>{t("Retour")}</button><button className="btn" disabled={!slot || busy} onClick={save}>{busy && <span className="spinner" />}{t("Déplacer")}</button></>
    }>
      <div className="form">
        <p className="small muted" style={{ margin: 0 }}>{t("Actuellement :")} {fmtDay(a.start)} {t("à")} {fmtTime(a.start)} {t("avec")} {doctorName(a.doctor)}{t(". En cas d'échec, le rendez-vous garde son créneau.")}</p>
        {isSecretary && (
          <label className="field">{t("Médecin")}
            <select value={doctorId} onChange={(e) => { setDoctorId(e.target.value); setSlot(null); }}>
              {(doctors.data ?? [a.doctor]).map((d) => <option key={d.id} value={d.id}>{doctorName(d)}</option>)}
            </select>
          </label>
        )}
        <div className="card"><SlotPicker doctor={isSecretary ? doctorId : "me"} picked={slot?.start} onPick={setSlot} reloadKey={reloadKey} /></div>
      </div>
    </Modal>
  );
}

const CHANGE: Record<string, string> = { CREATED: "Création", RESCHEDULED: "Déplacement", STATUS_CHANGED: "Changement de statut" };

function AppointmentHistory({ id }: { id: string }) {
  const list = useAsync(() => appointmentsApi.history(id), [id]);
  if (list.loading) return <Loading />;
  if (list.error) return <div className="alert bad">{messageFor(list.error)}</div>;
  return (
    <ul className="timeline">
      {(list.data ?? []).map((h, i) => (
        <li key={i}>
          <b>{CHANGE[h.changeType] ? t(CHANGE[h.changeType]) : h.changeType}</b> <span className="small muted">{t("le")} {fmtDateTime(h.changedAt)}</span>
          {h.changeType === "RESCHEDULED" && h.previous && h.next && <div className="small">{fmtDateTime(h.previous.start)} → {fmtDateTime(h.next.start)}</div>}
          {h.changeType === "STATUS_CHANGED" && h.previous && h.next && <div className="small">{APPOINTMENT_STATUS[h.previous.status]} → {APPOINTMENT_STATUS[h.next.status]}</div>}
          {h.changeType === "CREATED" && h.next && <div className="small">{fmtDateTime(h.next.start)}</div>}
        </li>
      ))}
    </ul>
  );
}

function AppointmentEmails({ id }: { id: string }) {
  const list = useAsync(() => appointmentsApi.notifications(id), [id]);
  if (list.loading) return <Loading />;
  if (list.error) return <div className="alert bad">{messageFor(list.error)}</div>;
  if (!list.data?.length) return <p className="muted small">{t("Aucun e-mail pour ce rendez-vous.")}</p>;
  return (
    <div className="table-wrap">
      <table className="table">
        <thead><tr><th>{t("E-mail")}</th><th>{t("État")}</th><th>{t("Tentatives")}</th><th>{t("Envoyé le")}</th></tr></thead>
        <tbody>
          {list.data.map((n) => (
            <tr key={n.id}>
              <td>{NOTIFICATION_TYPE[n.type]}{n.resendOf && <span className="small muted"> {t("(renvoi)")}</span>}</td>
              <td><NotificationChip status={n.status} />{n.skipReason && <span className="small muted"> ({SKIP_REASON[n.skipReason]})</span>}</td>
              <td className="num">{n.attempts}/3</td>
              <td className="num">{n.sentAt ? fmtDateTime(n.sentAt) : "-"}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
