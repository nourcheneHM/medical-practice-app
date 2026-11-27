import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { useState } from "react";
import { MemoryRouter, Route, Routes, useLocation } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { MyAppointments } from "../pages/patient/MyAppointments";
import { PatientHome } from "../pages/patient/PatientHome";
import { MyInvoice } from "../pages/patient/MyInvoices";
import { Agenda } from "../pages/staff/Agenda";
import { listPatientUpcoming } from "../services/api/scheduling";
import { setSession } from "../services/session";
import { agendaHours } from "../utils/agenda";
import { addDays, toInstantParam, todayKey } from "../utils/format";
import type { Appointment, PatientInvoice, Role, User } from "../types/domain";

const DAY = 24 * 3_600_000;
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } });
const user = (role: Role): User => ({
  id: "u1", email: "a@b.tn", firstName: "Amine", lastName: "Gharbi", role, phone: "+21620123456", phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
});
const login = (role: Role) => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + 3_600_000).toISOString(), user: user(role) });
const appt = (id: string, start: string, minutes = 30): Appointment => ({
  id, start, end: new Date(Date.parse(start) + minutes * 60_000).toISOString(), status: "CONFIRME",
  doctor: { id: "d1", firstName: "Salma", lastName: "Ben Ali", specialty: null },
  patient: { id: "p1", fileNumber: "P-1", firstName: "Amine", lastName: "Gharbi" },
});

/** GET /appointments as the backend answers it: overlap of [from, to), 400 above 62 days. */
function appointmentsBackend(list: Appointment[]) {
  return vi.fn(async (url: string, _init?: RequestInit) => {
    const u = new URL(url);
    if (u.pathname.endsWith("/users/me")) return json(user("DOCTOR"));
    if (u.pathname.endsWith("/patients/me/invoices")) return json([]);
    const from = Date.parse(u.searchParams.get("from")!), to = Date.parse(u.searchParams.get("to")!);
    if (!(to - from <= 62 * DAY)) return json({ status: 400, code: "VALIDATION_FAILED" }, 400);
    return json(list.filter((a) => Date.parse(a.start) < to && Date.parse(a.end) > from));
  });
}

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.doUnmock("firebase/app");
  vi.doUnmock("firebase/auth");
  vi.unstubAllEnvs();
  vi.resetModules();
});

