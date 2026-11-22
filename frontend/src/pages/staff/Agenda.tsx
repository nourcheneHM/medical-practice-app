import { useEffect, useMemo, useState } from "react";
import { Link } from "react-router-dom";
import FullCalendar from "@fullcalendar/react";
import timeGridPlugin from "@fullcalendar/timegrid";
import dayGridPlugin from "@fullcalendar/daygrid";
import listPlugin from "@fullcalendar/list";
import interactionPlugin from "@fullcalendar/interaction";
import type { DateSelectArg, DatesSetArg, EventClickArg } from "@fullcalendar/core";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, ConfirmDialog, Modal, PageHeader } from "../../components/ui";
import { SlotPicker } from "../../components/SlotPicker";
import type { Appointment, Patient, Slot } from "../../types/domain";
import { fmtDay, fmtTime, localDateKey } from "../../utils/format";

const COLORS: Record<Appointment["status"], [string, string]> = {
  CONFIRMED: ["#0E7C86", "#fff"], SCHEDULED: ["#E9F0FC", "#2F6FDB"], COMPLETED: ["#EEF1F4", "#5D6E7E"],
  NO_SHOW: ["#FCEBEB", "#D14343"], CANCELLED: ["#F4F7F9", "#93A1AE"],
};

export function Agenda() {
  useDocumentTitle("Agenda");
  const { user } = useAuth();
  const toast = useToast();
  const doctors = useAsync(() => api.listDoctors(), []);
  const types = useAsync(() => api.listAppointmentTypes(), []);
  const [range, setRange] = useState<{ from: string; to: string } | null>(null);
  const [doctorId, setDoctorId] = useState("");
  const [showCancelled, setShowCancelled] = useState(false);
  const [open, setOpen] = useState<Appointment | null>(null);
  const [newAt, setNewAt] = useState<{ start: string; doctorId: string } | null>(null);
  const readOnly = user?.role === "ADMIN";
  const myDoctor = user?.role === "DOCTOR" ? doctors.data?.find((d) => d.userId === user.id) : undefined;

  const appts = useAsync(() => (range ? api.agenda({ ...range, doctorId: doctorId || undefined }) : Promise.resolve([])), [range?.from, range?.to, doctorId]);
  const events = useMemo(() => (appts.data ?? []).filter((a) => showCancelled || a.status !== "CANCELLED").map((a) => ({
    id: a.id, start: a.start, end: a.end,
    title: `${a.patientName} · ${a.typeName}${user?.role !== "DOCTOR" && !doctorId ? ` · ${a.doctorName.replace("Dr. ", "")}` : ""}`,
    backgroundColor: COLORS[a.status][0], textColor: COLORS[a.status][1], borderColor: COLORS[a.status][0],
  })), [appts.data, showCancelled, doctorId, user?.role]);

  useEffect(() => { if (open) setOpen(appts.data?.find((a) => a.id === open.id) ?? null); }, [appts.data]); // eslint-disable-line react-hooks/exhaustive-deps

  const onDates = (arg: DatesSetArg) => setRange({ from: localDateKey(arg.start), to: localDateKey(new Date(arg.end.getTime() - 1)) });
  const onClick = (arg: EventClickArg) => setOpen(appts.data?.find((a) => a.id === arg.event.id) ?? null);
  const onSelect = (arg: DateSelectArg) => {
    const doctor = myDoctor?.id ?? doctorId;
    if (readOnly) return;
    if (!doctor) return toast("Choose a doctor first, then click a free time.", true);
    if (arg.start.getTime() <= Date.now()) return toast("This time is in the past.", true);
    setNewAt({ start: arg.start.toISOString(), doctorId: doctor });
  };

  return (
    <div>
      <PageHeader title="Agenda" sub={readOnly ? "Read-only view for the administrator, without patient names." : "Click a free time to book for a patient, or an appointment to manage it."}
        actions={
          <>
            {user?.role !== "DOCTOR" && (
              <label className="field" style={{ flexDirection: "row", alignItems: "center" }}>Doctor
                <select value={doctorId} onChange={(e) => setDoctorId(e.target.value)}>
                  <option value="">All doctors</option>
                  {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>Dr. {d.firstName} {d.lastName}</option>)}
                </select>
              </label>
            )}
            <label className="check" style={{ alignItems: "center" }}><input type="checkbox" checked={showCancelled} onChange={(e) => setShowCancelled(e.target.checked)} /> Show cancelled</label>
          </>
        } />
      <div className="card pad">
        <FullCalendar
          plugins={[timeGridPlugin, dayGridPlugin, listPlugin, interactionPlugin]}
          initialView="timeGridWeek"
          headerToolbar={{ left: "prev,next today", center: "title", right: "timeGridDay,timeGridWeek,dayGridMonth,listWeek" }}
          firstDay={1}
          slotMinTime="08:00:00"
          slotMaxTime="18:00:00"
          slotDuration="00:15:00"
          slotLabelInterval="01:00"
          slotEventOverlap={false}
          allDaySlot={false}
          nowIndicator
          height="auto"
          locale="en-gb"
          slotLabelFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
          eventTimeFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
          selectable={!readOnly}
          selectMirror
          events={events}
          datesSet={onDates}
          eventClick={onClick}
          select={onSelect}
        />
        <div className="row small muted" style={{ marginTop: 10 }}>
          {Object.entries(COLORS).filter(([s]) => s !== "CANCELLED").map(([s, [bg, fg]]) => (
            <span key={s} className="row" style={{ gap: 5 }}><i style={{ width: 12, height: 12, borderRadius: 4, background: bg, border: `1px solid ${fg}`, display: "inline-block" }} />{s.replace("_", "-").toLowerCase()}</span>
          ))}
          <span className="right">Times in Tunis time</span>
        </div>
      </div>
      {open && <AppointmentModal a={open} readOnly={readOnly} isDoctor={user?.role === "DOCTOR"} onClose={() => setOpen(null)} onChanged={appts.reload} />}
      {newAt && types.data && (
        <BookForPatient start={newAt.start} doctorId={newAt.doctorId} types={types.data} onClose={() => setNewAt(null)} onBooked={() => { setNewAt(null); appts.reload(); }} />
      )}
    </div>
  );
}

