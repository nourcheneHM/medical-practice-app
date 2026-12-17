import { afterEach, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { PortalLayout } from "../layouts/PortalLayout";
import { Home, HOME_SECTIONS } from "../pages/public/Home";
import { STATUS_SERIES } from "../pages/statistics/parts";
import { setSession } from "../services/session";
import type { User } from "../types/domain";

/** Visual identity: the Calm care palette tokens and the redesigned public landing page. */

const HOUR = 3_600_000;
const patient: User = {
  id: "p1", email: "p@test.local", firstName: "Yasmine", lastName: "Testeur", role: "PATIENT", phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const json = (body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } }));

function renderHome(at = "/") {
  return render(
    <MemoryRouter initialEntries={[at]}>
      <AuthProvider><ToastProvider><Routes><Route element={<PortalLayout />}><Route index element={<Home />} /></Route></Routes></ToastProvider></AuthProvider>
    </MemoryRouter>,
  );
}

afterEach(() => {
  setSession(null);
  vi.unstubAllGlobals();
});

describe("design tokens", () => {
  const css = readFileSync(resolve(process.cwd(), "src/styles/app.css"), "utf8");
  const root = /:root \{([^}]*)\}/.exec(css)![1];
  const token = (name: string) => new RegExp(`${name}:\\s*([^;]+);`).exec(root)?.[1].trim();

  it("declares the Calm care palette with its exact values", () => {
    expect(token("--p")).toBe("#0e6e66");
    expect(token("--mint")).toBe("#c5eadc");
    expect(token("--wash")).toBe("#e3f3ec");
    expect(token("--action")).toBe("#ffab6e");
  });

  it("keeps semantic state colours distinct from the brand colours", () => {
    const brand = ["--leaf", "--mint", "--wash", "--action", "--p"].map(token);
    for (const state of ["--ok", "--warn", "--bad", "--ocean"]) expect(brand).not.toContain(token(state));
  });

  it("uses tokens instead of the previous teal and dark sidebar colours", () => {
    for (const old of ["#0e7c86", "#0a5f67", "#0f2a33", "#3ba7b0"]) expect(css.toLowerCase()).not.toContain(old);
  });

  it("gives every chart status its own colour", () => {
    const colours = STATUS_SERIES.map((s) => s.color);
    expect(new Set(colours).size).toBe(colours.length);
  });
});

describe("public landing page", () => {
  it("shows the hero, the services, how booking works, the practice and the footer, without invented reviews", () => {
    renderHome();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toMatch(/Prenez rendez-vous en ligne/);
    for (const name of ["Votre suivi médical, en ligne", "Comment prendre rendez-vous", "Qui s'occupe de vous"]) {
      expect(screen.getByRole("heading", { level: 2, name })).toBeTruthy();
    }
    for (const s of HOME_SECTIONS) expect(document.getElementById(s.id)).not.toBeNull();
    expect(screen.getAllByRole("article").length).toBeGreaterThanOrEqual(9);
    expect(screen.queryByText(/témoignage|avis de patients|★/i)).toBeNull();
    // Emergency information stays visible.
    expect(screen.getAllByText(/SAMU/).length).toBeGreaterThanOrEqual(2);
    expect(screen.getByRole("link", { name: "Confidentialité" }).getAttribute("href")).toBe("/privacy");
  });

  it("offers registration and sign-in to a visitor", () => {
    renderHome();
    const hero = screen.getByRole("heading", { level: 1 }).closest("section")!;
    expect(within(hero).getByRole("link", { name: /Créer un compte/ }).getAttribute("href")).toBe("/register");
    expect(within(hero).getByRole("link", { name: "J'ai déjà un compte" }).getAttribute("href")).toBe("/login");
  });

  it("sends a signed-in patient back to their space instead", async () => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: patient });
    vi.stubGlobal("fetch", vi.fn(() => json(patient)));
    renderHome();
    const hero = screen.getByRole("heading", { level: 1 }).closest("section")!;
    expect((await within(hero).findByRole("link", { name: /Accéder à mon espace/ })).getAttribute("href")).toBe("/patient");
    expect(within(hero).queryByRole("link", { name: /Créer un compte/ })).toBeNull();
  });

  it("header links reach the sections, and the small-screen menu opens and closes", () => {
    renderHome();
    const nav = screen.getByRole("navigation", { name: "Menu principal" });
    expect(within(nav).getAllByRole("link").map((a) => a.textContent)).toEqual(["Accueil", ...HOME_SECTIONS.map((s) => s.label)]);
    expect(within(nav).getByRole("link", { name: "Services" }).getAttribute("href")).toBe("/#services");
    const toggle = screen.getByRole("button", { name: "Ouvrir le menu" });
    fireEvent.click(toggle);
    expect(nav.className).toBe("open");
    expect(toggle.getAttribute("aria-expanded")).toBe("true");
    // Phones hide the header buttons: the open menu must offer the same way in.
    expect(within(nav).getByRole("link", { name: "Se connecter" }).getAttribute("href")).toBe("/login");
    expect(within(nav).getByRole("link", { name: "Créer un compte" }).getAttribute("href")).toBe("/register");
    fireEvent.click(screen.getByRole("button", { name: "Fermer le menu" }));
    expect(nav.className).toBe("");
  });

  it("shows the still glass cross, decorative, where the live one cannot run", () => {
    renderHome();
    const stills = Array.from(document.querySelectorAll(".lp .cross img"));
    expect(stills).toHaveLength(2); // one per theme, the style sheet hides the other
    for (const img of stills) expect(img.getAttribute("alt")).toBe("");
    expect(document.querySelector(".cross canvas, .cross button")).toBeNull();
    // Without motion nothing waits for a scroll to show.
    expect(document.querySelector(".waiting")).toBeNull();
  });

  it("header and footer show the practice's logo, decorative next to the name", () => {
    renderHome();
    const logos = Array.from(document.querySelectorAll<HTMLImageElement>(".brand .logo img"));
    expect(logos).toHaveLength(2);
    for (const img of logos) {
      expect(img.getAttribute("src")).toMatch(/logo\.png$/);
      expect(img.getAttribute("alt")).toBe("");
      expect(img.closest(".brand")!.textContent).toContain("CabinetCare");
    }
  });
});
