import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { AppLayout } from "../layouts/AppLayout";
import { Dashboard } from "../pages/staff/Dashboard";
import { PatientStatisticsPage, StaffStatisticsPage } from "../pages/statistics/StatisticsPage";
import { fmtMonth, fmtRate, monthsBetween } from "../pages/statistics/parts";
import { setSession } from "../services/session";
import type {
  AdminStatistics, DoctorStatistics, PatientStatistics, SecretaryStatistics,
} from "../services/api/statistics";
import type { User } from "../types/domain";
import { config } from "../config";

const HOUR = 3_600_000;
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
const user = (role: User["role"]): User => ({
  id: `user-${role.toLowerCase()}-id`, email: `${role.toLowerCase()}@test.local`, firstName: "Prénom", lastName: "Nom", role, phone: null, phoneVerified: false,
  emailVerified: true, enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
});

const period = { from: "2026-09-01", to: "2026-11-30", months: 3 };
const doctorId = "d0c70000-0000-0000-0000-000000000001";

const adminStats: AdminStatistics = {
  period,
  doctors: [{ doctorId, displayName: "Dr Sami Ben Ali", specialty: "Médecine générale", enabled: true }],
  appointmentsByStatus: [
    { month: "2026-10-01", status: "TERMINE", appointments: 6 },
    { month: "2026-10-01", status: "ABSENT", appointments: 2 },
    { month: "2026-11-01", status: "ANNULE", appointments: 2 },
  ],
  outcomes: [{ month: "2026-10-01", doctorId, booked: 10, completed: 6, noShow: 2, cancelled: 2, noShowRate: 0.25, cancellationRate: 0.2 }],
  leadTimes: [{ month: "2026-10-01", doctorId, appointments: 10, medianLeadHours: 48, p90LeadHours: 120.5 }],
  workload: [{ week: "2026-10-05", doctorId, bookedMinutes: 300, workingMinutes: 1200, utilisationRate: 0.25 }],
  reschedules: [{ month: "2026-10-01", doctorId, reschedules: 3, doctorChanges: 1 }],
  patients: [{ month: "2026-10-01", newFiles: 7, withOnlineAccount: 4, inactive: 0 }],
  ageBands: [
    { bandOrder: 1, ageBand: "0-17", patients: null, suppressed: true },
    { bandOrder: 2, ageBand: "18-29", patients: 12, suppressed: false },
    { bandOrder: 3, ageBand: "30-44", patients: 25, suppressed: false },
    { bandOrder: 4, ageBand: "45-59", patients: 9, suppressed: false },
    { bandOrder: 5, ageBand: "60-74", patients: 6, suppressed: false },
    { bandOrder: 6, ageBand: "75+", patients: null, suppressed: true },
  ],
  notifications: [{ month: "2026-10-01", type: "APPOINTMENT_BOOKED", status: "SENT", notifications: 9, deliveryAttempts: 9 }],
  medicalActivity: [{ month: "2026-10-01", doctorId, consultationsFinalized: 5, consultationDrafts: 1, prescriptionsIssued: 4, prescriptionsCancelled: 0, documentsUploaded: 2 }],
  invoicing: [
    { month: "2026-10-01", doctorId, invoicesIssued: 2, invoicesCancelled: 0, invoicedTnd: "1000.250", paidTnd: "800.000", outstandingTnd: "200.250", cancelledTnd: "0.000" },
    { month: "2026-11-01", doctorId, invoicesIssued: 1, invoicesCancelled: 0, invoicedTnd: "234.250", paidTnd: "0.000", outstandingTnd: "234.250", cancelledTnd: "0.000" },
  ],
  payments: [{ month: "2026-10-01", method: "CASH", payments: 2, collectedTnd: "800.000", correctedPayments: 0, correctedTnd: "0.000" }],
  receivables: [
    { bucketOrder: 1, bucket: "0-30", invoices: 1, outstandingTnd: "234.250" },
    { bucketOrder: 2, bucket: "31-60", invoices: 1, outstandingTnd: "200.250" },
    { bucketOrder: 3, bucket: "61-90", invoices: 0, outstandingTnd: "0.000" },
    { bucketOrder: 4, bucket: "91+", invoices: 0, outstandingTnd: "0.000" },
  ],
  onlinePayments: [{ month: "2026-10-01", payments: 1, amountTnd: "45.500", providerAmountUsd: "45.50", checkoutAttempts: 2, attemptsCompleted: 1, attemptsExpired: 1, attemptsFailed: 0, attemptsOpen: 0 }],
};