function AppointmentModal({ a, readOnly, isDoctor, onClose, onChanged }: { a: Appointment; readOnly: boolean; isDoctor: boolean; onClose: () => void; onChanged: () => void }) {
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const [confirmCancel, setConfirmCancel] = useState(false);
  const [reason, setReason] = useState("");
  const [moving, setMoving] = useState(false);
  const [slot, setSlot] = useState<Slot | null>(null);
  const started = Date.parse(a.start) <= Date.now();
  const open = a.status === "SCHEDULED" || a.status === "CONFIRMED";

  async function run(fn: () => Promise<unknown>, ok: string) {
    setBusy(true);
    try {
      await fn();
      toast(ok);
      onChanged();
      setConfirmCancel(false);
      setMoving(false);
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Change failed.", true);
    } finally {
      setBusy(false);
    }
  }

  if (confirmCancel) {
    return (
      <ConfirmDialog title="Cancel this appointment?" danger busy={busy} confirmLabel="Cancel the appointment" onCancel={() => setConfirmCancel(false)}
        onConfirm={() => run(() => api.cancelAppointment(a.id, reason), "Appointment cancelled. The patient is told by email.")}
        message={`${a.patientName}, ${fmtDay(a.start)} at ${fmtTime(a.start)}. Staff can cancel at any time; the slot becomes free.`}>
        <label className="field">Reason (optional)<input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={255} /></label>
      </ConfirmDialog>
    );
  }

  return (
    <Modal title={`${a.typeName} · ${fmtTime(a.start)}`} onClose={onClose} wide={moving}>
      {moving ? (
        <div className="form">
          <p className="muted">Choose the new time. The patient is told by email.</p>
          <div className="card"><SlotPicker doctorId={a.doctorId} typeId={a.typeId} selected={slot?.start} onSelect={setSlot} /></div>
          <div className="row"><button className="btn secondary" onClick={() => setMoving(false)}>Back</button>
            <button className="btn" disabled={!slot || busy} onClick={() => slot && run(() => api.rescheduleAppointment(a.id, slot.start), "Appointment moved.")}>Move here</button></div>
        </div>
      ) : (
        <div className="form">
          <dl className="kv">
            <dt>Patient</dt><dd>{a.patientName} {a.tags?.map((t) => <span className="tag" key={t}>{t}</span>)}</dd>
            <dt>Doctor</dt><dd>{a.doctorName}</dd>
            <dt>When</dt><dd>{fmtDay(a.start)}, {fmtTime(a.start)} – {fmtTime(a.end)}</dd>
            <dt>Booked</dt><dd>{a.channel === "ONLINE" ? "Online by the patient" : "By the practice"}</dd>
            <dt>Status</dt><dd><AppointmentChip status={a.status} /> {a.cancellationReason && <span className="small muted">({a.cancellationReason})</span>}</dd>
          </dl>
          {!readOnly && open && (
            <div className="row">
              {a.status === "SCHEDULED" && <button className="btn" disabled={busy} onClick={() => run(() => api.setAppointmentStatus(a.id, "CONFIRMED"), "Appointment confirmed.")}>Confirm</button>}
              {started && <button className="btn secondary" disabled={busy} onClick={() => run(() => api.setAppointmentStatus(a.id, "COMPLETED"), "Marked as completed.")}>Mark completed</button>}
              {started && <button className="btn secondary" style={{ color: "var(--bad)" }} disabled={busy} onClick={() => run(() => api.setAppointmentStatus(a.id, "NO_SHOW"), "Marked as no-show.")}>Mark no-show</button>}
              {!started && <button className="btn secondary" disabled={busy} onClick={() => setMoving(true)}>Reschedule</button>}
              {!started && <button className="btn secondary" style={{ color: "var(--bad)" }} disabled={busy} onClick={() => setConfirmCancel(true)}>Cancel…</button>}
            </div>
          )}
          {isDoctor && a.patientId && <Link to={`/app/patients/${a.patientId}${open ? `?consult=${a.id}` : ""}`} className="btn ghost">Open the patient record →</Link>}
        </div>
      )}
    </Modal>
  );
}

