import { Fragment, useState, type CSSProperties } from "react";
import { appointmentsApi } from "../../services/api/scheduling";
import { useAsync } from "../../hooks/useAsync";
import { getLocale, t } from "../../i18n";
import type { Appointment } from "../../types/domain";
import { addDays, isoWeekday, localDateKey, localTime, toInstantParam, todayKey } from "../../utils/format";
import { ErrorBox, Loading, Card } from "../ui";
import { ChartCard, fmtCount } from "../../pages/statistics/parts";

const WEEKS = 8;

/** Appointments per weekday (1 = Monday) and start hour, over the days and hours in use. */
export function countByHour(items: Pick<Appointment, "start">[]) {
  const count = new Map<string, number>();
  const days = new Set<number>();
  const hours = new Set<number>();
  for (const a of items) {
    const day = isoWeekday(localDateKey(a.start));
    const hour = Number(localTime(a.start).slice(0, 2));
    days.add(day);
    hours.add(hour);
    count.set(`${day}-${hour}`, (count.get(`${day}-${hour}`) ?? 0) + 1);
  }
  const sorted = (s: Set<number>) => [...s].sort((a, b) => a - b);
  return { days: sorted(days), hours: sorted(hours), at: (day: number, hour: number) => count.get(`${day}-${hour}`) ?? 0, max: Math.max(1, ...count.values()) };
}

// 2024-01-01 was a Monday.
const dayName = (day: number, weekday: "short" | "long") => new Intl.DateTimeFormat(getLocale(), { timeZone: "UTC", weekday }).format(new Date(Date.UTC(2024, 0, day)));

/** When the practice (or the doctor) is busiest: the stronger the cell, the more appointments at that hour. */
export function BusyHours() {
  const today = todayKey();
  const [read, setRead] = useState("");
  const appts = useAsync(() => appointmentsApi.list({ from: toInstantParam(addDays(today, -7 * WEEKS)), to: toInstantParam(today) }), [today]);
  if (appts.error) return <ErrorBox error={appts.error} onRetry={appts.reload} />;
  if (!appts.data) return <Card><Loading /></Card>;
  const { days, hours, at, max } = countByHour(appts.data.filter((a) => a.status !== "ANNULE"));
  return (
    <ChartCard title={t("Heures les plus chargées")} sub={t("8 dernières semaines")} isEmpty={days.length === 0}
      chart={(
        <div className="heat" style={{ gridTemplateColumns: `44px repeat(${hours.length}, minmax(0, 1fr))` }}>
          <span />{hours.map((h) => <span key={h}>{h}</span>)}
          {days.map((d, r) => (
            <Fragment key={d}>
              <b>{dayName(d, "short")}</b>
              {hours.map((h, c) => (
                <i key={h} style={{ "--v": `${(at(d, h) / max) * 100}%`, "--n": r + c } as CSSProperties}
                  onPointerEnter={() => setRead(t("{day}, {hour} h : {n} rendez-vous", { day: dayName(d, "long"), hour: h, n: fmtCount(at(d, h)) }))} />
              ))}
            </Fragment>
          ))}
        </div>
      )}
      note={read || t("Survolez ou touchez une case pour lire son nombre de rendez-vous.")}
      columns={[{ label: t("Jour") }, ...hours.map((h) => ({ label: `${h} h`, num: true }))]}
      rows={days.map((d) => [dayName(d, "long"), ...hours.map((h) => fmtCount(at(d, h)))])} />
  );
}
