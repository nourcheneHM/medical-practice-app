import { afterEach, describe, expect, it, vi } from "vitest";
import { act, render, waitFor } from "@testing-library/react";
import { CountUp, partOf } from "../components/CountUp";
import { setLanguage } from "../i18n";
import { ChartCard } from "../pages/statistics/parts";

afterEach(() => {
  setLanguage("fr");
  vi.unstubAllGlobals();
});

describe("figures that count up", () => {
  it("keeps the separators, the decimals and the unit of the language, without leading zeros", () => {
    expect(partOf("12", 0.5)).toBe("6");
    expect(partOf("25,0 %", 0.02)).toBe("0,5 %");
    expect(partOf("1\u202f234,500 TND", 0.01)).toBe("12,345 TND");
    setLanguage("en");
    expect(partOf("1,234.500 TND", 0.01)).toBe("12.345 TND");
    setLanguage("de");
    expect(partOf("1.234,500 TND", 0.0001)).toBe("0,123 TND");
  });

  it("shows the final figure at once without motion, and ends on it with motion", async () => {
    expect(render(<CountUp text="1 234" />).container.textContent).toBe("1 234");
    vi.stubGlobal("matchMedia", () => ({ matches: false }));
    // Dates and times are not quantities.
    for (const text of ["09:30", "17 déc. 2026", "-"]) expect(render(<CountUp text={text} />).container.textContent).toBe(text);
    const { container } = render(<CountUp text="97" />);
    expect(container.textContent).not.toBe("97");
    await waitFor(() => expect(container.textContent).toBe("97"), { timeout: 4000 });
  });
});

describe("charts that draw in", () => {
  it("draws on entering the screen, also when its figures arrive after an empty period", () => {
    let enter: (e: { isIntersecting: boolean }[]) => void = () => {};
    vi.stubGlobal("matchMedia", () => ({ matches: false }));
    vi.stubGlobal("IntersectionObserver", class { constructor(cb: typeof enter) { enter = cb; } observe() {} disconnect() {} });
    const card = (isEmpty: boolean) => <ChartCard title="T" isEmpty={isEmpty} chart={<i data-testid="bars" />} columns={[]} rows={[]} />;
    const view = render(card(true));
    view.rerender(card(false));
    expect(view.queryByTestId("bars")).toBeNull();
    act(() => enter([{ isIntersecting: true }]));
    expect(view.getByTestId("bars")).toBeTruthy();
  });
});