function BookForPatient({ start, doctorId, types, onClose, onBooked }: { start: string; doctorId: string; types: { id: string; name: string; durationMinutes: number }[]; onClose: () => void; onBooked: () => void }) {
  const toast = useToast();
  const [q, setQ] = useState("");
  const [patient, setPatient] = useState<Patient | null>(null);
  const [typeId, setTypeId] = useState(types[0]?.id ?? "");
  const [busy, setBusy] = useState(false);
  const found = useAsync(() => (q.trim().length >= 2 ? api.searchPatients(q) : Promise.resolve([])), [q]);

  async function book() {
    if (!patient) return;
    setBusy(true);
    try {
      await api.book({ doctorId, typeId, start, patientId: patient.id });
      toast(`Booked for ${patient.firstName} ${patient.lastName}. Status: scheduled, confirm it once the patient agrees.`);
      onBooked();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Booking failed.", true);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal title={`Book · ${fmtDay(start)} at ${fmtTime(start)}`} onClose={onClose} footer={
      <><button className="btn secondary" onClick={onClose}>Cancel</button><button className="btn" disabled={!patient || busy} onClick={book}>{busy && <span className="spinner" />}Book</button></>
    }>
      <div className="form">
        <label className="field">Patient<span className="hint">Search by name or phone. New patient? Create the file in Patients first.</span>
          <input value={q} onChange={(e) => { setQ(e.target.value); setPatient(null); }} placeholder="e.g. Kefi or +216 20" autoFocus />
        </label>
        {!patient && (found.data ?? []).slice(0, 6).map((p) => (
          <button key={p.id} className="btn secondary" style={{ justifyContent: "flex-start" }} onClick={() => { setPatient(p); setQ(`${p.firstName} ${p.lastName}`); }}>
            {p.firstName} {p.lastName} <span className="muted small">· {p.phone}</span>
          </button>
        ))}
        <label className="field">Appointment type
          <select value={typeId} onChange={(e) => setTypeId(e.target.value)}>{types.map((t) => <option key={t.id} value={t.id}>{t.name} · {t.durationMinutes} min</option>)}</select>
        </label>
      </div>
    </Modal>
  );
}
