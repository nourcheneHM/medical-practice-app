import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { LogoutAction, PasswordField, PasswordMatch } from "../components/forms";
import { ForgotPassword, ResetPassword } from "../pages/public/AccountPages";
import { Login } from "../pages/public/Login";
import { getSession, setSession } from "../services/session";
import type { User } from "../types/domain";

const HOUR = 3_600_000;
const staff: User = {
  id: "s1", email: "s@b.tn", firstName: "Salma", lastName: "Testeur", role: "SECRETARY", phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));

afterEach(() => { vi.unstubAllGlobals(); vi.useRealTimers(); });

describe("batch 1: password fields (OBS-02, OBS-16, OBS-17)", () => {
  function Harness() {
    return <PasswordField label="Mot de passe" autoComplete="current-password" value="secret123456" onChange={() => undefined} />;
  }

  it("shows and hides the value without changing the field's name", async () => {
    render(<Harness />);
    const input = screen.getByLabelText("Mot de passe") as HTMLInputElement;
    expect(input.type).toBe("password");
    const toggle = screen.getByRole("button", { name: "Afficher : Mot de passe" });
    expect(toggle.getAttribute("aria-pressed")).toBe("false");
    await userEvent.click(toggle);
    expect(input.type).toBe("text");
    expect(screen.getByRole("button", { name: "Masquer : Mot de passe" }).getAttribute("aria-pressed")).toBe("true");
    await userEvent.click(screen.getByRole("button", { name: "Masquer : Mot de passe" }));
    expect(input.type).toBe("password");
  });

  it("the toggle is not a submit button", () => {
    const submit = vi.fn((e: React.FormEvent) => e.preventDefault());
    render(<form onSubmit={submit}><Harness /></form>);
    fireEvent.click(screen.getByRole("button", { name: "Afficher : Mot de passe" }));
    expect(submit).not.toHaveBeenCalled();
  });

  it("says whether the confirmation matches, never what it contains", () => {
    const { rerender } = render(<PasswordMatch password="Abcdefgh12" confirm="" />);
    expect(screen.queryByTestId("password-match")).toBeNull();
    rerender(<PasswordMatch password="Abcdefgh12" confirm="Abcd" />);
    expect(screen.getByTestId("password-match").textContent).toBe("Les deux mots de passe ne correspondent pas.");
    expect(screen.getByTestId("password-match").className).toContain("bad");
    rerender(<PasswordMatch password="Abcdefgh12" confirm="Abcdefgh12" />);
    expect(screen.getByTestId("password-match").textContent).toBe("Les deux mots de passe correspondent.");
    expect(screen.getByTestId("password-match").textContent).not.toContain("Abcdefgh12");
  });

  it("the reset form gives both fields a toggle and updates the match on every keystroke", async () => {
    render(<MemoryRouter initialEntries={["/reset-password?token=t"]}><ResetPassword /></MemoryRouter>);
    expect(screen.getAllByRole("button", { name: /^Afficher :/ })).toHaveLength(2);
    await userEvent.type(screen.getByLabelText("Nouveau mot de passe"), "Abcdefgh12");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "Abc");
    expect(screen.getByTestId("password-match").textContent).toContain("ne correspondent pas");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "defgh12");
    expect(screen.getByTestId("password-match").textContent).toBe("Les deux mots de passe correspondent.");
  });

  it("the login form keeps the password field reachable by its label", () => {
    render(<MemoryRouter><AuthProvider><Login /></AuthProvider></MemoryRouter>);
    expect((screen.getByLabelText("Mot de passe") as HTMLInputElement).type).toBe("password");
    expect(screen.getByRole("button", { name: "Afficher : Mot de passe" })).toBeTruthy();
  });
});

describe("batch 1: logout (OBS-01, OBS-03)", () => {
  beforeEach(() => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: staff });
    vi.stubGlobal("fetch", vi.fn(() => json(staff)));
  });

  function mount() {
    render(
      <MemoryRouter initialEntries={["/app"]}>
        <AuthProvider>
          <Routes>
            <Route path="/" element={<p>Accueil public</p>} />
            <Route path="/login" element={<p>Page de connexion</p>} />
            <Route path="/app" element={<LogoutAction render={(open) => <button onClick={open}>Se déconnecter</button>} />} />
          </Routes>
        </AuthProvider>
      </MemoryRouter>,
    );
  }

  it("asks first; « Rester connecté » keeps the session", async () => {
    mount();
    await userEvent.click(screen.getByRole("button", { name: "Se déconnecter" }));
    expect(screen.getByRole("dialog", { name: "Se déconnecter ?" })).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: "Rester connecté" }));
    expect(screen.queryByRole("dialog")).toBeNull();
    expect(getSession()).not.toBeNull();
  });

  it("confirming ends the session and opens the public home page, for staff as for patients", async () => {
    mount();
    await userEvent.click(screen.getByRole("button", { name: "Se déconnecter" }));
    await userEvent.click(screen.getByTestId("confirm-action"));
    expect(getSession()).toBeNull();
    expect(await screen.findByText("Accueil public")).toBeTruthy();
  });
});

describe("batch 1: resend countdown (OBS-11)", () => {
  it("after a request, explains the 60-second rule neutrally and counts down before allowing another", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const fetchMock = vi.fn(() => Promise.resolve(new Response(null, { status: 202 })));
    vi.stubGlobal("fetch", fetchMock);
    render(<MemoryRouter><ForgotPassword /></MemoryRouter>);
    fireEvent.change(screen.getByLabelText("Adresse e-mail"), { target: { value: "x@test.local" } });
    fireEvent.click(screen.getByRole("button", { name: "Envoyer le lien" }));
    const again = await screen.findByRole("button", { name: /Renvoyer le lien \(dans 60 s\)/ });
    expect((again as HTMLButtonElement).disabled).toBe(true);
    const note = screen.getByTestId("resend-note").textContent!;
    expect(note).toContain("60 secondes");
    expect(note).not.toContain("x@test.local");
    await act(async () => { vi.advanceTimersByTime(61_000); });
    const enabled = screen.getByRole("button", { name: "Renvoyer le lien" }) as HTMLButtonElement;
    expect(enabled.disabled).toBe(false);
    fireEvent.click(enabled);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(await screen.findByRole("button", { name: /dans 60 s/ })).toBeTruthy();
  });
});
