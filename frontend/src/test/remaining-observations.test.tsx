import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { passwordRules } from "../components/forms";
import { Account, ChangePassword } from "../pages/account/Account";
import { COMMON_SPECIALTIES, SpecialtyField, specialtySuggestions } from "../components/SpecialtyField";
import { getSession, setSession } from "../services/session";
import type { User } from "../types/domain";
import { ResetPassword } from "../pages/public/AccountPages";

const HOUR = 3_600_000;
const base: User = {
  id: "u1", email: "u@test.local", firstName: "Salma", lastName: "Testeur", role: "SECRETARY", phone: null, phoneVerified: false,
  emailVerified: true, enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const login = (user: User = base) => setSession({ accessToken: "old-token", expiresAt: new Date(Date.now() + HOUR).toISOString(), user });
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));

afterEach(() => vi.unstubAllGlobals());

describe("A1: set-up and reset link states (OBS-09, OBS-18)", () => {
  const mountReset = (search: string) => render(<MemoryRouter initialEntries={[`/reset-password${search}`]}><ResetPassword /></MemoryRouter>);

  it("an address without a token shows the invalid-link state at once, without a form", () => {
    vi.stubGlobal("fetch", vi.fn());
    mountReset("");
    expect(screen.getByTestId("invalid-link")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Lien non valide" })).toBeTruthy();
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
    expect(screen.getByRole("link", { name: "Recevoir un nouveau lien" }).getAttribute("href")).toBe("/forgot-password");
    expect(screen.getByRole("link", { name: "Se connecter" }).getAttribute("href")).toBe("/login");
  });

  it("a link refused at submission replaces the form; the set-up wording explains how to get a new link", async () => {
    vi.stubGlobal("fetch", vi.fn(() => json({ status: 400, code: "INVALID_TOKEN" }, 400)));
    mountReset("?token=used&setup=1");
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), "Abcdefgh12");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "Abcdefgh12");
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect(await screen.findByTestId("invalid-link")).toBeTruthy();
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
    expect(screen.getByTestId("invalid-link").textContent).toContain("création de compte est valable 24 heures");
  });

  it("other errors keep the form with their message; a valid link still succeeds", async () => {
    let answer = () => json({ status: 400, code: "VALIDATION_FAILED", errors: [{ field: "newPassword", message: "trop faible" }] }, 400);
    vi.stubGlobal("fetch", vi.fn(() => answer()));
    mountReset("?token=fresh");
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), "Abcdefgh12");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "Abcdefgh12");
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect((await screen.findByRole("alert")).textContent).toBe("trop faible");
    expect(screen.getByLabelText("Nouveau mot de passe")).toBeTruthy();
    answer = () => Promise.resolve(new Response(null, { status: 204 }));
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect(await screen.findByText(/Vous avez été déconnecté de tous vos appareils/)).toBeTruthy();
  });
});

describe("A2: password change (OBS-14; OBS-15 session behaviour unchanged)", () => {
  let calls: { url: string; method: string; body: unknown }[];
  function stub(passwordAnswer: () => Promise<Response>, me: User = base) {
    calls = [];
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url: String(url), method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (String(url).endsWith("/users/me/password")) return passwordAnswer();
      return json(me);
    }));
  }
  const ok = () => json({ accessToken: "new-token", expiresAt: new Date(Date.now() + HOUR).toISOString() });
  beforeEach(() => login());

  it("the rules follow the backend rules and say nothing about the value", () => {
    expect(passwordRules("", "").map((r) => r.ok)).toEqual([false, false, false, false]);
    expect(passwordRules("abcdefghij").map((r) => r.ok)).toEqual([true, true, false]);
    expect(passwordRules("Abcdefgh12", "Abcdefgh12").at(-1)!.ok).toBe(false);
    expect(passwordRules("Abcdefgh12", "Ancien-mot-1").every((r) => r.ok)).toBe(true);
    expect(passwordRules("a1".repeat(65)).at(0)!.ok).toBe(false);   // 130 characters
  });

  async function fill(current: string, next: string) {
    await userEvent.type(screen.getByLabelText("Mot de passe actuel"), current);
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), next);
    await userEvent.type(screen.getByLabelText("Confirmez le nouveau mot de passe"), next);
  }
  const mount = (forced = false) => render(
    <MemoryRouter initialEntries={["/account"]}>
      <AuthProvider><ToastProvider><Routes>
        <Route path="/account" element={<ChangePassword forced={forced} />} />
        <Route path="/app" element={<p>Espace professionnel</p>} />
      </Routes></ToastProvider></AuthProvider>
    </MemoryRouter>);

  it("the checklist updates on every keystroke without showing the password", async () => {
    stub(ok);
    mount();
    await userEvent.type(screen.getByLabelText("Mot de passe actuel"), "Ancien-mot-1");
    const rules = () => screen.getByTestId("password-rules");
    expect(rules().querySelectorAll("li.ok")).toHaveLength(0);
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), "secret");
    expect(rules().querySelectorAll("li.ok")).toHaveLength(2);   // a letter, different from the current one
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), "word42");
    expect(rules().querySelectorAll("li.ok")).toHaveLength(4);
    expect(rules().textContent).not.toContain("secret");
  });

  it("success shows the panel, stores the new token for this session and keeps the user here", async () => {
    stub(ok);
    mount();
    await fill("Ancien-mot-1", "Nouveau-mot-2");
    await userEvent.click(screen.getByTestId("change-password"));
    const panel = await screen.findByTestId("password-changed");
    expect(panel.textContent).toContain("Vos autres sessions ont été fermées ; celle-ci reste ouverte.");
    expect(getSession()!.accessToken).toBe("new-token");
    expect(calls.filter((c) => c.method === "PUT")).toEqual([{ url: expect.stringMatching(/\/users\/me\/password$/), method: "PUT",
      body: { currentPassword: "Ancien-mot-1", newPassword: "Nouveau-mot-2" } }]);
    await userEvent.click(screen.getByRole("button", { name: "Changer à nouveau" }));
    expect((screen.getByLabelText("Mot de passe actuel") as HTMLInputElement).value).toBe("");
  });

  it("a wrong current password stays on its field and no panel appears", async () => {
    stub(() => json({ status: 400, code: "INVALID_CURRENT_PASSWORD" }, 400));
    mount();
    await fill("Mauvais-mot-1", "Nouveau-mot-2");
    await userEvent.click(screen.getByTestId("change-password"));
    expect(await screen.findByText("Le mot de passe actuel est incorrect.")).toBeTruthy();
    expect(screen.queryByTestId("password-changed")).toBeNull();
    expect(getSession()!.accessToken).toBe("old-token");
  });

  it("the forced screen shows the same panel, then « Continuer » opens the user's space", async () => {
    const forcedUser = { ...base, mustChangePassword: true };
    login(forcedUser);
    stub(ok, base);
    mount(true);
    await fill("Ancien-mot-1", "Nouveau-mot-2");
    await userEvent.click(screen.getByTestId("change-password"));
    expect(await screen.findByTestId("password-changed")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Continuer" }));
    expect(await screen.findByText("Espace professionnel")).toBeTruthy();
  });
});

