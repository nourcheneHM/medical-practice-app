import { isValidE164, toE164 } from "../services/phoneAuth";
import { describe, expect, it } from "vitest";
import { generateSlots, conflicts } from "../services/scheduling";
import { noShowRate, resolvePeriod, revenueByPeriod, occupancyRate } from "../services/analytics";
import { fmtMoney, isoWeekday, localDateKey, tunisInstant, addDays } from "../utils/format";
import type { Appointment, Availability, Invoice } from "../types/domain";

const appt = (start: string, minutes: number, status: Appointment["status"] = "CONFIRMED", doctorId = "d"): Appointment => ({
  id: `${start}-${status}`, patientId: "p", patientName: "P", doctorId, doctorName: "Dr", typeId: "t", typeName: "T",
  start: new Date(start).toISOString(), end: new Date(Date.parse(start) + minutes * 60_000).toISOString(), status, channel: "ONLINE",
});

describe("format", () => {
  it("shows TND with three decimals", () => {
    expect(fmtMoney(50)).toBe("50.000 TND");
    expect(fmtMoney(1234.5, false)).toBe("1,234.500");
  });
  it("converts Tunis wall-clock time to UTC (UTC+1, no daylight saving)", () => {
    expect(tunisInstant("2026-07-15", "09:30").toISOString()).toBe("2026-07-15T08:30:00.000Z");
    expect(tunisInstant("2026-01-15", "09:30").toISOString()).toBe("2026-01-15T08:30:00.000Z");
  });
  it("gives the local date in Tunis, not in UTC", () => {
    expect(localDateKey("2026-11-16T23:30:00Z")).toBe("2026-11-17");
  });
  it("uses ISO weekdays", () => {
    expect(isoWeekday("2026-11-16")).toBe(1); // Monday
    expect(isoWeekday("2026-11-22")).toBe(7); // Sunday
    expect(addDays("2026-12-31", 1)).toBe("2027-01-01");
  });
});

describe("slot generation (FR-1.2)", () => {
  const day = "2026-11-16"; // a Monday
  const availability: Availability[] = [{ id: "a", doctorId: "d", dayOfWeek: 1, startTime: "09:00", endTime: "12:00", breakStart: "10:00", breakEnd: "10:30" }];
  const before = new Date("2026-11-15T12:00:00Z");

  it("offers slots inside the working hours and outside the break", () => {
    const slots = generateSlots({ doctorId: "d", dateKey: day, durationMinutes: 30, availability, timeOff: [], appointments: [], now: before });
    expect(slots.map((s) => s.start)).toEqual([
      "2026-11-16T08:00:00.000Z", "2026-11-16T08:30:00.000Z", "2026-11-16T09:30:00.000Z", "2026-11-16T10:00:00.000Z", "2026-11-16T10:30:00.000Z",
    ]);
  });
  it("hides booked, past and time-off slots, but frees cancelled ones", () => {
    const appointments = [appt("2026-11-16T08:00:00Z", 30), appt("2026-11-16T08:30:00Z", 30, "CANCELLED")];
    const timeOff = [{ id: "o", doctorId: "d", start: "2026-11-16T10:30:00Z", end: "2026-11-16T11:00:00Z" }];
    const now = new Date("2026-11-16T09:40:00Z");
    const slots = generateSlots({ doctorId: "d", dateKey: day, durationMinutes: 30, availability, timeOff, appointments, now });
    expect(slots.map((s) => s.start)).toEqual(["2026-11-16T10:00:00.000Z"]);
  });
  it("detects overlaps like the database exclusion constraint", () => {
    const existing = [appt("2026-11-16T08:00:00Z", 30)];
    expect(conflicts({ doctorId: "d", start: "2026-11-16T08:15:00Z", end: "2026-11-16T08:45:00Z" }, existing)).toBe(true);
    expect(conflicts({ doctorId: "d", start: "2026-11-16T08:30:00Z", end: "2026-11-16T09:00:00Z" }, existing)).toBe(false); // back to back
    expect(conflicts({ doctorId: "other", start: "2026-11-16T08:00:00Z", end: "2026-11-16T08:30:00Z" }, existing)).toBe(false);
  });
});

describe("analytics definitions (FR-6.2)", () => {
  it("no-show rate = no-shows / (completed + no-shows), cancellations excluded", () => {
    const list = [
      ...Array.from({ length: 8 }, (_, i) => appt(`2026-10-0${(i % 8) + 1}T08:00:00Z`, 30, "COMPLETED")),
      appt("2026-10-05T09:00:00Z", 30, "NO_SHOW"), appt("2026-10-06T09:00:00Z", 30, "NO_SHOW"), appt("2026-10-07T09:00:00Z", 30, "CANCELLED"),
    ];
    const r = noShowRate(list, { from: "2026-10-01", to: "2026-10-31", label: "" });
    expect(r).toEqual({ rate: 0.2, noShows: 2, attendedOrMissed: 10 });
  });
  it("resolves periods", () => {
    expect(resolvePeriod("what was my no-show rate last month?", "2026-11-17")).toMatchObject({ from: "2026-10-01", to: "2026-10-31", label: "October 2026" });
    expect(resolvePeriod("in january", "2026-11-17")).toMatchObject({ from: "2026-01-01", to: "2026-01-31" });
    expect(resolvePeriod("this week", "2026-11-17")).toMatchObject({ from: "2026-11-16", to: "2026-11-22" });
    expect(resolvePeriod("anything", "2026-11-17")).toMatchObject({ from: "2026-10-19", to: "2026-11-17" });
  });
  it("revenue counts payments received, not invoices issued", () => {
    const inv = (paidAt: string | null, amount: number): Invoice => ({
      id: paidAt ?? "x", patientId: "p", patientName: "P", doctorId: "d", doctorName: "Dr", status: "PAID", lines: [], total: amount, paid: amount, currency: "TND",
      issueDate: "2026-09-30", payments: paidAt ? [{ id: "p", amount, method: "CASH", status: "SUCCEEDED", paidAt }] : [],
    });
    const r = revenueByPeriod([inv("2026-10-03T10:00:00Z", 50), inv("2026-11-02T10:00:00Z", 35), inv(null, 99)], { from: "2026-10-01", to: "2026-10-31", label: "" });
    expect(r.total).toBe(50);
  });
  it("occupancy = booked time / available time minus breaks", () => {
    const availability: Availability[] = [{ id: "a", doctorId: "d", dayOfWeek: 1, startTime: "09:00", endTime: "13:00", breakStart: "11:00", breakEnd: "12:00" }];
    const r = occupancyRate([appt("2026-11-16T08:00:00Z", 90), appt("2026-11-16T10:00:00Z", 30, "CANCELLED")], availability, [], { from: "2026-11-16", to: "2026-11-16", label: "" }, ["d"]);
    expect(r).toEqual({ rate: 0.5, bookedMinutes: 90, availableMinutes: 180 });
  });
});

describe("phone numbers for Firebase (E.164)", () => {
  it("normalises Tunisian numbers written in any usual way", () => {
    expect(toE164("+216 93 939 393")).toBe("+21693939393");
    expect(toE164("00216.93.939.393")).toBe("+21693939393");
    expect(toE164("93939393")).toBe("+21693939393");
    expect(isValidE164("+21693939393")).toBe(true);
    expect(isValidE164("+216 12")).toBe(false);
  });
});
