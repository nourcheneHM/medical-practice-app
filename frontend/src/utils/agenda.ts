import { localDateKey, localTime } from "./format";

const DEFAULT_FIRST = 7;
const DEFAULT_LAST = 20;
const hh = (h: number) => `${String(h).padStart(2, "0")}:00:00`;

/**
 * Hours shown by the day and week views: 07:00–20:00, widened (whole hours, Africa/Tunis) so that every appointment is
 * visible. One that ends at midnight or later needs the end of its day; if it goes on, also the start of the next one.
 */
export function agendaHours(appointments: { start: string; end: string }[]): { slotMinTime: string; slotMaxTime: string } {
  let first = DEFAULT_FIRST;
  let last = DEFAULT_LAST;
  for (const a of appointments) {
    const [endHour, endMinute] = localTime(a.end).split(":").map(Number);
    first = Math.min(first, Number(localTime(a.start).slice(0, 2)));
    if (localDateKey(a.start) === localDateKey(a.end)) {
      last = Math.max(last, endMinute > 0 ? endHour + 1 : endHour);
    } else {
      last = 24;
      if (endHour > 0 || endMinute > 0) first = 0;
    }
  }
  return { slotMinTime: hh(first), slotMaxTime: hh(last) };
}
