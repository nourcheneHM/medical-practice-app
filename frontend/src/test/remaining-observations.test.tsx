import { afterEach, describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { ResetPassword } from "../pages/public/AccountPages";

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
