import { useEffect, useState } from "react";
import { CalendarOff, Plus, Trash2, X } from "lucide-react";
import { doctorsApi } from "../../services/api/people";
import { schedulingApi } from "../../services/api/scheduling";
import { ApiError } from "../../services/http";
import { messageFor } from "../../services/errors";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { ConfirmDialog, Empty, ErrorBox, Field, Loading, PageHeader } from "../../components/ui";
import { AppointmentModal } from "../../components/staff/AppointmentModal";
import type { Appointment, WorkingInterval } from "../../types/domain";
import { addDays, doctorName, fmtDateTime, fmtDay, fmtTime, fullName, toInstantParam, todayKey } from "../../utils/format";
import { t } from "../../i18n";

const DAYS = ["Lundi", "Mardi", "Mercredi", "Jeudi", "Vendredi", "Samedi", "Dimanche"];

export function Availability() {
  useDocumentTitle(t("Horaires et absences"));
  const { user } = useAuth();
  const isSecretary = user?.role === "SECRETARY";
  const doctors = useAsync(() => (isSecretary ? doctorsApi.list() : Promise.resolve([])), [isSecretary]);
  const [chosen, setChosen] = useState("");
  useEffect(() => {
    if (isSecretary && !chosen && doctors.data?.length) setChosen(doctors.data[0].id);
  }, [isSecretary, chosen, doctors.data]);
  const doctor = isSecretary ? chosen : "me";

  return (
    <div>
      <PageHeader title={t("Horaires et absences")} sub={t("Les patients ne voient que des créneaux libres dans ces horaires, hors absences. Modifier les horaires ne déplace aucun rendez-vous.")}
        actions={isSecretary && (
          <label className="field inline">{t("Médecin")}
            <select value={chosen} onChange={(e) => setChosen(e.target.value)}>{(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{doctorName(d)}</option>)}</select>
          </label>
        )} />
      {doctor && (
        <div className="grid cols-2" style={{ alignItems: "start" }}>
          <WorkingHours key={`wh-${doctor}`} doctor={doctor} />
          <Unavailabilities key={`un-${doctor}`} doctor={doctor} />
        </div>
      )}
      {isSecretary && doctors.data?.length === 0 && <Empty text={t("Aucun médecin actif.")} />}
    </div>
  );
}