const doctorStats: DoctorStatistics = {
  period,
  appointmentsByStatus: [{ month: "2026-10-01", status: "TERMINE", appointments: 6 }, { month: "2026-10-01", status: "ABSENT", appointments: 2 }],
  outcomes: [{ month: "2026-10-01", booked: 8, completed: 6, noShow: 2, cancelled: 0, noShowRate: 0.25, cancellationRate: 0 }],
  leadTimes: [{ month: "2026-10-01", appointments: 8, medianLeadHours: 48, p90LeadHours: 96 }],
  workload: [{ week: "2026-10-05", bookedMinutes: 240, workingMinutes: 960, utilisationRate: 0.25 }],
  clinicalActivity: [{ month: "2026-10-01", consultationsFinalized: 5, consultationDrafts: 1, prescriptionsIssued: 3, prescriptionsCancelled: 1 }],
};

const secretaryStats: SecretaryStatistics = {
  period,
  appointmentsByStatus: [{ month: "2026-11-01", status: "CONFIRME", appointments: 4 }],
  outcomes: [{ month: "2026-11-01", booked: 4, completed: 0, noShow: 0, cancelled: 1, noShowRate: null, cancellationRate: 0.25 }],
  leadTimes: [{ month: "2026-11-01", appointments: 4, medianLeadHours: 24, p90LeadHours: 72 }],
  reschedules: [{ month: "2026-11-01", reschedules: 2, doctorChanges: 1 }],
  patients: [{ month: "2026-11-01", newFiles: 3, withOnlineAccount: 1, inactive: 0 }],
  notifications: [{ month: "2026-11-01", type: "APPOINTMENT_REMINDER", status: "FAILED", notifications: 2, deliveryAttempts: 6 }],
};

const patientStats: PatientStatistics = {
  nextAppointment: { start: "2026-12-05T09:00:00Z", end: "2026-12-05T09:30:00Z", status: "CONFIRME", doctorName: "Dr Sami Ben Ali" },
  upcomingAppointments: 2,
  totalAppointments: 5,
  appointmentsByYear: [{ year: 2025, status: "TERMINE", appointments: 1 }, { year: 2026, status: "TERMINE", appointments: 1 }, { year: 2026, status: "CONFIRME", appointments: 2 }],
  completedVisits: 2,
  invoices: { invoices: 1, cancelled: 0, invoicedTnd: "120.500", paidTnd: "20.250", outstandingTnd: "100.250" },
  documents: 3,
};

const empty = { appointmentsByStatus: [], outcomes: [], leadTimes: [], workload: [], clinicalActivity: [] };

// Recharts' ResponsiveContainer observes its size; jsdom has no ResizeObserver (and no layout, so charts stay empty).
class NoResize { observe() {} unobserve() {} disconnect() {} }

let calls: string[];
/** Every request is recorded; /users/me answers the session user, statistics answer `stats()`. */
function serve(role: User["role"], stats: () => Promise<Response>) {
  calls = [];
  vi.stubGlobal("fetch", vi.fn((url: string) => {
    calls.push(String(url));
    return String(url).includes("statistics") ? stats() : json(user(role));
  }));
}
const statCalls = () => calls.filter((u) => u.includes("statistics"));

