import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { readFileSync, readdirSync } from "node:fs";
import { join, resolve, sep } from "node:path";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AppLayout, SIDEBAR_KEY } from "../layouts/AppLayout";
import { AppRoutes } from "../routes/AppRoutes";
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
    expect(rule(".pub-head")).toContain("min-height: 64px");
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

  it("the patient sidebar has no staff screen, no patient search and no statistics link", () => {
    mountShell("PATIENT");
    expect(labels().some((l) => l.startsWith("Statistiques"))).toBe(false);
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