/** PUT /doctors/{doctor}/working-hours replaces the whole week; several intervals per day, breaks are the gaps. */
function WorkingHours({ doctor }: { doctor: string }) {
  const toast = useToast();
  const hours = useAsync(() => schedulingApi.workingHours(doctor), [doctor]);
  const [week, setWeek] = useState<WorkingInterval[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  useEffect(() => {
    if (hours.data) setWeek([...hours.data].sort((a, b) => a.dayOfWeek - b.dayOfWeek || a.startTime.localeCompare(b.startTime)));
  }, [hours.data]);

  if (hours.loading && !week) return <div className="card"><Loading /></div>;
  if (hours.error) return <div className="card pad"><ErrorBox error={hours.error} onRetry={hours.reload} /></div>;
  if (!week) return null;

  const update = (i: number, patch: Partial<WorkingInterval>) => setWeek(week.map((w, j) => (j === i ? { ...w, ...patch } : w)));
  const add = (day: number) => {
    const last = week.filter((w) => w.dayOfWeek === day).sort((a, b) => a.endTime.localeCompare(b.endTime)).at(-1);
    if (!last) return setWeek([...week, { dayOfWeek: day, startTime: "08:00", endTime: "12:00" }]);
    // Next interval: after a one-hour break at the earliest, four hours long, never past 23:59.
    const toMin = (t: string) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3, 5));
    const toTime = (m: number) => `${String(Math.floor(m / 60)).padStart(2, "0")}:${String(m % 60).padStart(2, "0")}`;
    const start = Math.min(Math.max(toMin(last.endTime) + 60, 14 * 60), 23 * 60);
    setWeek([...week, { dayOfWeek: day, startTime: toTime(start), endTime: toTime(Math.min(start + 240, 23 * 60 + 59)) }]);
  };

  async function save() {
    const bad = week!.find((w) => w.startTime >= w.endTime);
    if (bad) return setError(t("{day} : le début doit précéder la fin.", { day: t(DAYS[bad.dayOfWeek - 1]) }));
    setBusy(true);
    setError(null);
    try {
      const saved = await schedulingApi.saveWorkingHours(doctor, week!.map((w) => ({ dayOfWeek: w.dayOfWeek, startTime: w.startTime.slice(0, 5), endTime: w.endTime.slice(0, 5) })));
      setWeek(saved);
      toast(t("Horaires enregistrés."));
    } catch (e) {
      setError(e instanceof ApiError && e.code === "VALIDATION_FAILED" ? t("Horaires invalides : des intervalles se chevauchent ou une heure est incorrecte.") : messageFor(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="card">
      <div className="card-head"><h2>{t("Horaires de la semaine")}</h2><div className="spacer" /><button className="btn" onClick={save} disabled={busy}>{busy && <span className="spinner" />}{t("Enregistrer")}</button></div>
      <div className="pad form" style={{ paddingTop: 0 }}>
        {error && <div className="alert bad" role="alert">{error}</div>}
        {DAYS.map((dayName, d) => {
          const label = t(dayName);
          const day = d + 1;
          const rows = week.map((w, i) => ({ w, i })).filter(({ w }) => w.dayOfWeek === day);
          return (
            <div key={day} className="wh-day">
              <b>{label}</b>
              <div className="wh-intervals">
                {rows.length === 0 && <span className="small muted">{t("Fermé")}</span>}
                {rows.map(({ w, i }) => (
                  <div key={i} className="row" style={{ flexWrap: "nowrap" }}>
                    <input type="time" step={300} value={w.startTime.slice(0, 5)} onChange={(e) => update(i, { startTime: e.target.value })} aria-label={t("{day} début", { day: label })} />
                    <span className="muted">–</span>
                    <input type="time" step={300} value={w.endTime.slice(0, 5)} onChange={(e) => update(i, { endTime: e.target.value })} aria-label={t("{day} fin", { day: label })} />
                    <button className="iconbtn" onClick={() => setWeek(week.filter((_, j) => j !== i))} aria-label={t("Retirer l'intervalle")}><X size={14} /></button>
                  </div>
                ))}
              </div>
              <button className="btn ghost small" onClick={() => add(day)}><Plus size={14} /> {t("Intervalle")}</button>
            </div>
          );
        })}
        <p className="small muted" style={{ margin: 0 }}>{t("Une pause = l'écart entre deux intervalles du même jour (ex. 08:00–12:00 et 13:00–18:00).")}</p>
      </div>
    </div>
  );
}

/** Preview, then save; while appointments overlap the period (409 UNAVAILABILITY_CONFLICT), list them to move or cancel each, then save again. */
function Unavailabilities({ doctor }: { doctor: string }) {
  const toast = useToast();
  const today = todayKey();
  const list = useAsync(() => schedulingApi.unavailabilities(doctor, toInstantParam(today), toInstantParam(addDays(today, 365))), [doctor, today]);
  const [from, setFrom] = useState({ date: "", time: "08:00" });
  const [to, setTo] = useState({ date: "", time: "18:00" });
  const [conflicts, setConflicts] = useState<Appointment[] | null>(null);
  const [open, setOpen] = useState<Appointment | null>(null);
  const [removing, setRemoving] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const ready = from.date && to.date;
  const startAt = toInstantParam(from.date, from.time);
  const endAt = toInstantParam(to.date, to.time);

  async function preview() {
    setBusy(true);
    setError(null);
    try {
      const r = await schedulingApi.previewUnavailability(doctor, startAt, endAt);
      setConflicts(r.conflictingAppointments);
      if (!r.conflictingAppointments.length) await save();
    } catch (e) {
      setError(messageFor(e));
    } finally {
      setBusy(false);
    }
  }
  async function save() {
    try {
      await schedulingApi.addUnavailability(doctor, startAt, endAt);
      toast(t("Absence enregistrée."));
      setConflicts(null);
      setFrom({ date: "", time: "08:00" });
      setTo({ date: "", time: "18:00" });
      list.reload();
    } catch (e) {
      if (e instanceof ApiError && e.code === "UNAVAILABILITY_CONFLICT") setConflicts((e.extra.conflictingAppointments as Appointment[]) ?? []);
      else setError(messageFor(e));
    }
  }
  async function remove() {
    if (!removing) return;
    setBusy(true);
    try {
      await schedulingApi.deleteUnavailability(doctor, removing);
      toast(t("Absence supprimée."));
      list.reload();
    } catch (e) {
      toast(messageFor(e), true);
    } finally {
      setBusy(false);
      setRemoving(null);
    }
  }
  async function refreshConflicts() {
    const r = await schedulingApi.previewUnavailability(doctor, startAt, endAt).catch(() => null);
    if (r) setConflicts(r.conflictingAppointments);
  }

  return (
    <div className="card">
      <div className="card-head"><h2>{t("Absences")}</h2></div>
      <div className="pad form" style={{ paddingTop: 0 }}>
        {error && <div className="alert bad" role="alert">{error}</div>}
        <div className="form-grid">
          <Field label={t("Du")}><div className="row" style={{ flexWrap: "nowrap" }}><input type="date" min={today} value={from.date} onChange={(e) => { setFrom({ ...from, date: e.target.value }); setConflicts(null); }} /><input type="time" value={from.time} onChange={(e) => { setFrom({ ...from, time: e.target.value }); setConflicts(null); }} /></div></Field>
          <Field label={t("Au")}><div className="row" style={{ flexWrap: "nowrap" }}><input type="date" min={from.date || today} value={to.date} onChange={(e) => { setTo({ ...to, date: e.target.value }); setConflicts(null); }} /><input type="time" value={to.time} onChange={(e) => { setTo({ ...to, time: e.target.value }); setConflicts(null); }} /></div></Field>
        </div>
        {conflicts && conflicts.length > 0 && (
          <div className="alert warn" role="alert">
            <div style={{ flex: 1 }}>
              <b>{t(conflicts.length > 1 ? "{n} rendez-vous chevauchent cette période." : "{n} rendez-vous chevauche cette période.", { n: conflicts.length })}</b> {t("Déplacez ou annulez chacun d'eux, puis enregistrez à nouveau. Rien n'est annulé automatiquement.")}
              <ul className="conflicts">
                {conflicts.map((a) => (
                  <li key={a.id}><span>{fmtDay(a.start)} {fmtTime(a.start)} · {a.patient ? fullName(a.patient) : t("Patient")}</span><button className="btn secondary small" onClick={() => setOpen(a)}>{t("Gérer")}</button></li>
                ))}
              </ul>
            </div>
          </div>
        )}
        <button className="btn" style={{ alignSelf: "flex-start" }} disabled={!ready || busy} onClick={conflicts?.length ? save : preview}><CalendarOff size={15} /> {conflicts?.length ? t("Enregistrer à nouveau") : t("Vérifier et enregistrer")}</button>
      </div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (list.data.length ? (
        <div className="table-wrap">
          <table className="table">
            <tbody>
              {list.data.map((u) => (
                <tr key={u.id}><td><CalendarOff size={15} color="var(--warn)" /> {fmtDateTime(u.startAt)} → {fmtDateTime(u.endAt)}</td><td style={{ textAlign: "right" }}><button className="iconbtn" onClick={() => setRemoving(u.id)} aria-label={t("Supprimer")}><Trash2 size={15} /></button></td></tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text={t("Aucune absence prévue.")} />)}
      {open && <AppointmentModal a={open} onClose={() => { setOpen(null); refreshConflicts(); }} onChanged={refreshConflicts} />}
      {removing && <ConfirmDialog title={t("Supprimer cette absence ?")} busy={busy} confirmLabel={t("Supprimer")} onCancel={() => setRemoving(null)} onConfirm={remove} message={t("Les patients pourront de nouveau réserver sur cette période.")} />}
    </div>
  );
}