function mount(role: User["role"], stats: () => Promise<Response>) {
  setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: user(role) });
  serve(role, stats);
  return render(
    <MemoryRouter>
      <AuthProvider><ToastProvider>{role === "PATIENT" ? <PatientStatisticsPage /> : <StaffStatisticsPage />}</ToastProvider></AuthProvider>
    </MemoryRouter>,
  );
}

const savedMetabase = config.metabaseUrl;
beforeEach(() => {
  vi.stubGlobal("ResizeObserver", NoResize);
  vi.spyOn(console, "warn").mockImplementation(() => {});
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  (config as { metabaseUrl: string }).metabaseUrl = savedMetabase;
});

describe("OBS-25: each role calls its own endpoint, scoped by the token only", () => {
  it.each([
    ["ADMIN", "/api/v1/statistics/admin?months=12", adminStats],
    ["DOCTOR", "/api/v1/statistics/doctor?months=12", doctorStats],
    ["SECRETARY", "/api/v1/statistics/secretary?months=12", secretaryStats],
    ["PATIENT", "/api/v1/patients/me/statistics", patientStats],
  ] as [User["role"], string, unknown][])("%s → %s, with no identifier or role in the request", async (role, path, body) => {
    mount(role, () => json(body));
    await screen.findByRole("heading", { level: 2, name: /^(Rendez-vous|Mes rendez-vous)$/ });
    expect(statCalls()).toHaveLength(1);
    const url = new URL(statCalls()[0]);
    expect(`${url.pathname}${url.search}`).toBe(path);
    expect([...url.searchParams.keys()].every((k) => k === "months")).toBe(true);
    expect(statCalls()[0]).not.toContain(user(role).id);
    expect(statCalls()[0]).not.toMatch(/role|doctorId|userId|patientId/i);
  });
});

describe("OBS-25: period selection", () => {
  it("offers 3, 6, 12 and 24 months only (backend limit 1–24) and reloads with the chosen value", async () => {
    mount("DOCTOR", () => json(doctorStats));
    const select = await screen.findByLabelText("Période");
    expect(within(select).getAllByRole("option").map((o) => (o as HTMLOptionElement).value)).toEqual(["3", "6", "12", "24"]);
    expect((select as HTMLSelectElement).value).toBe("12");
    await userEvent.selectOptions(select, "24");
    await waitFor(() => expect(statCalls()).toHaveLength(2));
    expect(new URL(statCalls()[1]).searchParams.get("months")).toBe("24");
    await userEvent.selectOptions(select, "3");
    await waitFor(() => expect(new URL(statCalls()[2]).searchParams.get("months")).toBe("3"));
  });

  it("the patient page has no period and sends no parameter", async () => {
    mount("PATIENT", () => json(patientStats));
    await screen.findByText("Rendez-vous à venir");
    expect(screen.queryByLabelText("Période")).toBeNull();
    expect(new URL(statCalls()[0]).search).toBe("");
  });
});

