import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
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