describe("phone verification: reCAPTCHA released once, resend (G-08)", () => {
  /** Same rules as the Firebase SDK: clear() throws when already cleared; one widget per element. */
  function firebaseDouble(options: { failSend?: boolean; hold?: Promise<void> } = {}) {
    const verifiers: { container: HTMLElement; cleared: number }[] = [];
    class RecaptchaVerifier {
      record: { container: HTMLElement; cleared: number };
      constructor(_auth: unknown, container: HTMLElement) {
        if (verifiers.some((v) => v.container === container)) throw Object.assign(new Error("already rendered"), { code: "auth/internal-error" });
        this.record = { container, cleared: 0 };
        verifiers.push(this.record);
      }
      clear() {
        if (this.record.cleared++) throw Object.assign(new Error("destroyed"), { code: "auth/internal-error" });
      }
    }
    vi.doMock("firebase/app", () => ({ getApps: () => [], initializeApp: () => ({}) }));
    vi.doMock("firebase/auth", () => ({
      getAuth: () => ({}), RecaptchaVerifier, signOut: async () => undefined,
      signInWithPhoneNumber: async () => {
        await options.hold;
        if (options.failSend) throw Object.assign(new Error(), { code: "auth/too-many-requests" });
        return {
          confirm: async (code: string) => {
            if (code !== "123456") throw Object.assign(new Error(), { code: "auth/invalid-verification-code" });
            return { user: { getIdToken: async () => "id-token" } };
          },
        };
      },
    }));
    return verifiers;
  }
  async function mount() {
    for (const k of ["API_KEY", "AUTH_DOMAIN", "PROJECT_ID", "APP_ID"]) vi.stubEnv(`VITE_FIREBASE_${k}`, "x");
    vi.resetModules();
    const { PhoneVerification } = await import("../components/PhoneVerification");
    function Host() {
      const [done, setDone] = useState(false);
      return <div>{done ? "VERIFIED" : <PhoneVerification phone="+21620123456" onVerified={() => setDone(true)} />}</div>;
    }
    return render(<Host />);
  }
  const ask = () => fireEvent.click(screen.getByText(/Recevoir un code/));

  it("a wrong code keeps the attempt; the right one succeeds, and leaving the form does not crash", async () => {
    const verifiers = firebaseDouble();
    const fetchMock = vi.fn(async (_url: string, _init?: RequestInit) => json({ phone: "+21620123456", phoneVerified: true }));
    vi.stubGlobal("fetch", fetchMock);
    await mount();
    ask();
    const input = await screen.findByLabelText(/Code reçu/);
    fireEvent.change(input, { target: { value: "000000" } });
    fireEvent.click(screen.getByText(/Vérifier/));
    await screen.findByText("Le code est incorrect.");
    fireEvent.change(input, { target: { value: "123456" } });
    fireEvent.click(screen.getByText(/Vérifier/));
    await screen.findByText("VERIFIED");
    expect(JSON.parse(String(fetchMock.mock.calls[0][1]!.body))).toEqual({ idToken: "id-token" });
    expect(verifiers.map((v) => v.cleared)).toEqual([1]);
  });

  it("resend releases the first attempt once and renders the second in another element", async () => {
    const verifiers = firebaseDouble();
    const view = await mount();
    ask();
    fireEvent.click(await screen.findByText("Renvoyer un code"));
    await waitFor(() => expect(verifiers).toHaveLength(2));
    await screen.findByLabelText(/Code reçu/);
    expect(verifiers.map((v) => v.cleared)).toEqual([1, 0]);
    expect(verifiers[0].container.isConnected).toBe(false);
    view.unmount();
    expect(verifiers.map((v) => v.cleared)).toEqual([1, 1]);
  });

  it("a failed send shows the message and can be tried again", async () => {
    const verifiers = firebaseDouble({ failSend: true });
    await mount();
    ask();
    await screen.findByText(/Trop de tentatives/);
    ask();
    await waitFor(() => expect(verifiers.map((v) => v.cleared)).toEqual([1, 1]));
  });

  it("leaving the screen while the code is being sent releases the verifier", async () => {
    let go!: () => void;
    const verifiers = firebaseDouble({ hold: new Promise<void>((r) => { go = r; }) });
    const view = await mount();
    ask();
    await waitFor(() => expect(verifiers).toHaveLength(1));
    view.unmount();
    go();
    await waitFor(() => expect(verifiers[0].cleared).toBe(1));
  });
});

