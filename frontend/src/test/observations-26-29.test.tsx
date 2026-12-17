import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync, readdirSync } from "node:fs";
import { join, resolve, sep } from "node:path";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AppLayout, SIDEBAR_KEY } from "../layouts/AppLayout";
import { AppRoutes } from "../routes/AppRoutes";
import { DateField, TimeField, formatFrDate, longFrDate, maskDate, maskTime, monthGrid, parseFrDate, parseTime } from "../components/DateField";
import { BillingExport } from "../pages/staff/Invoices";
import { todayKey } from "../utils/format";
import { useState } from "react";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { Users } from "../pages/admin/Users";
import { setSession } from "../services/session";
import type { User } from "../types/domain";

const HOUR = 3_600_000;
const base: User = {
  id: "x", email: "x@test.local", firstName: "X", lastName: "Testeur", role: "SECRETARY", phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const admin: User = { ...base, id: "a1", email: "admin@test.local", firstName: "Admin", role: "ADMIN" };
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
const page = (content: unknown[]) => ({ content, page: 0, size: 20, totalElements: content.length, totalPages: 1 });

afterEach(() => vi.unstubAllGlobals());

describe("OBS-27: shared date and time fields", () => {
  it("typing helpers: slashes added, real dates only, French labels, Monday-first month grid", () => {
    expect(maskDate("0204")).toBe("02/04");
    expect(maskDate("02041990")).toBe("02/04/1990");
    expect(maskDate("02/04/1990123")).toBe("02/04/1990");
    expect(parseFrDate("31/12/2026")).toBe("2026-12-31");
    expect(parseFrDate("30/02/2026")).toBeNull();
    expect(parseFrDate("2/4/1990")).toBeNull();
    expect(formatFrDate("2026-11-29")).toBe("29/11/2026");
    expect(longFrDate("2026-11-29")).toBe("dimanche 29 novembre 2026");
    const grid = monthGrid(2026, 11);
    expect(grid).toHaveLength(42);
    expect(grid[0]).toBe("2026-10-26"); // Monday before 1 Nov 2026 (a Sunday)
    expect(grid[6]).toBe("2026-11-01");
    expect(maskTime("0930")).toBe("09:30");
    expect(parseTime("09:30", 5)).toBe("09:30");
    expect(parseTime("09:32", 5)).toBeNull();
    expect(parseTime("24:00")).toBeNull();
  });

  function Harness({ initial = "", min, max }: { initial?: string; min?: string; max?: string }) {
    const [v, setV] = useState(initial);
    return <><DateField label="Du" value={v} onChange={setV} min={min} max={max} /><output data-testid="value">{v}</output></>;
  }
  const value = () => screen.getByTestId("value").textContent;

  it("typed dates outside min/max are explained and not given to the form", async () => {
    render(<Harness min="2026-11-01" max="2026-11-30" />);
    const input = screen.getByLabelText("Du");
    await userEvent.type(input, "15102026");
    expect(value()).toBe("");
    expect(screen.getByText("La date doit être au plus tôt le 01/11/2026.")).toBeTruthy();
    await userEvent.clear(input);
    await userEvent.type(input, "15112026");
    expect(value()).toBe("2026-11-15");
    await userEvent.clear(input);
    await userEvent.type(input, "0112");
    fireEvent.blur(input);
    expect(screen.getByText("Format attendu : jj/mm/aaaa.")).toBeTruthy();
  });

  it("editing a valid date into an out-of-range one keeps the text and its message; a value set from outside replaces it", async () => {
    function Outer() {
      const [v, setV] = useState("2026-11-15");
      return <><DateField label="Du" value={v} onChange={setV} max="2026-11-30" /><button onClick={() => setV("2026-11-02")}>Réinitialiser</button><output data-testid="value">{v}</output></>;
    }
    render(<Outer />);
    const input = screen.getByLabelText("Du") as HTMLInputElement;
    await userEvent.clear(input);
    await userEvent.type(input, "15122026");
    expect(input.value).toBe("15/12/2026");
    expect(value()).toBe("");
    expect(screen.getByText("La date doit être au plus tard le 30/11/2026.")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Réinitialiser" }));
    expect(input.value).toBe("02/11/2026");
  });

  it("the calendar opens on the selected day, moves with the keyboard and picks a date", async () => {
    render(<Harness initial="2026-11-10" />);
    const button = screen.getByRole("button", { name: "Choisir dans le calendrier : Du" });
    await userEvent.click(button);
    expect(button.getAttribute("aria-expanded")).toBe("true");
    const dialog = screen.getByRole("dialog", { name: "Calendrier : Du" });
    const selected = within(dialog).getByRole("button", { name: "mardi 10 novembre 2026" });
    expect(document.activeElement).toBe(selected);
    expect(selected.closest("td")!.getAttribute("aria-selected")).toBe("true");
    await userEvent.keyboard("{ArrowRight}{ArrowDown}");
    expect(document.activeElement).toBe(within(dialog).getByRole("button", { name: "mercredi 18 novembre 2026" }));
    await userEvent.keyboard("{PageDown}");
    expect(document.activeElement).toBe(within(dialog).getByRole("button", { name: "vendredi 18 décembre 2026" }));
    await userEvent.keyboard("{Enter}");
    expect(value()).toBe("2026-12-18");
    expect(screen.queryByRole("dialog")).toBeNull();
    expect((screen.getByLabelText("Du") as HTMLInputElement).value).toBe("18/12/2026");
    expect(document.activeElement).toBe(screen.getByLabelText("Du"));
  });

  it("month and year lists, « Aujourd'hui », Escape and Alt + arrow down", async () => {
    render(<Harness initial="2026-11-10" />);
    const input = screen.getByLabelText("Du");
    input.focus();
    await userEvent.keyboard("{Alt>}{ArrowDown}{/Alt}");
    const dialog = screen.getByRole("dialog", { name: "Calendrier : Du" });
    await userEvent.selectOptions(within(dialog).getByLabelText("Année"), "2025");
    await userEvent.selectOptions(within(dialog).getByLabelText("Mois"), "2");
    expect(within(dialog).getByRole("grid", { name: "février 2025" })).toBeTruthy();
    await userEvent.click(within(dialog).getByRole("button", { name: "samedi 1 février 2025" }));
    expect(value()).toBe("2025-02-01");
    await userEvent.click(screen.getByRole("button", { name: "Choisir dans le calendrier : Du" }));
    fireEvent.keyDown(screen.getByRole("dialog"), { key: "Escape" });
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(value()).toBe("2025-02-01");
    await userEvent.click(screen.getByRole("button", { name: "Choisir dans le calendrier : Du" }));
    await userEvent.click(screen.getByRole("button", { name: "Aujourd'hui" }));
    expect(value()).toBe(todayKey());
  });

  it("days outside min/max cannot be picked", async () => {
    render(<Harness initial="2026-11-10" min="2026-11-05" max="2026-11-20" />);
    await userEvent.click(screen.getByRole("button", { name: "Choisir dans le calendrier : Du" }));
    expect((screen.getByRole("button", { name: "mercredi 4 novembre 2026" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "samedi 21 novembre 2026" }) as HTMLButtonElement).disabled).toBe(true);
    expect((screen.getByRole("button", { name: "jeudi 5 novembre 2026" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("a click outside closes the calendar", async () => {
    render(<><Harness initial="2026-11-10" /><p>Ailleurs</p></>);
    await userEvent.click(screen.getByRole("button", { name: "Choisir dans le calendrier : Du" }));
    fireEvent.mouseDown(screen.getByText("Ailleurs"));
    expect(screen.queryByRole("dialog")).toBeNull();
  });

  it("the time field is typed as hh:mm and only gives the form a valid time on the step", async () => {
    const onChange = vi.fn();
    render(<TimeField label="Heure de début" value="08:00" step={5} onChange={onChange} />);
    const input = screen.getByLabelText("Heure de début") as HTMLInputElement;
    await userEvent.clear(input);
    await userEvent.type(input, "0932");
    expect(input.value).toBe("09:32");
    expect(onChange).not.toHaveBeenCalled();
    fireEvent.blur(input);
    expect(screen.getByText("Minutes par pas de 5.")).toBeTruthy();
    await userEvent.clear(input);
    await userEvent.type(input, "0930");
    expect(onChange).toHaveBeenLastCalledWith("09:30");
  });

  it("the billing export uses the shared field and keeps its 366-day limit", async () => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: { ...base, role: "SECRETARY" } });
    render(<ToastProvider><BillingExport /></ToastProvider>);
    const from = screen.getByLabelText("Du") as HTMLInputElement;
    expect(from.value).toMatch(/^01\/\d{2}\/\d{4}$/);
    await userEvent.clear(from);
    await userEvent.type(from, `01/01/${Number(todayKey().slice(0, 4)) - 2}`);
    expect(screen.getByText("366 jours au maximum.")).toBeTruthy();
    expect((screen.getByRole("button", { name: /Télécharger le CSV/ }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("no plain browser date or time input is left in the application", () => {
    const files = (function walk(dir: string): string[] {
      return readdirSync(dir, { withFileTypes: true }).flatMap((e) => e.isDirectory() ? walk(join(dir, e.name)) : e.name.endsWith(".tsx") ? [join(dir, e.name)] : []);
    })(resolve(process.cwd(), "src")).filter((f) => !f.includes(`${sep}test${sep}`));
    const offenders = files.filter((f) => /type="(date|time|datetime-local)"|type: "date"/.test(readFileSync(f, "utf8")));
    expect(offenders).toEqual([]);
  });
});

describe("OBS-26: layout contracts (jsdom cannot measure layout; the browser check is manual)", () => {
  const css = readFileSync(resolve(process.cwd(), "src/styles/app.css"), "utf8");
  const rule = (selector: string) => {
    const m = new RegExp(`(^|\\n)${selector.replace(/[.*+?^${}()|[\]\\]/g, "\\$&")} \\{([^}]*)\\}`).exec(css);
    return m ? m[2] : "";
  };
  const sources = (dir: string): string[] => readdirSync(dir, { withFileTypes: true }).flatMap((e) =>
    e.isDirectory() ? sources(join(dir, e.name)) : e.name.endsWith(".tsx") ? [join(dir, e.name)] : []);

  it("headers grow with their content instead of having a fixed height", () => {
    expect(rule(".topbar")).toContain("min-height: 68px");
    expect(rule(".topbar")).not.toMatch(/(^|[\s;])height:/);
    expect(rule(".pub-head")).toContain("min-height: 68px");
    expect(rule(".pub-head")).toContain("flex-wrap: wrap");
  });

  it("the booking steps and the dosage stepper no longer share a class", () => {
    expect(rule(".stepper")).toContain("margin: 6px 0 18px");
    expect(rule(".num-stepper")).toBe(" display: flex; align-items: stretch; ");
  });

  it("form controls, key/value lists, toasts and buttons are bounded by the screen", () => {
    expect(css).toContain("input, select, textarea { max-width: 100%; }");
    expect(rule(".kv")).toContain("minmax(0, 1fr)");
    expect(rule(".toasts")).toContain("max-width: calc(100vw - 32px)");
    expect(css).toMatch(/@media \(max-width: 520px\) \{[\s\S]*\.btn \{ white-space: normal;/);
    expect(css).toContain("@media (max-width: 1100px)");
    expect(css).toContain("@media (max-width: 640px)");
  });

  it("no component forces a single line with an inline style any more", () => {
    const offenders = sources(resolve(process.cwd(), "src")).filter((f) => !f.includes(`${sep}test${sep}`))
      .filter((f) => /whiteSpace: "nowrap"|flexWrap: "nowrap"/.test(readFileSync(f, "utf8")));
    expect(offenders).toEqual([]);
  });
});

describe("OBS-28: one sidebar for every role, collapsible", () => {
  const as = (role: User["role"]) => ({ ...base, id: `u-${role}`, firstName: role === "PATIENT" ? "Yasmine" : "Membre", role });
  function mountShell(role: User["role"], at = role === "PATIENT" ? "/patient" : "/app") {
    const user = as(role);
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user });
    vi.stubGlobal("fetch", vi.fn(() => json(user)));
    return render(
      <MemoryRouter initialEntries={[at]}>
        <AuthProvider><ToastProvider><Routes><Route element={<AppLayout />}><Route path="*" element={<p>Contenu</p>} /></Route></Routes></ToastProvider></AuthProvider>
      </MemoryRouter>,
    );
  }
  const labels = () => within(screen.getByRole("navigation", { name: "Menu principal" })).getAllByRole("link").map((a) => a.textContent!.replace(" (nouvel onglet)", ""));
  beforeEach(() => { try { localStorage.clear(); } catch { /* ignore */ } });

  it.each([
    ["PATIENT", ["Accueil", "Prendre rendez-vous", "Mes rendez-vous", "Mon dossier médical", "Mes factures", "Mes coordonnées", "Mon compte"]],
    ["DOCTOR", ["Accueil", "Agenda", "Patients", "Horaires et absences", "Mon compte"]],
    ["SECRETARY", ["Accueil", "Agenda", "Patients", "Horaires et absences", "Suivi des e-mails", "Factures", "Mon compte"]],
    ["ADMIN", ["Accueil", "Utilisateurs", "Attributions", "Comptes à rattacher", "Journal d'audit", "Paramètres du cabinet", "Facturation", "Export statistiques", "Mon compte"]],
  ] as [User["role"], string[]][])("%s sees the same sidebar with only its own entries", (role, expected) => {
    mountShell(role);
    const shown = labels().filter((l) => l !== "Statistiques");
    expect(shown).toEqual(expected);
    expect(screen.getByRole("complementary", { name: "Navigation" })).toBeTruthy();
    expect(screen.getByTestId("sidebar-collapse")).toBeTruthy();
  });

  it("the patient sidebar has no staff screen, no patient search and only its own in-app statistics (OBS-25)", () => {
    mountShell("PATIENT");
    const nav = within(screen.getByRole("navigation", { name: "Menu principal" }));
    expect(nav.getByRole("link", { name: "Statistiques" }).getAttribute("href")).toBe("/patient/statistics");
    expect(nav.getAllByRole("link").some((a) => a.getAttribute("target") === "_blank")).toBe(false);
    expect(labels().some((l) => ["Agenda", "Patients", "Utilisateurs"].includes(l))).toBe(false);
    expect(screen.queryByRole("search")).toBeNull();
  });

  it("the arrow collapses and expands the menu; names stay available; the choice is remembered", async () => {
    const { unmount } = mountShell("SECRETARY");
    const arrow = screen.getByRole("button", { name: "Réduire le menu" });
    expect(arrow.getAttribute("aria-expanded")).toBe("true");
    expect(arrow.getAttribute("aria-controls")).toBe("sidebar-nav");
    await userEvent.click(arrow);
    const expand = screen.getByRole("button", { name: "Déplier le menu" });
    expect(expand.getAttribute("aria-expanded")).toBe("false");
    expect(screen.getByRole("complementary", { name: "Navigation" }).className).toContain("collapsed");
    expect(screen.getByRole("link", { name: "Agenda" }).getAttribute("title")).toBe("Agenda");
    expect(localStorage.getItem(SIDEBAR_KEY)).toBe("1");
    unmount();
    mountShell("SECRETARY");
    expect(screen.getByRole("button", { name: "Déplier le menu" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Déplier le menu" }));
    expect(screen.getByRole("button", { name: "Réduire le menu" })).toBeTruthy();
    expect(localStorage.getItem(SIDEBAR_KEY)).toBe("0");
  });

  it("works when the browser blocks storage", async () => {
    const get = vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => { throw new Error("blocked"); });
    const set = vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => { throw new Error("blocked"); });
    mountShell("DOCTOR");
    await userEvent.click(screen.getByRole("button", { name: "Réduire le menu" }));
    expect(screen.getByRole("button", { name: "Déplier le menu" })).toBeTruthy();
    get.mockRestore();
    set.mockRestore();
  });

  it("the small-screen menu button opens the drawer and Escape closes it", async () => {
    mountShell("PATIENT");
    const toggle = screen.getByRole("button", { name: "Ouvrir le menu" });
    await userEvent.click(toggle);
    expect(screen.getByRole("complementary", { name: "Navigation" }).className).toContain("open");
    expect(screen.getByRole("button", { name: "Fermer le menu", expanded: true })).toBeTruthy();
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.getByRole("complementary", { name: "Navigation" }).className).not.toContain("open");
  });

  it("patient pages and the patient's « Mon compte » open inside the sidebar; staff addresses still redirect", async () => {
    const user = as("PATIENT");
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user });
    vi.stubGlobal("fetch", vi.fn((url: string) => json(String(url).endsWith("/patients/me")
      ? { id: "f1", fileNumber: "P-000002", firstName: "Yasmine", lastName: "Testeur", birthDate: "1990-04-02", active: true, email: null, phone: null, addressLine: null, city: null, postalCode: null }
      : user)));
    const { unmount } = render(<MemoryRouter initialEntries={["/patient/profile"]}><AuthProvider><ToastProvider><AppRoutes /></ToastProvider></AuthProvider></MemoryRouter>);
    expect(await screen.findByRole("heading", { name: "Mes coordonnées" })).toBeTruthy();
    expect(screen.getByRole("complementary", { name: "Navigation" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "Mes coordonnées" }).className).toContain("active");
    unmount();
    render(<MemoryRouter initialEntries={["/account"]}><AuthProvider><ToastProvider><AppRoutes /></ToastProvider></AuthProvider></MemoryRouter>);
    expect(await screen.findByRole("heading", { name: "Mon compte" })).toBeTruthy();
    expect(screen.getByRole("complementary", { name: "Navigation" })).toBeTruthy();
  });

  it("a patient typing a staff address is sent back to the patient home, in the sidebar", async () => {
    const user = as("PATIENT");
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user });
    vi.stubGlobal("fetch", vi.fn((url: string) => json(String(url).endsWith("/users/me") ? user : [])));
    render(<MemoryRouter initialEntries={["/app/users"]}><AuthProvider><ToastProvider><AppRoutes /></ToastProvider></AuthProvider></MemoryRouter>);
    const nav = await screen.findByRole("navigation", { name: "Menu principal" });
    expect(within(nav).getByRole("link", { name: "Prendre rendez-vous" })).toBeTruthy();
    expect(within(nav).getByRole("link", { name: "Accueil" }).className).toContain("active");
    expect(within(nav).queryByRole("link", { name: "Utilisateurs" })).toBeNull();
  });
});

describe("OBS-29: confirmation before a role change", () => {
  const salma: User = { ...base, id: "s1", email: "secretary.rt@test.local", firstName: "Salma", role: "SECRETARY" };
  const patient: User = { ...base, id: "p1", email: "patient.rt@test.local", firstName: "Yasmine", role: "PATIENT" };
  let calls: { url: string; method: string; body: unknown }[];
  let roleResponse: () => Promise<Response>;

  beforeEach(() => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: admin });
    calls = [];
    roleResponse = () => json({ ...salma, role: "DOCTOR" });
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url: String(url), method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (String(url).endsWith("/users/s1/role")) return roleResponse();
      if (String(url).includes("/doctors/")) return json({ id: "s1", firstName: "Salma", lastName: "Testeur", specialty: null, appointmentDurationMinutes: 30 });
      if (String(url).endsWith("/doctors")) return json([]);
      if (String(url).endsWith("/users/me")) return json(admin);
      return json(page([admin, salma, patient]));
    }));
  });

  const mount = () => render(<MemoryRouter><AuthProvider><ToastProvider><Users /></ToastProvider></AuthProvider></MemoryRouter>);
  const roleWrites = () => calls.filter((c) => c.url.endsWith("/role"));

  it("names the user and both roles, and sends nothing until confirmed", async () => {
    mount();
    const select = await screen.findByLabelText("Rôle de Salma Testeur");
    await userEvent.selectOptions(select, "DOCTOR");
    const dialog = screen.getByRole("dialog", { name: "Changer le rôle ?" });
    const summary = within(dialog).getByTestId("role-change-summary");
    expect(summary.textContent).toContain("Salma Testeur");
    expect(summary.textContent).toContain("secretary.rt@test.local");
    const chips = summary.querySelectorAll(".role-change .chip");
    expect([...chips].map((c) => c.textContent)).toEqual(["Secrétaire", "Médecin"]);
    expect(roleWrites()).toHaveLength(0);
    expect((select as HTMLSelectElement).value).toBe("SECRETARY");
  });

  it("« Annuler » (or Escape) leaves the role unchanged and sends no request", async () => {
    mount();
    const select = await screen.findByLabelText("Rôle de Salma Testeur") as HTMLSelectElement;
    await userEvent.selectOptions(select, "ADMIN");
    await userEvent.click(screen.getByRole("button", { name: "Annuler" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(select.value).toBe("SECRETARY");
    await userEvent.selectOptions(select, "DOCTOR");
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(select.value).toBe("SECRETARY");
    expect(roleWrites()).toHaveLength(0);
  });

  it("confirming sends exactly one role change, then opens the doctor profile for a new doctor", async () => {
    mount();
    await userEvent.selectOptions(await screen.findByLabelText("Rôle de Salma Testeur"), "DOCTOR");
    await userEvent.click(screen.getByTestId("confirm-action"));
    await waitFor(() => expect(roleWrites()).toHaveLength(1));
    expect(roleWrites()[0]).toMatchObject({ method: "PATCH", body: { role: "DOCTOR" } });
    expect(await screen.findByRole("region", { name: "Profil médecin" })).toBeTruthy();
  });

  it("granting or removing the administrator role is shown as a sensitive change", async () => {
    mount();
    await userEvent.selectOptions(await screen.findByLabelText("Rôle de Salma Testeur"), "ADMIN");
    expect(screen.getByTestId("confirm-action").className).toContain("danger");
    expect(screen.getByTestId("role-change-summary").textContent).toContain("gérer les comptes, les rôles");
  });

  it("a refused change shows the message and the list keeps the stored role", async () => {
    roleResponse = () => json({ status: 409, code: "ROLE_CHANGE_NOT_ALLOWED" }, 409);
    mount();
    const select = await screen.findByLabelText("Rôle de Salma Testeur") as HTMLSelectElement;
    await userEvent.selectOptions(select, "DOCTOR");
    await userEvent.click(screen.getByTestId("confirm-action"));
    await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
    expect(roleWrites()).toHaveLength(1);
    expect((screen.getByLabelText("Rôle de Salma Testeur") as HTMLSelectElement).value).toBe("SECRETARY");
  });

  it("the administrator's own row and patient rows have no role selector", async () => {
    mount();
    await screen.findByLabelText("Rôle de Salma Testeur");
    expect(screen.queryByLabelText("Rôle de Admin Testeur")).toBeNull();
    expect(screen.queryByLabelText("Rôle de Yasmine Testeur")).toBeNull();
  });
});
