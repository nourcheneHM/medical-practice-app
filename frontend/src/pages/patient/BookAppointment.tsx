import { useEffect, useState } from "react";
import { Link } from "react-router-dom";
import { CheckCircle2, Info } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { SlotPicker } from "../../components/SlotPicker";
import { Avatar, Loading } from "../../components/ui";
import type { Appointment, Slot } from "../../types/domain";
import { fmtDay, fmtDateTime, fmtMoney, fmtTime } from "../../utils/format";

export function BookAppointment() {
  useDocumentTitle("Book an appointment");
  const doctors = useAsync(() => api.listDoctors(), []);
  const types = useAsync(() => api.listAppointmentTypes(), []);
  const settings = useAsync(() => api.getSettings(), []);
  const [doctorId, setDoctorId] = useState("");
  const [typeId, setTypeId] = useState("");
  const [slot, setSlot] = useState<Slot | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [booked, setBooked] = useState<Appointment | null>(null);
  const [reloadKey, setReloadKey] = useState(0);

  useEffect(() => { if (!doctorId && doctors.data?.length) setDoctorId(doctors.data[0].id); }, [doctors.data, doctorId]);
  useEffect(() => { if (!typeId && types.data?.length) setTypeId(types.data[0].id); }, [types.data, typeId]);
  useEffect(() => setSlot(null), [doctorId, typeId]);

  const doctor = doctors.data?.find((d) => d.id === doctorId);
  const type = types.data?.find((t) => t.id === typeId);
  const deadlineH = settings.data?.cancellationDeadlineHours ?? 24;

  async function confirm() {
    if (!slot) return;
    setBusy(true);
    setError(null);
    try {
      setBooked(await api.book({ doctorId, typeId, start: slot.start }));
    } catch (e) {
      // 409: someone booked the same slot at the same moment (AC-1). Refresh the free slots.
      setError(e instanceof ApiError ? e.message : "Booking failed.");
      setSlot(null);
      setReloadKey((k) => k + 1);
    } finally {
      setBusy(false);
    }
  }

  if (booked) {
    return (
      <div className="pub-main">
        <div className="card pad form" style={{ maxWidth: 560, margin: "40px auto" }}>
          <CheckCircle2 size={36} color="var(--ok)" />
          <h1>Your appointment is confirmed</h1>
          <p><b>{booked.typeName}</b> with <b>{booked.doctorName}</b><br />{fmtDay(booked.start)} at {fmtTime(booked.start)}</p>
          <div className="alert info"><Info size={16} /><div>A confirmation email is on its way. You can cancel or reschedule online until <b>{fmtDateTime(new Date(Date.parse(booked.start) - deadlineH * 3_600_000))}</b>.</div></div>
          <div className="row">
            <Link to="/patient/appointments" className="btn">My appointments</Link>
            <button className="btn secondary" onClick={() => { setBooked(null); setSlot(null); setReloadKey((k) => k + 1); }}>Book another</button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="pub-main">
      <h1>Book an appointment</h1>
      <div className="sub muted">Only free slots are shown. Times are in the practice's time zone (Tunis).</div>
      <div className="stepper">
        <div className={`step ${doctorId && typeId ? "done" : "on"}`}><b>{doctorId && typeId ? "✓" : 1}</b>Doctor & reason</div>
        <div className={`step ${slot ? "done" : "on"}`}><b>{slot ? "✓" : 2}</b>Choose a slot</div>
        <div className={`step ${slot ? "on" : ""}`}><b>3</b>Confirm</div>
      </div>
      {(doctors.loading || types.loading) && <Loading />}
      <div className="dash" style={{ "--aside": "360px" } as React.CSSProperties}>
        <div className="card">
          <div className="row" style={{ padding: "16px 18px", borderBottom: "1px solid var(--bd)", gap: 14 }}>
            {doctor && <Avatar first={doctor.firstName} last={doctor.lastName} large />}
            <div style={{ flex: 1, minWidth: 160 }}>
              <b>{doctor ? `Dr. ${doctor.firstName} ${doctor.lastName}` : "…"}</b>
              <div className="small muted">{doctor?.specialty}</div>
            </div>
            <label className="field">Doctor
              <select value={doctorId} onChange={(e) => setDoctorId(e.target.value)}>
                {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>Dr. {d.firstName} {d.lastName}</option>)}
              </select>
            </label>
            <label className="field">Appointment type
              <select value={typeId} onChange={(e) => setTypeId(e.target.value)}>
                {(types.data ?? []).map((t) => <option key={t.id} value={t.id}>{t.name} · {t.durationMinutes} min</option>)}
              </select>
            </label>
          </div>
          {doctorId && typeId && <SlotPicker doctorId={doctorId} typeId={typeId} selected={slot?.start} onSelect={setSlot} reloadKey={reloadKey} />}
        </div>
        <aside className="card pad form">
          <h2>Your booking</h2>
          {error && <div className="alert bad" role="alert">{error}</div>}
          <dl className="kv" style={{ gridTemplateColumns: "90px 1fr" }}>
            <dt>Doctor</dt><dd>{doctor ? `Dr. ${doctor.firstName} ${doctor.lastName}` : "-"}</dd>
            <dt>Type</dt><dd>{type ? `${type.name} (${type.durationMinutes} min)` : "-"}</dd>
            <dt>Price</dt><dd>{type ? fmtMoney(type.price) : "-"}</dd>
            <dt>Date</dt><dd>{slot ? fmtDay(slot.start) : "Choose a slot"}</dd>
            <dt>Time</dt><dd>{slot ? `${fmtTime(slot.start)} – ${fmtTime(slot.end)}` : "-"}</dd>
          </dl>
          <button className="btn block" onClick={confirm} disabled={!slot || busy}>{busy && <span className="spinner" />}Confirm booking</button>
          <div className="alert info small"><Info size={15} /><div>Free cancellation or rescheduling until {deadlineH} hours before. Reminders follow your preferences in <Link to="/patient/privacy">Privacy & consent</Link>.</div></div>
        </aside>
      </div>
    </div>
  );
}