describe("patient appointments: all upcoming ones are visible, up to 365 days (G-18)", () => {
  beforeEach(() => login("PATIENT"));
  const at = (days: number, time: string) => new Date(toInstantParam(addDays(todayKey(), days), time)).toISOString();

  it("covers day 0 to day 365 without gap, ≤ 62 days per call, and keeps an appointment on a boundary once", async () => {
    const list = [0, 61, 123, 185, 247, 309].map((d) => appt(`d${d}`, at(d, "23:45")));
    const last = appt("d365", at(365, "23:30"), 20);
    const fetchMock = appointmentsBackend([...list, appt("d62", at(62, "00:30")), last, appt("d366", at(366, "00:00"))]);
    vi.stubGlobal("fetch", fetchMock);
    expect((await listPatientUpcoming(todayKey())).sort((a, b) => a.start.localeCompare(b.start)).map((a) => a.id)).toEqual(["d0", "d61", "d62", "d123", "d185", "d247", "d309", "d365"]);
    const ranges = fetchMock.mock.calls.map(([u]) => new URL(u).searchParams).map((q) => [Date.parse(q.get("from")!), Date.parse(q.get("to")!)]);
    expect(ranges).toHaveLength(6);
    for (let i = 1; i < 6; i++) expect(ranges[i][0]).toBe(ranges[i - 1][1]);
    expect(ranges[5][1] - ranges[0][0]).toBe(366 * DAY);
  });

  it("sends the six calls one after the other", async () => {
    let open = 0, most = 0, calls = 0;
    vi.stubGlobal("fetch", vi.fn(async () => {
      calls++;
      most = Math.max(most, ++open);
      await new Promise((r) => setTimeout(r, 2));
      open--;
      return json([]);
    }));
    await listPatientUpcoming(todayKey());
    expect([calls, most]).toEqual([6, 1]);
  });

  const pending = () => json({ status: 409, code: "PATIENT_PROFILE_PENDING" }, 409);
  it("stops at the first 409 PATIENT_PROFILE_PENDING: no other call is sent", async () => {
    const fetchMock = vi.fn(async () => pending());
    vi.stubGlobal("fetch", fetchMock);
    await expect(listPatientUpcoming(todayKey())).rejects.toMatchObject({ status: 409, code: "PATIENT_PROFILE_PENDING" });
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it("stops at a later error instead of showing an incomplete list", async () => {
    let calls = 0;
    vi.stubGlobal("fetch", vi.fn(async () => (++calls === 3 ? json({ status: 500, code: "INTERNAL_ERROR" }, 500) : json([]))));
    await expect(listPatientUpcoming(todayKey())).rejects.toMatchObject({ code: "INTERNAL_ERROR" });
    expect(calls).toBe(3);
  });

  it("MyAppointments shows the pending-profile message; only its two lists are asked, once each", async () => {
    const fetchMock = vi.fn(async () => pending());
    vi.stubGlobal("fetch", fetchMock);
    render(<MemoryRouter><ToastProvider><MyAppointments /></ToastProvider></MemoryRouter>);
    expect((await screen.findAllByText(/en cours de vérification par le cabinet/)).length).toBeGreaterThan(0);
    await new Promise((r) => setTimeout(r, 30));
    expect(fetchMock).toHaveBeenCalledTimes(2); // "upcoming" (stopped at its first call) and "recent"
  });

  it("MyAppointments lists an appointment created by the staff 300 days ahead, which the patient can cancel", async () => {
    const base = appointmentsBackend([appt("d300", at(300, "10:00"))]);
    const patched: string[] = [];
    vi.stubGlobal("fetch", vi.fn(async (url: string, init?: RequestInit) => {
      if (init?.method !== "PATCH") return base(url, init);
      patched.push(`${new URL(url).pathname} ${String(init.body)}`);
      return json({});
    }));
    render(<MemoryRouter><ToastProvider><MyAppointments /></ToastProvider></MemoryRouter>);
    expect(await screen.findAllByTestId("upcoming-appointment")).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: "Annuler" }));
    fireEvent.click(screen.getByTestId("confirm-action"));
    await waitFor(() => expect(patched).toEqual(['/api/v1/appointments/d300/status {"status":"ANNULE"}']));
  });

  it("MyAppointments lists an appointment 75 days ahead with its cancel button", async () => {
    vi.stubGlobal("fetch", appointmentsBackend([appt("d75", at(75, "10:00"))]));
    render(<MemoryRouter><ToastProvider><MyAppointments /></ToastProvider></MemoryRouter>);
    expect(await screen.findAllByTestId("upcoming-appointment")).toHaveLength(1);
    expect(screen.getByRole("button", { name: "Annuler" })).toBeTruthy();
  });

  it("PatientHome shows an appointment 300 days ahead as the next one", async () => {
    vi.stubGlobal("fetch", appointmentsBackend([appt("d300", at(300, "10:00"))]));
    render(<MemoryRouter><AuthProvider><PatientHome /></AuthProvider></MemoryRouter>);
    await screen.findByText("Dr Salma Ben Ali");
    expect(screen.queryByText(/Aucun rendez-vous à venir/)).toBeNull();
  });
});

