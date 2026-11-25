import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { ToastProvider } from "../contexts/ToastContext";
import { MyAppointments } from "../pages/patient/MyAppointments";
import { Pager } from "../components/ui";
import { setSession } from "../services/session";
import type { Appointment, User } from "../types/domain";

const patient: User = {
  id: "u1", email: "a@b.tn", firstName: "Amine", lastName: "Gharbi", role: "PATIENT", phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const HOUR = 3_600_000;
const appt = (id: string, startsIn: number): Appointment => ({
  id, start: new Date(Date.now() + startsIn).toISOString(), end: new Date(Date.now() + startsIn + HOUR / 2).toISOString(), status: "CONFIRME",
  doctor: { id: "d1", firstName: "Salma", lastName: "Ben Ali", specialty: "Médecine générale" },
});
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));

function mountAppointments(list: Appointment[], onPatch: () => Promise<Response>) {
  const fetchMock = vi.fn((url: string, init?: RequestInit) => {
    if (init?.method === "PATCH") return onPatch();
    // The "upcoming" windows (up to 365 days ahead) get the list; the "recent" window ends today and gets nothing.
    const to = Date.parse(new URL(url).searchParams.get("to")!);
    return json(to > Date.now() + 10 * 24 * HOUR ? list : []);
  });
  vi.stubGlobal("fetch", fetchMock);
  render(<MemoryRouter><ToastProvider><MyAppointments /></ToastProvider></MemoryRouter>);
  return fetchMock;
}

beforeEach(() => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: patient }));
afterEach(() => vi.unstubAllGlobals());

describe("patient appointments (G-18)", () => {
  it("shows Annuler at 25 h and at exactly 24 h, hides it at 23 h 59; no reschedule action", async () => {
    mountAppointments([appt("a25", 25 * HOUR), appt("a24", 24 * HOUR + 30_000), appt("a23", 24 * HOUR - 60_000)], () => json({}));
    const rows = await screen.findAllByTestId("upcoming-appointment");
    expect(rows).toHaveLength(3);
    expect(screen.getAllByRole("button", { name: "Annuler" })).toHaveLength(2);
    expect(screen.queryByRole("button", { name: /déplacer|reporter/i })).toBeNull();
    // Sorted by start: the 23 h 59 one is first, without the button and with the call-the-practice text.
    expect(rows[0].querySelector("button")).toBeNull();
    expect(rows[0].textContent).toContain("appelez le cabinet");
  });

  it("asks for confirmation, sends PATCH status ANNULE once, and shows the 409 CANCELLATION_TOO_LATE message", async () => {
    const patch = vi.fn(() => json({ status: 409, code: "CANCELLATION_TOO_LATE", cancellableUntil: "2026-12-09T08:00:00Z" }, 409));
    const fetchMock = mountAppointments([appt("a1", 72 * HOUR)], patch);
    await userEvent.click(await screen.findByRole("button", { name: "Annuler" }));
    expect(screen.getByRole("dialog", { name: "Annuler ce rendez-vous ?" })).toBeTruthy();
    expect(patch).not.toHaveBeenCalled();
    await userEvent.click(screen.getByTestId("confirm-action"));
    await waitFor(() => expect(patch).toHaveBeenCalledTimes(1));
    const call = fetchMock.mock.calls.find(([, init]) => init?.method === "PATCH")!;
    expect(call[0]).toMatch(/\/api\/v1\/appointments\/a1\/status$/);
    expect(JSON.parse(String(call[1]!.body))).toEqual({ status: "ANNULE" });
    expect(await screen.findByText(/L'annulation en ligne n'est plus possible \(limite : 9 déc\. 2026 à 09:00\)/)).toBeTruthy();
  });

  it("shows a clear message on 409 INVALID_STATUS_TRANSITION", async () => {
    mountAppointments([appt("a1", 72 * HOUR)], () => json({ status: 409, code: "INVALID_STATUS_TRANSITION" }, 409));
    await userEvent.click(await screen.findByRole("button", { name: "Annuler" }));
    await userEvent.click(screen.getByTestId("confirm-action"));
    expect(await screen.findByText("Ce rendez-vous a déjà été modifié.")).toBeTruthy();
  });
});

describe("pagination (G-40)", () => {
  it("computes the page count of an audit page (no totalPages) and moves to the next page", async () => {
    const onPage = vi.fn();
    render(<Pager page={0} size={20} totalElements={25} onPage={onPage} />);
    expect(screen.getByText(/page 1 sur 2/)).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Page suivante" }));
    expect(onPage).toHaveBeenCalledWith(1);
    expect((screen.getByRole("button", { name: "Page précédente" }) as HTMLButtonElement).disabled).toBe(true);
  });
  it("shows nothing for a single page", () => {
    const { container } = render(<Pager page={0} size={20} totalElements={5} totalPages={1} onPage={() => undefined} />);
    expect(container.textContent).toBe("");
  });
});
