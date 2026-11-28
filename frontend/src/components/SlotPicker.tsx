import { useState } from "react";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { schedulingApi } from "../services/api/scheduling";
import { useAsync } from "../hooks/useAsync";
import { ErrorBox, Loading } from "./ui";
import type { Slot } from "../types/domain";
import { addDays, fmtShortDay, fmtTime, localDateKey, mondayOf, toInstantParam, todayKey } from "../utils/format";
import { t } from "../i18n";

/**
 * One week of free slots of a doctor (GET /doctors/{doctor}/slots, range ≤ 31 days), already limited by the backend to
 * the caller's booking window. Days and times are Africa/Tunis. The value passed to onPick is the slot as received.
 */
export function SlotPicker({ doctor, picked, onPick, reloadKey = 0 }: { doctor: string; picked?: string; onPick: (slot: Slot) => void; reloadKey?: number }) {
  const [week, setWeek] = useState(mondayOf(todayKey()));
  const slots = useAsync(() => schedulingApi.slots(doctor, toInstantParam(week), toInstantParam(addDays(week, 7))), [doctor, week, reloadKey]);
  const days = Array.from({ length: 7 }, (_, i) => addDays(week, i));
  const byDay = new Map<string, Slot[]>();
  for (const s of slots.data ?? []) {
    const k = localDateKey(s.start);
    byDay.set(k, [...(byDay.get(k) ?? []), s]);
  }
  const thisWeek = mondayOf(todayKey());

  return (
    <div>
      <div className="row" style={{ padding: "12px 16px" }}>
        <button className="iconbtn" onClick={() => setWeek(addDays(week, -7))} disabled={week <= thisWeek} aria-label={t("Semaine précédente")}><ChevronLeft size={16} /></button>
        <button className="iconbtn" onClick={() => setWeek(addDays(week, 7))} aria-label={t("Semaine suivante")}><ChevronRight size={16} /></button>
        <b>{t("Semaine du")} {fmtShortDay(`${week}T12:00:00Z`)}</b>
        <span className="small muted right">{t("Heures du cabinet (Tunis)")}</span>
      </div>
      {slots.loading && <Loading label={t("Recherche des créneaux libres…")} />}
      {slots.error && <div className="pad"><ErrorBox error={slots.error} onRetry={slots.reload} /></div>}
      {slots.data && (
        <div className="slot-grid">
          {days.map((d) => {
            const list = byDay.get(d) ?? [];
            return (
              <div className="slot-col" key={d}>
                <div className="dh">
                  <div className="d">{fmtShortDay(`${d}T12:00:00Z`).split(" ")[0]}</div>
                  <div className="n">{Number(d.slice(8))}</div>
                  <div className="small muted">{list.length ? (list.length > 1 ? t("{n} libres", { n: list.length }) : t("{n} libre", { n: list.length })) : t("Aucun")}</div>
                </div>
                {list.map((s) => (
                  <button key={s.start} type="button" className={`slot${picked === s.start ? " pick" : ""}`} onClick={() => onPick(s)}>{fmtTime(s.start)}</button>
                ))}
              </div>
            );
          })}
        </div>
      )}
      {slots.data && slots.data.length === 0 && <p className="small muted pad" style={{ margin: 0 }}>{t("Aucun créneau libre cette semaine : essayez la semaine suivante.")}</p>}
    </div>
  );
}