describe("OBS-25: ADMIN page", () => {
  it("shows exact amounts with fmtTnd (summed in millimes, never rounded)", async () => {
    mount("ADMIN", () => json(adminStats));
    expect(await screen.findByText("1 234,500 TND")).toBeTruthy(); // 1000.250 + 234.250
    expect(screen.getByText("800,000 TND", { selector: ".stat-value" })).toBeTruthy();
    expect(screen.getByText("434,500 TND", { selector: ".stat-value" })).toBeTruthy(); // receivables 234.250 + 200.250
    expect(screen.getByText("45,500 TND", { selector: ".stat-value" })).toBeTruthy();
    expect(screen.getAllByText("45,50 USD").length).toBeGreaterThan(0);
    const money = screen.getByRole("table", { name: "Facturé et encaissé par mois" });
    expect(within(money).getByText("1 000,250 TND")).toBeTruthy();
  });

  it("suppressed age bands (k = 5) are shown as hidden, never as 0", async () => {
    mount("ADMIN", () => json(adminStats));
    const table = await screen.findByRole("table", { name: "Patients par tranche d'âge" });
    const rows = within(table).getAllByRole("row").slice(1).map((r) => within(r).getAllByRole("cell").map((c) => c.textContent));
    expect(rows).toEqual([
      ["0-17", "Masqué (moins de 5)"], ["18-29", "12"], ["30-44", "25"], ["45-59", "9"], ["60-74", "6"], ["75+", "Masqué (moins de 5)"],
    ]);
    expect(screen.getByText(/Masqué \(moins de 5 patients, règle k = 5\) : 0-17, 75\+\./)).toBeTruthy();
    expect(rows.some(([, n]) => n === "0")).toBe(false);
  });

  it("per-doctor rates are recomputed from the counts; doctors are named, patients never", async () => {
    mount("ADMIN", () => json(adminStats));
    // Two tables are named « Par médecin »: appointments (first) and medical activity (counts only).
    const [appointments, medical] = await screen.findAllByRole("table", { name: "Par médecin" });
    expect(within(appointments).getAllByRole("cell").map((c) => c.textContent))
      .toEqual(["Dr Sami Ben Ali", "10", "6", "2", "2", fmtRate(0.25), fmtRate(0.2), "3", fmtRate(0.25)]);
    expect(within(medical).getAllByRole("cell").map((c) => c.textContent)).toEqual(["Dr Sami Ben Ali", "5", "1", "4", "0", "2"]);
    expect(document.body.textContent).not.toMatch(/fileNumber|@test\.local/);
  });

  it("« Ouvrir Metabase » appears for the admin only when configured, and opens in a new tab", async () => {
    (config as { metabaseUrl: string }).metabaseUrl = "http://localhost:3000";
    const { unmount } = mount("ADMIN", () => json(adminStats));
    const link = await screen.findByRole("link", { name: /Ouvrir Metabase/ });
    expect(link.getAttribute("href")).toBe("http://localhost:3000");
    expect(link.getAttribute("target")).toBe("_blank");
    unmount();
    (config as { metabaseUrl: string }).metabaseUrl = "";
    mount("ADMIN", () => json(adminStats));
    await screen.findByText("1 234,500 TND");
    expect(screen.queryByRole("link", { name: /Metabase/ })).toBeNull();
  });
});

