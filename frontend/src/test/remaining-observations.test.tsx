import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { passwordRules } from "../components/forms";
import { ChangePassword } from "../pages/account/Account";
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