describe("Stripe return: retry after a cancellation, polling after success only (G-29)", () => {
  const invoice = (over: Partial<PatientInvoice> = {}): PatientInvoice => ({
    id: "i1", number: "F-2026-000001", status: "ISSUED", paymentState: "UNPAID", serviceDate: "2026-11-01", issuedAt: "2026-11-01T08:00:00Z", doctorName: "S",
    currency: "TND", total: "50.000", paidTotal: "0.000", balance: "50.000", lines: [], payments: [], onlinePaymentAvailable: true,
    onlinePaymentUnavailableReason: null, paymentInProgress: true, cancelledAt: null, ...over,
  });
  const PAID: Partial<PatientInvoice> = { status: "PAID", paymentState: "PAID", paidTotal: "50.000", balance: "0.000", paymentInProgress: false, onlinePaymentAvailable: false };
  let current: PatientInvoice;
  let gets: number;
  let posts: number;
  beforeEach(() => {
    login("PATIENT");
    current = invoice();
    gets = posts = 0;
    vi.useFakeTimers();
    vi.stubGlobal("fetch", vi.fn(async (_url: string, init?: RequestInit) => {
      if (init?.method === "POST") {
        posts++;
        return json({ status: 503, code: "PAYMENT_PROVIDER_UNAVAILABLE" }, 503);
      }
      gets++;
      return json(current);
    }));
  });
  const tick = (ms: number) => act(async () => { await vi.advanceTimersByTimeAsync(ms); });
  function Where() {
    return <i data-testid="search">{useLocation().search}</i>;
  }
  async function open(search: string) {
    render(<MemoryRouter initialEntries={[`/patient/invoices/i1${search}`]}><ToastProvider><Where /><Routes><Route path="/patient/invoices/:id" element={<MyInvoice />} /></Routes></ToastProvider></MemoryRouter>);
    await tick(50);
  }

  it.each(["?checkout=cancel", ""])("with an abandoned attempt (%s) the patient can resume at once and nothing is polled", async (search) => {
    await open(search);
    const button = screen.getByRole("button", { name: /Reprendre le paiement en ligne/ });
    expect(screen.queryByText(/cours de vérification/)).toBeNull();
    await tick(30_000);
    expect(gets).toBe(1);
    fireEvent.click(button);
    await tick(50);
    expect(posts).toBe(1);
  });

  it("after success it polls, hides the button, and stops when the webhook has credited", async () => {
    await open("?checkout=success");
    expect(screen.getByText(/cours de vérification/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: /paiement en ligne|Payer en ligne/ })).toBeNull();
    await tick(3100);
    expect(gets).toBe(2);
    current = invoice(PAID);
    await tick(3100);
    expect(screen.getByText("Paiement reçu. Merci !")).toBeTruthy();
    expect(screen.getByTestId("search").textContent).toBe("");
    const before = gets;
    await tick(30_000);
    expect(gets).toBe(before);
  });

  it("already credited on return: confirms without polling", async () => {
    current = invoice(PAID);
    await open("?checkout=success");
    expect(screen.getByText("Paiement reçu. Merci !")).toBeTruthy();
    await tick(30_000);
    expect(gets).toBe(1);
  });

  it("polling is limited, then a manual refresh is offered", async () => {
    await open("?checkout=success");
    for (let i = 0; i < 40; i++) await tick(3100);
    expect(gets).toBe(21);
    expect(screen.queryByRole("button", { name: /Payer|Reprendre/ })).toBeNull();
    current = invoice(PAID);
    fireEvent.click(screen.getByRole("button", { name: "Actualiser" }));
    await tick(50);
    expect(screen.getByText("Paiement reçu. Merci !")).toBeTruthy();
  });

  it("a payment under review stops the verification and is not announced as received", async () => {
    current = invoice({ onlinePaymentAvailable: false, onlinePaymentUnavailableReason: "PAYMENT_UNDER_REVIEW", paymentInProgress: false });
    await open("?checkout=success");
    expect(screen.getByText(/cours de vérification par le cabinet/)).toBeTruthy();
    expect(screen.queryByText(/Paiement reçu/)).toBeNull();
    await tick(30_000);
    expect(gets).toBe(1);
  });

  it("coming back with the browser (page cache) frees the button", async () => {
    let answer!: (r: Response) => void;
    const base = globalThis.fetch;
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => (init?.method === "POST" ? new Promise<Response>((r) => { answer = r; }) : base(url, init))));
    await open("");
    fireEvent.click(screen.getByRole("button", { name: /Reprendre/ }));
    await tick(10);
    expect((screen.getByRole("button", { name: /Reprendre/ }) as HTMLButtonElement).disabled).toBe(true);
    await act(async () => { window.dispatchEvent(Object.assign(new Event("pageshow"), { persisted: true })); });
    await tick(50);
    expect((screen.getByRole("button", { name: /Reprendre/ }) as HTMLButtonElement).disabled).toBe(false);
    answer(json({ status: 503, code: "PAYMENT_PROVIDER_UNAVAILABLE" }, 503));
    await tick(50);
  });
});

