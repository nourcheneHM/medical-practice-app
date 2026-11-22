import { useState } from "react";
import { Link } from "react-router-dom";
import { CalendarPlus } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useToast } from "../../contexts/ToastContext";
import { AppointmentChip, ConfirmDialog, Empty, ErrorBox, Loading, Modal } from "../../components/ui";
import { SlotPicker } from "../../components/SlotPicker";
import type { Appointment, Slot } from "../../types/domain";
import { fmtDay, fmtTime } from "../../utils/format";

export function MyAppointments() {
  useDocumentTitle("My appointments");
  const toast = useToast();
  const list = useAsync(() => api.myAppointments(), []);
  const settings = useAsync(() => api.getSettings(), []);
  const [cancel, setCancel] = useState<Appointment | null>(null);
  const [move, setMove] = useState<Appointment | null>(null);
  const [slot, setSlot] = useState<Slot | null>(null);
  const [busy, setBusy] = useState(false);
  const deadline = (settings.data?.cancellationDeadlineHours ?? 24) * 3_600_000;
  const now = Date.now();
  const upcoming = (list.data ?? []).filter((a) => Date.parse(a.end) > now && a.status !== "CANCELLED").sort((a, b) => a.start.localeCompare(b.start));
  const past = (list.data ?? []).filter((a) => !upcoming.includes(a));
  const canChange = (a: Appointment) => Date.parse(a.start) - now >= deadline;

  async function run(action: () => Promise<unknown>, ok: string) {
    setBusy(true);
    try {
      await action();
      toast(ok);
      setCancel(null);
      setMove(null);
      setSlot(null);
      list.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "The change failed.", true);
    } finally {
      setBusy(false);
    }
  }

  const row = (a: Appointment, actions: boolean) => (
    <tr key={a.id}>
      <td><b>{fmtDay(a.start)}</b><div className="small muted">{fmtTime(a.start)} – {fmtTime(a.end)}</div></td>
      <td>{a.typeName}</td>
      <td>{a.doctorName}</td>
      <td><AppointmentChip status={a.status} /></td>
      <td style={{ textAlign: "right" }}>
        {actions && (canChange(a) ? (
          <div className="row" style={{ justifyContent: "flex-end" }}>
            <button className="btn ghost small" onClick={() => setMove(a)}>Reschedule</button>
            <button className="btn ghost small" style={{ color: "var(--bad)" }} onClick={() => setCancel(a)}>Cancel</button>
          </div>
        ) : <span className="small muted">Less than {deadline / 3_600_000} h before: call the practice</span>)}
      </td>
    </tr>
  );

  return (
    <div className="pub-main">
      <div className="page-head">
        <div><h1>My appointments</h1><div className="sub">Cancel or reschedule online until {deadline / 3_600_000} hours before the appointment.</div></div>
        <div className="spacer" />
        <Link to="/patient/book" className="btn"><CalendarPlus size={16} /> Book</Link>
      </div>
      {list.loading && <Loading />}
      {list.error && <ErrorBox error={list.error} onRetry={list.reload} />}
      {list.data && (
        <div className="stack">
          <div className="card">
            <div className="card-head"><h2>Upcoming</h2></div>
            {upcoming.length ? <div className="table-wrap"><table className="table"><thead><tr><th>Date</th><th>Type</th><th>Doctor</th><th>Status</th><th /></tr></thead><tbody>{upcoming.map((a) => row(a, true))}</tbody></table></div> : <Empty text="No upcoming appointment." />}
          </div>
          <div className="card">
            <div className="card-head"><h2>Past and cancelled</h2></div>
            {past.length ? <div className="table-wrap"><table className="table"><thead><tr><th>Date</th><th>Type</th><th>Doctor</th><th>Status</th><th /></tr></thead><tbody>{past.map((a) => row(a, false))}</tbody></table></div> : <Empty />}
          </div>
        </div>
      )}
      {cancel && (
        <ConfirmDialog title="Cancel this appointment?" danger busy={busy} confirmLabel="Cancel the appointment" onCancel={() => setCancel(null)}
          onConfirm={() => run(() => api.cancelAppointment(cancel.id), "Appointment cancelled. A confirmation email is on its way.")}
          message={<>{cancel.typeName} with {cancel.doctorName}, {fmtDay(cancel.start)} at {fmtTime(cancel.start)}. The slot will be offered to other patients.</>} />
      )}
      {move && (
        <Modal title="Choose a new time" wide onClose={() => { setMove(null); setSlot(null); }} footer={
          <><button className="btn secondary" onClick={() => setMove(null)}>Keep the current time</button>
            <button className="btn" disabled={!slot || busy} onClick={() => slot && run(() => api.rescheduleAppointment(move.id, slot.start), "Appointment moved.")}>Move to {slot ? `${fmtDay(slot.start)}, ${fmtTime(slot.start)}` : "…"}</button></>
        }>
          <p className="muted">Current: {fmtDay(move.start)} at {fmtTime(move.start)} with {move.doctorName}.</p>
          <div className="card"><SlotPicker doctorId={move.doctorId} typeId={move.typeId} selected={slot?.start} onSelect={setSlot} /></div>
        </Modal>
      )}
    </div>
  );
}
