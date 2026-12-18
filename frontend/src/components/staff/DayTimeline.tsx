import type { CSSProperties } from "react";
import type { Appointment } from "../../types/domain";
import { useNow } from "../../hooks/useAsync";
import { APPOINTMENT_STATUS } from "../../i18n/labels";
import { fmtTime, localDateKey, localTime } from "../../utils/format";
import { t } from "../../i18n";

const minutes = (iso: string | Date) => {
  const [h, m] = localTime(iso).split(":").map(Number);
  return h * 60 + m;
};
/** A line must fit, and be easy to touch (44px target plus its 2px of spacing). */
const MIN_EVENT = 46;

/**
 * One day's appointments drawn to scale, from the hour of the first one to the hour after the last one. `byDoctor` gives
 * each doctor a column (the practice's day); a doctor sees a single column. One doctor's appointments never overlap.
 */
export function DayTimeline({ items, byDoctor = false, onOpen }: { items: Appointment[]; byDoctor?: boolean; onOpen: (a: Appointment) => void }) {
  const now = new Date(useNow());
  if (items.length === 0) return null;
  const spans = items.map((a) => ({ a, from: minutes(a.start), to: localDateKey(a.start) === localDateKey(a.end) ? minutes(a.end) : 24 * 60 }));
  const first = Math.floor(Math.min(...spans.map((s) => s.from)) / 60);
  const last = Math.ceil(Math.max(...spans.map((s) => s.to)) / 60);
  const hour = Math.max(56, Math.ceil((MIN_EVENT * 60) / Math.min(...spans.map((s) => s.to - s.from))));
  const y = (min: number) => ((min - first * 60) / 60) * hour;
  const doctors = byDoctor ? [...new Map(items.map((a) => [a.doctor.id, a.doctor])).values()] : [null];
  const nowMin = minutes(now);
  const showNow = localDateKey(now) === localDateKey(items[0].start) && nowMin >= first * 60 && nowMin <= last * 60;

  return (
    <div className="day"
      style={{ "--hour": `${hour}px`, gridTemplateColumns: `52px repeat(${doctors.length}, minmax(${byDoctor ? 170 : 0}px, 1fr))` } as CSSProperties}>
      {byDoctor && <><span />{doctors.map((d) => <div className="day-head" key={d!.id}>{t("Dr")} {d!.lastName}</div>)}</>}
      <div className="day-hours" style={{ height: y(last * 60) }} aria-hidden="true">
        {Array.from({ length: last - first + 1 }, (_, i) => <span key={i} style={{ top: i * hour }}>{String(first + i).padStart(2, "0")}:00</span>)}
      </div>
      {doctors.map((d) => (
        <ul className="day-lane" key={d?.id ?? "me"}>
          {showNow && <li className="day-now" style={{ top: y(nowMin) }} aria-hidden="true" />}
          {spans.filter((s) => !d || s.a.doctor.id === d.id).map(({ a, from, to }) => (
            <li key={a.id} style={{ top: y(from), height: y(to) - y(from) }}>
              <button type="button" className={`day-ev ${a.status}`} onClick={() => onOpen(a)}>
                <span className="num">{fmtTime(a.start)}</span>
                <b>{a.patient ? `${a.patient.lastName.toUpperCase()} ${a.patient.firstName}` : "-"}</b>
                {/* Confirmed is the normal case: only the other statuses are written. */}
                {a.status !== "CONFIRME" && <span className="st">{APPOINTMENT_STATUS[a.status]}</span>}
              </button>
            </li>
          ))}
        </ul>
      ))}
    </div>
  );
}
