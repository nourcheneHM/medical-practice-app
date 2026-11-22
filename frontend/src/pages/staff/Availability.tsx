import { useEffect, useState } from "react";
import { CalendarOff, Plus, Trash2 } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, ErrorBox, Loading, PageHeader, Empty } from "../../components/ui";
import type { TimeOff } from "../../types/domain";
import { fmtDateTime, fmtMoney, tunisInstant } from "../../utils/format";

const DAYS = ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"];

interface Row {
  enabled: boolean;
  startTime: string;
  endTime: string;
  breakStart: string;
  breakEnd: string;
}

export function Availability() {
  useDocumentTitle("My availability");
  const { user } = useAuth();
  const toast = useToast();
  const doctors = useAsync(() => api.listDoctors(), []);
  const doctor = doctors.data?.find((d) => d.userId === user?.id);
  const hours = useAsync(() => (doctor ? api.getAvailability(doctor.id) : Promise.resolve([])), [doctor?.id]);
  const off = useAsync(() => (doctor ? api.listTimeOff(doctor.id) : Promise.resolve([])), [doctor?.id]);
  const types = useAsync(() => api.listAppointmentTypes(), []);
  const [rows, setRows] = useState<Row[]>([]);
  const [busy, setBusy] = useState(false);
  const [newOff, setNewOff] = useState({ from: "", to: "", reason: "" });
  const [removing, setRemoving] = useState<TimeOff | null>(null);

  useEffect(() => {
    if (!hours.data) return;
    setRows(DAYS.map((_, i) => {
      const r = hours.data!.find((a) => a.dayOfWeek === i + 1);
      return { enabled: !!r, startTime: r?.startTime ?? "09:00", endTime: r?.endTime ?? "17:00", breakStart: r?.breakStart ?? "", breakEnd: r?.breakEnd ?? "" };
    }));
  }, [hours.data]);

  async function saveHours() {
    if (!doctor) return;
    setBusy(true);
    try {
      await api.saveAvailability(doctor.id, rows.flatMap((r, i) => (r.enabled ? [{ dayOfWeek: i + 1, startTime: r.startTime, endTime: r.endTime, breakStart: r.breakStart || null, breakEnd: r.breakEnd || null }] : [])));
      toast("Working hours saved. Free slots are updated for patients.");
      hours.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Save failed.", true);
    } finally {
      setBusy(false);
    }
  }

  async function addOff(e: React.FormEvent) {
    e.preventDefault();
    if (!doctor || !newOff.from || !newOff.to) return;
    try {
      await api.addTimeOff(doctor.id, { start: tunisInstant(newOff.from, "00:00").toISOString(), end: tunisInstant(newOff.to, "23:59").toISOString(), reason: newOff.reason || undefined });
      toast("Time off added. Check the agenda for appointments in that period.");
      setNewOff({ from: "", to: "", reason: "" });
      off.reload();
    } catch (err) {
      toast(err instanceof ApiError ? err.message : "Could not add the time off.", true);
    }
  }

  if (doctors.loading || hours.loading) return <Loading />;
  if (hours.error) return <ErrorBox error={hours.error} />;
  const set = (i: number, patch: Partial<Row>) => setRows(rows.map((r, k) => (k === i ? { ...r, ...patch } : r)));

  return (
    <div>
      <PageHeader title="My availability" sub="Patients only see free slots inside these hours, outside breaks and time off." />
      <div className="grid cols-2" style={{ alignItems: "start" }}>
        <div className="card">
          <div className="card-head"><h2>Weekly working hours</h2><div className="spacer" /><button className="btn" onClick={saveHours} disabled={busy}>Save</button></div>
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Day</th><th>Start</th><th>End</th><th>Break</th></tr></thead>
              <tbody>
                {rows.map((r, i) => (
                  <tr key={DAYS[i]}>
                    <td><label className="check" style={{ alignItems: "center" }}><input type="checkbox" checked={r.enabled} onChange={(e) => set(i, { enabled: e.target.checked })} /> {DAYS[i]}</label></td>
                    <td><input type="time" value={r.startTime} disabled={!r.enabled} onChange={(e) => set(i, { startTime: e.target.value })} aria-label={`${DAYS[i]} start`} /></td>
                    <td><input type="time" value={r.endTime} disabled={!r.enabled} onChange={(e) => set(i, { endTime: e.target.value })} aria-label={`${DAYS[i]} end`} /></td>
                    <td className="row" style={{ flexWrap: "nowrap" }}>
                      <input type="time" value={r.breakStart} disabled={!r.enabled} onChange={(e) => set(i, { breakStart: e.target.value })} aria-label={`${DAYS[i]} break start`} />
                      <input type="time" value={r.breakEnd} disabled={!r.enabled} onChange={(e) => set(i, { breakEnd: e.target.value })} aria-label={`${DAYS[i]} break end`} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
        <div className="stack">
          <div className="card">
            <div className="card-head"><h2>Time off</h2></div>
            <form className="pad row" onSubmit={addOff} style={{ alignItems: "flex-end", paddingTop: 0 }}>
              <label className="field">From<input type="date" value={newOff.from} onChange={(e) => setNewOff({ ...newOff, from: e.target.value })} /></label>
              <label className="field">To<input type="date" value={newOff.to} min={newOff.from} onChange={(e) => setNewOff({ ...newOff, to: e.target.value })} /></label>
              <label className="field" style={{ flex: 1 }}>Reason<input value={newOff.reason} onChange={(e) => setNewOff({ ...newOff, reason: e.target.value })} placeholder="Optional" /></label>
              <button className="btn" disabled={!newOff.from || !newOff.to}><Plus size={15} /> Add</button>
            </form>
            {off.data?.length ? (
              <table className="table"><tbody>{off.data.map((o) => (
                <tr key={o.id}><td><CalendarOff size={15} color="var(--warn)" /> {fmtDateTime(o.start)} → {fmtDateTime(o.end)}</td><td className="muted">{o.reason}</td><td><button className="iconbtn" aria-label="Remove" onClick={() => setRemoving(o)}><Trash2 size={15} /></button></td></tr>
              ))}</tbody></table>
            ) : <Empty text="No time off planned." />}
            <p className="small muted pad" style={{ paddingTop: 0 }}>Adding time off does not cancel existing appointments: move or cancel them in the agenda so patients are told.</p>
          </div>
          <div className="card">
            <div className="card-head"><h2>Appointment types</h2><span className="small muted right">Managed by the administrator</span></div>
            <table className="table"><tbody>{(types.data ?? []).map((t) => (
              <tr key={t.id}><td><i style={{ display: "inline-block", width: 10, height: 10, borderRadius: 3, background: t.color, marginRight: 8 }} />{t.name}</td><td>{t.durationMinutes} min</td><td className="num">{fmtMoney(t.price)}</td></tr>
            ))}</tbody></table>
          </div>
        </div>
      </div>
      {removing && doctor && (
        <ConfirmDialog title="Remove this time off?" confirmLabel="Remove" danger onCancel={() => setRemoving(null)}
          onConfirm={async () => { await api.deleteTimeOff(doctor.id, removing.id); setRemoving(null); off.reload(); toast("Time off removed."); }}
          message="Patients will be able to book in this period again." />
      )}
    </div>
  );
}