describe("OBS-25: DOCTOR and SECRETARY pages", () => {
  it("the doctor sees their own figures, with no amounts and no Metabase link", async () => {
    (config as { metabaseUrl: string }).metabaseUrl = "http://localhost:3000";
    mount("DOCTOR", () => json(doctorStats));
    expect(await screen.findByRole("heading", { level: 1, name: "Mes statistiques" })).toBeTruthy();
    expect(screen.getByText("Taux d'occupation", { selector: ".stat-label" })).toBeTruthy();
    expect(screen.getByRole("table", { name: "Consultations et ordonnances par mois" })).toBeTruthy();
    expect(document.body.textContent).not.toMatch(/TND|USD|Facturé|Encaissé/);
    expect(screen.queryByRole("link", { name: /Metabase/ })).toBeNull();
  });

  it("the secretary sees practice-wide operations without finances, medical activity or age bands", async () => {
    (config as { metabaseUrl: string }).metabaseUrl = "http://localhost:3000";
    mount("SECRETARY", () => json(secretaryStats));
    expect(await screen.findByRole("heading", { level: 2, name: "E-mails" })).toBeTruthy();
    expect(screen.getByText("Reports", { selector: ".stat-label" })).toBeTruthy();
    expect(screen.getByText("En échec", { selector: ".stat-label" }).parentElement!.textContent).toContain("2");
    expect(screen.getAllByText("-").length).toBeGreaterThan(0); // no-show rate without completed or absent appointments: null, not 0 %
    const text = document.body.textContent!;
    expect(text).not.toMatch(/TND|USD|Facturé|Encaissé|Consultations|Ordonnances|tranche d'âge/);
    expect(screen.queryByRole("link", { name: /Metabase/ })).toBeNull();
  });
});

describe("OBS-25: PATIENT page", () => {
  it("shows the next appointment, counts and own invoice totals", async () => {
    mount("PATIENT", () => json(patientStats));
    expect(await screen.findByText("Dr Sami Ben Ali · Confirmé")).toBeTruthy();
    const tile = (label: string) => screen.getByText(label, { selector: ".stat-label" }).parentElement!.querySelector(".stat-value")!.textContent;
    expect(tile("Rendez-vous à venir")).toBe("2");
    expect(tile("Rendez-vous au total")).toBe("5");
    expect(tile("Consultations effectuées")).toBe("2");
    expect(tile("Documents")).toBe("3");
    expect(tile("Montant facturé")).toBe("120,500 TND");
    expect(tile("Montant payé")).toBe("20,250 TND");
    expect(tile("Reste à payer")).toBe("100,250 TND");
    const byYear = screen.getByRole("table", { name: "Mes rendez-vous par année" });
    expect(within(byYear).getAllByRole("row").map((r) => r.firstChild!.textContent)).toEqual(["Année", "2025", "2026"]);
  });

  it("without a planned appointment, offers to book one", async () => {
    mount("PATIENT", () => json({ ...patientStats, nextAppointment: null, upcomingAppointments: 0 }));
    expect(await screen.findByText("Aucun rendez-vous à venir.")).toBeTruthy();
    expect(screen.getByRole("link", { name: /Prendre rendez-vous/ }).getAttribute("href")).toBe("/patient/book");
  });

  it("an account not yet linked to its file gets the usual pending message", async () => {
    mount("PATIENT", () => json({ status: 409, code: "PATIENT_PROFILE_PENDING" }, 409));
    expect(await screen.findByText("Votre dossier est en cours de vérification par le cabinet.")).toBeTruthy();
  });
});

describe("OBS-25: loading, empty, error and retry", () => {
  it("shows the loading state while the figures arrive", async () => {
    let release!: (r: Response) => void;
    mount("DOCTOR", () => new Promise<Response>((r) => { release = r; }));
    expect(await screen.findByText("Chargement des statistiques…")).toBeTruthy();
    release(new Response(JSON.stringify(doctorStats), { status: 200 }));
    expect(await screen.findByRole("heading", { level: 2, name: "Occupation" })).toBeTruthy();
    expect(screen.queryByText("Chargement des statistiques…")).toBeNull();
  });

  it("an empty period shows « Aucune donnée » and zeros, not errors", async () => {
    mount("DOCTOR", () => json({ period, ...empty }));
    expect((await screen.findAllByText("Aucune donnée sur la période.")).length).toBeGreaterThan(0);
    expect(screen.getByText("Rendez-vous pris", { selector: ".stat-label" }).parentElement!.textContent).toContain("0");
    expect(screen.getByText("Taux d'absence", { selector: ".stat-label" }).parentElement!.textContent).toContain("-");
  });

  it("an error offers « Réessayer », which loads the figures again", async () => {
    let fail = true;
    mount("SECRETARY", () => (fail ? json({ status: 500, code: "INTERNAL_ERROR" }, 500) : json(secretaryStats)));
    const alert = await screen.findByRole("alert");
    fail = false;
    await userEvent.click(within(alert).getByRole("button", { name: "Réessayer" }));
    expect(await screen.findByRole("heading", { level: 2, name: "E-mails" })).toBeTruthy();
    expect(statCalls()).toHaveLength(2);
  });

  it("a 403 (role changed meanwhile) shows the error without retry and no figures", async () => {
    mount("DOCTOR", () => json({ status: 403, code: "FORBIDDEN" }, 403));
    const alert = await screen.findByRole("alert");
    expect(within(alert).queryByRole("button", { name: "Réessayer" })).toBeNull();
    expect(screen.queryByRole("heading", { level: 2 })).toBeNull();
  });
});

describe("OBS-25: navigation", () => {
  function mountShell(role: User["role"], metabase = "http://localhost:3000") {
    (config as { metabaseUrl: string }).metabaseUrl = metabase;
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: user(role) });
    serve(role, () => json({}));
    return render(
      <MemoryRouter initialEntries={[role === "PATIENT" ? "/patient" : "/app"]}>
        <AuthProvider><ToastProvider><Routes><Route element={<AppLayout />}><Route path="*" element={<p>Contenu</p>} /></Route></Routes></ToastProvider></AuthProvider>
      </MemoryRouter>,
    );
  }

  it.each([
    ["ADMIN", "/app/statistics"], ["DOCTOR", "/app/statistics"], ["SECRETARY", "/app/statistics"], ["PATIENT", "/patient/statistics"],
  ] as [User["role"], string][])("%s has « Statistiques » inside the application (%s) and no Metabase item", (role, href) => {
    mountShell(role);
    const nav = within(screen.getByRole("navigation", { name: "Menu principal" }));
    const links = nav.getAllByRole("link");
    expect(nav.getByRole("link", { name: "Statistiques" }).getAttribute("href")).toBe(href);
    expect(links.filter((a) => a.textContent === "Statistiques")).toHaveLength(1);
    expect(links.some((a) => a.getAttribute("target") === "_blank" || a.getAttribute("href")!.startsWith("http"))).toBe(false);
  });

  it("the staff home tiles open the in-app page, never Metabase", async () => {
    (config as { metabaseUrl: string }).metabaseUrl = "http://localhost:3000";
    for (const role of ["DOCTOR", "ADMIN"] as const) {
      setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: user(role) });
      vi.stubGlobal("fetch", vi.fn((url: string) => json(String(url).includes("/users/me") ? user(role) : String(url).includes("/statistics/") ? (role === "ADMIN" ? adminStats : doctorStats) : String(url).includes("appointments") ? [] : { content: [], totalElements: 0, totalPages: 0, page: 0, size: 20 })));
      const { unmount } = render(<MemoryRouter><AuthProvider><ToastProvider><Dashboard /></ToastProvider></AuthProvider></MemoryRouter>);
      const tile = await screen.findByRole("link", { name: /Statistiques/ });
      expect(tile.getAttribute("href")).toBe("/app/statistics");
      expect(screen.queryByRole("link", { name: /Metabase/ })).toBeNull();
      unmount();
    }
  });
});