describe("A3: specialty suggestions and the doctor's own specialty (OBS-05)", () => {
  const doctorUser: User = { ...base, id: "d1", firstName: "Amine", role: "DOCTOR" };
  const inUse = [
    { id: "d1", firstName: "Amine", lastName: "Testeur", specialty: "cardiologie", appointmentDurationMinutes: 30 },
    { id: "d2", firstName: "Sami", lastName: "Testeur", specialty: "Médecine du sport", appointmentDurationMinutes: 20 },
    { id: "d3", firstName: "Lina", lastName: "Testeur", specialty: null, appointmentDurationMinutes: 30 },
  ];

  it("merges the common list with the specialties in use, without duplicates, sorted", () => {
    const list = specialtySuggestions(["cardiologie", " Médecine du sport ", "MEDECINE GENERALE", "", null, "Médecine du sport"]);
    expect(list).toContain("Cardiologie");                 // the common spelling wins
    expect(list).not.toContain("cardiologie");
    expect(list).not.toContain("MEDECINE GENERALE");       // same as « Médecine générale », accents and case ignored
    expect(list.filter((s) => s === "Médecine du sport")).toHaveLength(1);
    expect(list).toHaveLength(COMMON_SPECIALTIES.length + 1);
    expect([...list]).toEqual([...list].sort((a, b) => a.localeCompare(b, "fr")));
  });

  it("the field offers the suggestions but accepts free text up to 100 characters", async () => {
    vi.stubGlobal("fetch", vi.fn(() => json(inUse)));
    login();
    const onChange = vi.fn();
    render(<SpecialtyField value="" onChange={onChange} />);
    const options = async () => [...(await screen.findByTestId("specialty-suggestions")).querySelectorAll("option")].map((o) => o.getAttribute("value"));
    await vi.waitFor(async () => expect(await options()).toContain("Médecine du sport"));
    const input = screen.getByTestId("specialty-input") as HTMLInputElement;
    expect(input.getAttribute("list")).toBe(screen.getByTestId("specialty-suggestions").id);
    expect(input.maxLength).toBe(100);
    await userEvent.type(input, "Allergologie");
    expect(onChange).toHaveBeenLastCalledWith("e");   // controlled: each keystroke is reported, nothing is forced
  });

  it("a doctor edits their own specialty in « Mon compte » with PUT /doctors/me (specialty only)", async () => {
    login(doctorUser);
    const calls: { url: string; method: string; body: unknown }[] = [];
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url: String(url), method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (String(url).endsWith("/doctors/me") && method === "PUT") return json({ ...inUse[0], specialty: "Cardiologie pédiatrique" });
      if (String(url).endsWith("/doctors/me")) return json(inUse[0]);
      if (String(url).endsWith("/doctors")) return json(inUse);
      return json(doctorUser);
    }));
    render(<MemoryRouter><AuthProvider><ToastProvider><Account /></ToastProvider></AuthProvider></MemoryRouter>);
    const input = await screen.findByTestId("specialty-input") as HTMLInputElement;
    await vi.waitFor(() => expect(input.value).toBe("cardiologie"));
    expect(screen.getByText(/30 min \(réglée par l'administrateur\)/)).toBeTruthy();
    expect((screen.getByTestId("save-specialty") as HTMLButtonElement).disabled).toBe(true);
    await userEvent.clear(input);
    await userEvent.type(input, "Cardiologie pédiatrique");
    await userEvent.click(screen.getByTestId("save-specialty"));
    await vi.waitFor(() => expect(calls.filter((x) => x.method === "PUT")).toHaveLength(1));
    const put = calls.find((x) => x.method === "PUT")!;
    expect(put.url).toMatch(/\/doctors\/me$/);
    expect(put.body).toEqual({ specialty: "Cardiologie pédiatrique" });
  });

  it("other roles have no « Ma spécialité » card", async () => {
    login(base);
    vi.stubGlobal("fetch", vi.fn(() => json(base)));
    render(<MemoryRouter><AuthProvider><ToastProvider><Account /></ToastProvider></AuthProvider></MemoryRouter>);
    await screen.findByRole("heading", { name: "Mon compte" });
    expect(screen.queryByRole("heading", { name: /Ma spécialité/ })).toBeNull();
  });
});