describe("agenda hours (G-19)", () => {
  const hours = (...ranges: [string, string][]) => {
    const h = agendaHours(ranges.map(([start, end]) => ({ start, end })));
    return `${h.slotMinTime.slice(0, 5)}-${h.slotMaxTime.slice(0, 5)}`;
  };
  it("is 07:00–20:00 by default and widens to whole hours, in Tunis time", () => {
    expect(hours()).toBe("07:00-20:00");
    expect(hours(["2026-11-25T09:00:00+01:00", "2026-11-25T09:30:00+01:00"])).toBe("07:00-20:00");
    expect(hours(["2026-11-25T04:45:00Z", "2026-11-25T05:15:00Z"])).toBe("05:00-20:00"); // 05:45 in Tunis
    expect(hours(["2026-11-25T20:30:00+01:00", "2026-11-25T21:00:00+01:00"])).toBe("07:00-21:00");
    expect(hours(["2026-11-25T21:30:00+01:00", "2026-11-25T22:10:00+01:00"])).toBe("07:00-23:00");
  });
  it("handles midnight", () => {
    expect(hours(["2026-11-25T23:30:00+01:00", "2026-11-26T00:00:00+01:00"])).toBe("07:00-24:00");
    expect(hours(["2026-11-25T23:45:00+01:00", "2026-11-26T00:15:00+01:00"])).toBe("00:00-24:00");
    expect(hours(["2026-11-25T00:00:00+01:00", "2026-11-25T00:30:00+01:00"])).toBe("00:00-20:00");
  });

  it.each(["semaine", "jour"])("the %s view displays appointments at 05:30 and 21:30", async (view) => {
    login("DOCTOR");
    const today = todayKey();
    vi.stubGlobal("fetch", appointmentsBackend([appt("early", toInstantParam(today, "05:30")), appt("late", toInstantParam(today, "21:30"))]));
    const { container } = render(<MemoryRouter><AuthProvider><ToastProvider><Agenda /></ToastProvider></AuthProvider></MemoryRouter>);
    await waitFor(() => expect(container.querySelectorAll(".fc-timegrid-event").length).toBeGreaterThan(0));
    if (view === "jour") fireEvent.click(screen.getByRole("button", { name: "Jour" }));
    await waitFor(() => expect(container.querySelectorAll(".fc-timegrid-event")).toHaveLength(2));
    expect(container.querySelector('[data-time="05:00:00"]')).not.toBeNull();
    expect(container.querySelector('[data-time="21:45:00"]')).not.toBeNull();
  });
});