describe("OBS-25: responsive structure", () => {
  it("tiles sit in a fluid grid, tables scroll inside their card, and every chart has its data table", async () => {
    const { container } = mount("ADMIN", () => json(adminStats));
    await screen.findByText("1 234,500 TND");
    expect(container.querySelectorAll(".stat-grid").length).toBeGreaterThan(0);
    for (const table of container.querySelectorAll("table")) expect(table.parentElement!.classList.contains("table-wrap")).toBe(true);
    const charts = container.querySelectorAll(".chart");
    expect(charts.length).toBe(3);
    for (const chart of charts) {
      const card = chart.closest(".card")!;
      expect(within(card as HTMLElement).getByText("Voir le tableau")).toBeTruthy();
      expect(card.querySelector("details table")).toBeTruthy();
    }
  });
});

describe("OBS-25: helpers", () => {
  it("lists every month of the period and formats months in French", () => {
    expect(monthsBetween("2025-11-01", "2026-02-28")).toEqual(["2025-11-01", "2025-12-01", "2026-01-01", "2026-02-01"]);
    expect(fmtMonth("2026-11-01")).toBe("nov. 2026");
    expect(fmtRate(null)).toBe("-");
    expect(fmtRate(0.25)).toMatch(/^25,0\s?%$/);
  });
});
