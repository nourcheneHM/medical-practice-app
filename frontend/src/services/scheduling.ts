import type { Appointment, Availability, Slot, TimeOff } from "../types/domain";
import { isoWeekday, tunisInstant } from "../utils/format";

/**
 * Free slots of one doctor on one day (FR-1.2). Used by the mock backend; the real backend applies the same rules
 * and the database exclusion constraint is the final guarantee against double booking (FR-1.3).
 *
 * A slot is offered only if it is inside the working hours, outside the break, outside any time off,
 * does not overlap a non-cancelled appointment, and starts in the future.
 */
export function generateSlots(input: {
  doctorId: string;
  dateKey: string;
  durationMinutes: number;
  availability: Availability[];
  timeOff: TimeOff[];
  appointments: Pick<Appointment, "start" | "end" | "status" | "doctorId">[];
  now: Date;
}): Slot[] {
  const { doctorId, dateKey, durationMinutes, now } = input;
  const day = isoWeekday(dateKey);
  const rows = input.availability.filter((a) => a.doctorId === doctorId && a.dayOfWeek === day);
  const busy = input.appointments
    .filter((a) => a.doctorId === doctorId && a.status !== "CANCELLED")
    .map((a) => [Date.parse(a.start), Date.parse(a.end)] as const);
  const off = input.timeOff.filter((t) => t.doctorId === doctorId).map((t) => [Date.parse(t.start), Date.parse(t.end)] as const);
  const overlaps = (s: number, e: number, ranges: readonly (readonly [number, number])[]) => ranges.some(([a, b]) => s < b && a < e);

  const slots: Slot[] = [];
  const step = durationMinutes * 60_000;
  for (const row of rows) {
    const dayStart = tunisInstant(dateKey, row.startTime).getTime();
    const dayEnd = tunisInstant(dateKey, row.endTime).getTime();
    const pause = row.breakStart && row.breakEnd
      ? [[tunisInstant(dateKey, row.breakStart).getTime(), tunisInstant(dateKey, row.breakEnd).getTime()] as const]
      : [];
    for (let s = dayStart; s + step <= dayEnd; s += step) {
      const e = s + step;
      if (s <= now.getTime() || overlaps(s, e, pause) || overlaps(s, e, off) || overlaps(s, e, busy)) continue;
      slots.push({ doctorId, start: new Date(s).toISOString(), end: new Date(e).toISOString() });
    }
  }
  return slots.sort((a, b) => a.start.localeCompare(b.start));
}

/** True when two appointments of the same doctor overlap (what the database constraint forbids). */
export function conflicts(
  candidate: { doctorId: string; start: string; end: string },
  existing: Pick<Appointment, "doctorId" | "start" | "end" | "status" | "id">[],
  ignoreId?: string,
): boolean {
  const s = Date.parse(candidate.start);
  const e = Date.parse(candidate.end);
  return existing.some(
    (a) => a.id !== ignoreId && a.doctorId === candidate.doctorId && a.status !== "CANCELLED" && s < Date.parse(a.end) && Date.parse(a.start) < e,
  );
}
