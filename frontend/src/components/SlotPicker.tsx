import { useMemo, useState } from "react";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { useAsync } from "../hooks/useAsync";
import { api } from "../services/api";
import type { Slot } from "../types/domain";
import { addDays, fmtShortDay, fmtTime, localDateKey, todayKey } from "../utils/format";
import { ErrorBox, Loading } from "./ui";

/** Week view of the free slots of one doctor (only free slots are ever shown, FR-1.2). */
export function SlotPicker({ doctorId, typeId, selected, onSelect, reloadKey = 0 }: { doctorId: string; typeId: string; selected?: string; onSelect: (s: Slot) => void; reloadKey?: number }) {
  const [weekStart, setWeekStart] = useState(todayKey());
  const days = 6;
  const slots = useAsync(() => api.getSlots(doctorId, typeId, weekStart, days), [doctorId, typeId, weekStart, reloadKey]);
  const byDay = useMemo(() => {
    const map = new Map<string, Slot[]>();
    for (let i = 0; i < days; i++) map.set(addDays(weekStart, i), []);
    (slots.data ?? []).forEach((s) => map.get(localDateKey(s.start))?.push(s));
    return [...map.entries()];
  }, [slots.data, weekStart]);

  return (
    <div>
      <div className="row" style={{ padding: "12px 16px" }}>
        <button className="iconbtn" aria-label="Previous days" disabled={weekStart <= todayKey()} onClick={() => setWeekStart(addDays(weekStart, -days))}><ChevronLeft size={16} /></button>
        <button className="iconbtn" aria-label="Next days" onClick={() => setWeekStart(addDays(weekStart, days))}><ChevronRight size={16} /></button>
        <b>{fmtShortDay(`${weekStart}T12:00:00Z`)} – {fmtShortDay(`${addDays(weekStart, days - 1)}T12:00:00Z`)}</b>
        <span className="small muted right">Times in Tunis time</span>
      </div>
      {slots.loading && <Loading label="Loading free slots…" />}
      {slots.error && <div className="pad"><ErrorBox error={slots.error} onRetry={slots.reload} /></div>}
      {!slots.loading && !slots.error && (
        <div className="slot-grid">
          {byDay.map(([day, list]) => (
            <div className="slot-col" key={day}>
              <div className="dh">
                <div className="d">{fmtShortDay(`${day}T12:00:00Z`).split(" ")[0]}</div>
                <div className="n">{day.slice(8)}</div>
                <div className="small muted">{list.length ? `${list.length} free` : "No slot"}</div>
              </div>
              {list.map((s) => (
                <button key={s.start} className={`slot${selected === s.start ? " pick" : ""}`} onClick={() => onSelect(s)} aria-pressed={selected === s.start}>
                  {fmtTime(s.start)}
                </button>
              ))}
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
