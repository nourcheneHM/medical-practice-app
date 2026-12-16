import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { DayTimeline } from "../components/staff/DayTimeline";
import { ThemeToggle } from "../components/ThemeToggle";
import { THEME_KEY } from "../theme";
import type { Appointment } from "../types/domain";

const appt = (id: string, from: string, to: string, doctor: string, status = "CONFIRME") => ({
  id, status, start: `2026-12-17T${from}:00+01:00`, end: `2026-12-17T${to}:00+01:00`,
  doctor: { id: doctor, firstName: "Prénom", lastName: doctor, specialty: null },
  patient: { id: `p-${id}`, firstName: "Yasmine", lastName: id, fileNumber: "P-1" },
}) as unknown as Appointment;

beforeEach(() => {
  vi.useFakeTimers({ now: Date.parse("2026-12-17T10:30:00+01:00"), toFake: ["Date"] });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  localStorage.clear();
  delete document.documentElement.dataset.theme;
});

describe("day timeline", () => {
  const items = [appt("a", "09:00", "09:30", "Amine", "TERMINE"), appt("b", "11:00", "12:00", "Salma")];

  it("places each appointment at its hour, as tall as it is long, with the current time", () => {
    const { container } = render(<DayTimeline items={items} onOpen={() => {}} />);
    const rows = [...container.querySelectorAll<HTMLElement>(".day-lane li:not(.day-now)")];
    // 56 px per hour, from 09:00: half an hour is 28 px and 11:00 is two hours down.
    expect(rows.map((r) => [r.style.top, r.style.height])).toEqual([["0px", "28px"], ["112px", "56px"]]);
    expect(container.querySelector<HTMLElement>(".day-now")!.style.top).toBe("84px");
  });

  it("gives each doctor a column and opens the appointment clicked", () => {
    const onOpen = vi.fn();
    const { container } = render(<DayTimeline items={items} byDoctor onOpen={onOpen} />);
    expect(container.querySelectorAll(".day-lane")).toHaveLength(2);
    expect(screen.getByRole("button", { name: /09:00.*Terminé/ })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: /11:00/ }));
    expect(onOpen).toHaveBeenCalledWith(items[1]);
  });

  it("widens the hour so that a short appointment stays readable", () => {
    const { container } = render(<DayTimeline items={[appt("c", "09:00", "09:10", "Amine")]} onOpen={() => {}} />);
    expect(container.querySelector<HTMLElement>(".day-lane li:not(.day-now)")!.style.height).toBe("24px");
  });
});

describe("theme", () => {
  it("switches to dark and back, and keeps the choice", () => {
    render(<ThemeToggle />);
    fireEvent.click(screen.getByRole("button", { name: "Passer en mode sombre" }));
    expect(document.documentElement.dataset.theme).toBe("dark");
    expect(localStorage.getItem(THEME_KEY)).toBe("dark");
    fireEvent.click(screen.getByRole("button", { name: "Passer en mode clair" }));
    expect(document.documentElement.dataset.theme).toBe("light");
  });
});
