import { t } from "../../i18n";
import { useMemo, useState } from "react";
import FullCalendar from "@fullcalendar/react";
import timeGridPlugin from "@fullcalendar/timegrid";
import dayGridPlugin from "@fullcalendar/daygrid";
import listPlugin from "@fullcalendar/list";
import interactionPlugin from "@fullcalendar/interaction";
import luxonPlugin from "@fullcalendar/luxon3";
import frLocale from "@fullcalendar/core/locales/fr";
import deLocale from "@fullcalendar/core/locales/de";
import enLocale from "@fullcalendar/core/locales/en-gb";
import { getLanguage } from "../../i18n";
import type { DatesSetArg, EventClickArg } from "@fullcalendar/core";
import { CalendarPlus } from "lucide-react";
import { doctorsApi } from "../../services/api/people";
import { appointmentsApi } from "../../services/api/scheduling";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { ErrorBox, PageHeader } from "../../components/ui";
import { AppointmentModal } from "../../components/staff/AppointmentModal";
import { BookForPatient } from "../../components/staff/BookForPatient";
import type { Appointment, AppointmentStatus } from "../../types/domain";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { agendaHours } from "../../utils/agenda";
import { config } from "../../config";

const COLORS: Record<AppointmentStatus, [string, string]> = {
  CONFIRME: ["#0E7C86", "#fff"], PLANIFIE: ["#E9F0FC", "#2F6FDB"], TERMINE: ["#EEF1F4", "#5D6E7E"], ABSENT: ["#FCEBEB", "#D14343"], ANNULE: ["#F4F7F9", "#93A1AE"],
};

/**
 * G-19: GET /appointments?from&to (instants, ≤ 62 days = the visible range) — doctor: own agenda; secretary: all doctors
 * or one. FullCalendar runs in Africa/Tunis (Luxon plugin), so the display is the same whatever the computer's zone.
 */
export function Agenda() {
  useDocumentTitle(t("Agenda"));
  const { user } = useAuth();
  const isSecretary = user?.role === "SECRETARY";
  const doctors = useAsync(() => (isSecretary ? doctorsApi.list() : Promise.resolve([])), [isSecretary]);
  const [range, setRange] = useState<{ from: string; to: string } | null>(null);
  const [doctorId, setDoctorId] = useState("");
  const [showCancelled, setShowCancelled] = useState(false);
  const [open, setOpen] = useState<Appointment | null>(null);
  const [booking, setBooking] = useState(false);

  const appts = useAsync(() => (range ? appointmentsApi.list({ ...range, doctorId: doctorId || undefined }) : Promise.resolve([])), [range?.from, range?.to, doctorId]);
  const shown = useMemo(() => (appts.data ?? []).filter((a) => showCancelled || a.status !== "ANNULE"), [appts.data, showCancelled]);
  const hours = useMemo(() => agendaHours(shown), [shown]);
  const events = useMemo(() => shown.map((a) => ({
    id: a.id, start: a.start, end: a.end,
    title: `${a.patient ? `${a.patient.lastName.toUpperCase()} ${a.patient.firstName}` : t("Patient")}${isSecretary && !doctorId ? ` · Dr ${a.doctor.lastName}` : ""}`,
    backgroundColor: COLORS[a.status][0], textColor: COLORS[a.status][1], borderColor: COLORS[a.status][0],
  })), [shown, doctorId, isSecretary]);

  const onDates = (arg: DatesSetArg) => setRange({ from: arg.startStr, to: arg.endStr });
  const onClick = (arg: EventClickArg) => setOpen(appts.data?.find((a) => a.id === arg.event.id) ?? null);

  return (
    <div>
      <PageHeader title={t("Agenda")} sub={isSecretary ? t("Tous les médecins, ou un seul. Cliquez sur un rendez-vous pour le gérer.") : t("Votre agenda. Cliquez sur un rendez-vous pour le gérer.")}
        actions={
          <>
            {isSecretary && (
              <label className="field inline">{t("Médecin")}
                <select value={doctorId} onChange={(e) => setDoctorId(e.target.value)}>
                  <option value="">{t("Tous les médecins")}</option>
                  {(doctors.data ?? []).map((d) => <option key={d.id} value={d.id}>{t("Dr")} {d.firstName} {d.lastName}</option>)}
                </select>
              </label>
            )}
            <label className="check" style={{ alignItems: "center" }}><input type="checkbox" checked={showCancelled} onChange={(e) => setShowCancelled(e.target.checked)} /> {t("Afficher les annulés")}</label>
            <button className="btn" onClick={() => setBooking(true)}><CalendarPlus size={16} /> {t("Nouveau rendez-vous")}</button>
          </>
        } />
      {appts.error && <div style={{ marginBottom: 12 }}><ErrorBox error={appts.error} onRetry={appts.reload} /></div>}
      <div className="card pad">
        <FullCalendar
          plugins={[luxonPlugin, timeGridPlugin, dayGridPlugin, listPlugin, interactionPlugin]}
          timeZone={config.timeZone}
          locale={getLanguage() === "de" ? deLocale : getLanguage() === "en" ? enLocale : frLocale}
          initialView={window.innerWidth < 700 ? "listWeek" : "timeGridWeek"}
          headerToolbar={{ left: "prev,next today", center: "title", right: "timeGridDay,timeGridWeek,dayGridMonth,listWeek" }}
          firstDay={1}
          slotMinTime={hours.slotMinTime}
          slotMaxTime={hours.slotMaxTime}
          slotDuration="00:15:00"
          slotLabelInterval="01:00"
          slotEventOverlap={false}
          allDaySlot={false}
          nowIndicator
          height="auto"
          slotLabelFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
          eventTimeFormat={{ hour: "2-digit", minute: "2-digit", hour12: false }}
          events={events}
          datesSet={onDates}
          eventClick={onClick}
        />
        <div className="row small muted" style={{ marginTop: 10 }}>
          {(Object.keys(COLORS) as AppointmentStatus[]).filter((s) => s !== "PLANIFIE" && (showCancelled || s !== "ANNULE")).map((s) => (
            <span key={s} className="row" style={{ gap: 5 }}><i className="legend" style={{ background: COLORS[s][0], borderColor: COLORS[s][1] }} />{APPOINTMENT_STATUS[s]}</span>
          ))}
          <span className="right">{t("Heures du cabinet (Tunis)")}</span>
        </div>
      </div>
      {open && <AppointmentModal a={open} onClose={() => setOpen(null)} onChanged={appts.reload} />}
      {booking && <BookForPatient doctorId={doctorId || undefined} onClose={() => setBooking(false)} onBooked={() => { setBooking(false); appts.reload(); }} />}
    </div>
  );
}
