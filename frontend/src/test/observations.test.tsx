import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { PATIENT_NAV, PortalLayout } from "../layouts/PortalLayout";
import { MyContact } from "../pages/patient/MyContact";
import { Account } from "../pages/account/Account";
import { LogoutAction, PasswordField, PasswordMatch, useCooldown } from "../components/forms";
import { ForgotPassword, ResetPassword } from "../pages/public/AccountPages";
import { Login } from "../pages/public/Login";
import { getSession, setSession } from "../services/session";
import { previewKind, type FetchedFile } from "../services/download";
import { FilePreview } from "../components/FilePreview";
import { Modal } from "../components/ui";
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

const patientUser: User = { ...staff, id: "p1", email: "p@b.tn", firstName: "Yasmine", role: "PATIENT" };
const ownFile = {
  id: "f1", fileNumber: "P-000002", firstName: "Yasmine", lastName: "Testeur", birthDate: "1990-04-02", active: true,
  email: "p@b.tn", phone: "+21620111222", addressLine: null, city: null, postalCode: null,
};

describe("batch 2: patient menu and the two phone numbers (OBS-10, OBS-12, OBS-13)", () => {
  beforeEach(() => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: patientUser });
    vi.stubGlobal("fetch", vi.fn((url: string) => json(String(url).endsWith("/patients/me") ? ownFile : patientUser)));
  });

  it("the patient menu lists « Mon compte » with the other entries, each with the same icon pattern as the staff menu", () => {
    render(
      <MemoryRouter initialEntries={["/patient"]}>
        <AuthProvider><ToastProvider><Routes><Route element={<PortalLayout />}><Route path="/patient" element={<p>Accueil patient</p>} /></Route></Routes></ToastProvider></AuthProvider>
      </MemoryRouter>,
    );
    const nav = screen.getByRole("navigation", { name: "Menu principal" });
    const links = within(nav).getAllByRole("link");
    expect(links.map((a) => a.textContent)).toEqual(PATIENT_NAV.map((i) => i.label));
    expect(within(nav).getByRole("link", { name: "Mon compte" }).getAttribute("href")).toBe("/account");
    expect(within(nav).getByRole("link", { name: "Mes coordonnées" }).getAttribute("href")).toBe("/patient/profile");
    links.forEach((a) => expect(a.querySelector("svg")).not.toBeNull());
  });

  it("« Mes coordonnées » says it is the patient-file contact phone and links to « Mon compte »", async () => {
    render(<MemoryRouter><ToastProvider><MyContact /></ToastProvider></MemoryRouter>);
    expect(await screen.findByText("Téléphone de contact (dossier)")).toBeTruthy();
    const help = screen.getByRole("region", { name: "Deux numéros de téléphone distincts" });
    expect(within(help).getByRole("link", { name: "Mon compte" }).getAttribute("href")).toBe("/account");
    expect(within(help).getByText("sur cette page").closest(".phone-help-item")!.textContent).toContain("Téléphone de contact");
  });

  it("« Mon compte » of a patient explains the account phone and links to « Mes coordonnées »; staff see no patient wording", async () => {
    const { unmount } = render(<MemoryRouter><AuthProvider><ToastProvider><Account /></ToastProvider></AuthProvider></MemoryRouter>);
    const help = screen.getByRole("region", { name: "Deux numéros de téléphone distincts" });
    expect(within(help).getByRole("link", { name: "Mes coordonnées" }).getAttribute("href")).toBe("/patient/profile");
    expect(within(help).getByText("sur cette page").closest(".phone-help-item")!.textContent).toContain("Téléphone du compte");
    unmount();
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: staff });
    render(<MemoryRouter><AuthProvider><ToastProvider><Account /></ToastProvider></AuthProvider></MemoryRouter>);
    expect(screen.queryByRole("region", { name: "Deux numéros de téléphone distincts" })).toBeNull();
    expect(screen.queryByText(/Mes coordonnées/)).toBeNull();
  });
});

const PDF_BYTES = "%PDF-1.7\n%test\n";
const PNG_BYTES = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0]);
// Raw bytes, not a jsdom Blob: Node's Response would read a jsdom Blob as the text "[object Blob]".
const fileResponse = (body: string | Uint8Array<ArrayBuffer>, type: string, name = "doc.pdf") =>
  Promise.resolve(new Response(body, { status: 200, headers:{ "Content-Type": type, "Content-Disposition": `attachment; filename="${name}"` } }));
const fetched = (body: BlobPart, type: string): FetchedFile => ({ blob: new Blob([body]), name: "f", type });

describe("batch 3: in-app previews (OBS-21, OBS-23, OBS-24)", () => {
  let created: ReturnType<typeof vi.fn>;
  let revoked: ReturnType<typeof vi.fn>;
  beforeEach(() => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: staff });
    created = vi.fn(() => "blob:preview");
    revoked = vi.fn();
    Object.assign(URL, { createObjectURL: created, revokeObjectURL: revoked });
  });
  afterEach(() => {
    delete (URL as unknown as Record<string, unknown>).createObjectURL;
    delete (URL as unknown as Record<string, unknown>).revokeObjectURL;
  });

  it("displays only a real PDF, PNG or JPEG: the announced type and the first bytes must agree", async () => {
    expect(await previewKind(fetched(PDF_BYTES, "application/pdf"))).toBe("pdf");
    expect(await previewKind(fetched(PNG_BYTES, "image/png"))).toBe("png");
    expect(await previewKind(fetched(new Uint8Array([0xff, 0xd8, 0xff, 0xe0]), "image/jpeg"))).toBe("jpeg");
    expect(await previewKind(fetched("<html><script>x</script>", "application/pdf"))).toBeNull();
    expect(await previewKind(fetched("<svg onload='x'/>", "image/svg+xml"))).toBeNull();
    expect(await previewKind(fetched(PDF_BYTES, "text/html"))).toBeNull();
  });

  it("a PDF opens in a frame; « Télécharger » saves the same copy without a second request; closing revokes the URL", async () => {
    const fetchMock = vi.fn(() => fileResponse(PDF_BYTES, "application/pdf", "F-2026-000003.pdf"));
    vi.stubGlobal("fetch", fetchMock);
    const onClose = vi.fn();
    const { unmount } = render(<FilePreview path="/invoices/i1/pdf" fallbackName="facture.pdf" title="Facture F-2026-000003" onClose={onClose} />);
    const frame = await screen.findByTitle("Aperçu : F-2026-000003.pdf");
    expect(frame.tagName).toBe("IFRAME");
    expect(frame.getAttribute("src")).toBe("blob:preview");
    expect(screen.getByRole("dialog", { name: "Facture F-2026-000003" })).toBeTruthy();
    const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toMatch(/\/api\/v1\/invoices\/i1\/pdf$/);
    expect((init.headers as Record<string, string>).Authorization).toBe("Bearer tok");
    const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => undefined);
    await userEvent.click(screen.getByRole("button", { name: "Télécharger" }));
    expect(click).toHaveBeenCalledTimes(1);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    click.mockRestore();
    await userEvent.click(screen.getByRole("button", { name: "Fermer l'aperçu" }));
    expect(onClose).toHaveBeenCalled();
    unmount();
    expect(revoked).toHaveBeenCalledWith("blob:preview");
  });

  it("an image is shown as an image", async () => {
    vi.stubGlobal("fetch", vi.fn(() => fileResponse(PNG_BYTES, "image/png", "radio.png")));
    render(<FilePreview path="/documents/d1/content" fallbackName="radio.png" title="Radio" onClose={() => undefined} />);
    expect((await screen.findByAltText("Aperçu : radio.png")).tagName).toBe("IMG");
  });

  it("a mislabelled file is never rendered, only offered for download", async () => {
    vi.stubGlobal("fetch", vi.fn(() => fileResponse("<html><script>alert(1)</script></html>", "application/pdf", "x.pdf")));
    render(<FilePreview path="/documents/d1/content" fallbackName="x.pdf" title="Document" onClose={() => undefined} />);
    expect(await screen.findByText(/Aperçu non disponible/)).toBeTruthy();
    expect(document.querySelector("iframe")).toBeNull();
    expect(created).not.toHaveBeenCalled();
    expect((screen.getByRole("button", { name: "Télécharger" }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("an API error is shown in the preview (e.g. 404 for a document that is not accessible)", async () => {
    vi.stubGlobal("fetch", vi.fn(() => json({ status: 404, code: "NOT_FOUND" }, 404)));
    render(<FilePreview path="/patients/me/documents/x/content" fallbackName="x.pdf" title="Document" onClose={() => undefined} />);
    expect((await screen.findByRole("alert")).textContent).toBe("Introuvable ou non accessible.");
    expect((screen.getByRole("button", { name: "Télécharger" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("Escape closes only the preview opened over another dialog", async () => {
    vi.stubGlobal("fetch", vi.fn(() => fileResponse(PDF_BYTES, "application/pdf")));
    const outer = vi.fn();
    const inner = vi.fn();
    render(<Modal title="Facture" onClose={outer}><FilePreview path="/invoices/i1/pdf" fallbackName="f.pdf" title="Aperçu" onClose={inner} /></Modal>);
    await screen.findByTitle("Aperçu : doc.pdf");
    fireEvent.keyDown(document, { key: "Escape" });
    expect(inner).toHaveBeenCalledTimes(1);
    expect(outer).not.toHaveBeenCalled();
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
    // Let React run the effect that starts the countdown interval before moving the fake clock.
    await act(async () => { await Promise.resolve(); });
    await act(async () => { vi.advanceTimersByTime(30_000); });
    expect(screen.getByRole("button", { name: /Renvoyer le lien \(dans 30 s\)/ })).toBeTruthy();
    await act(async () => { vi.advanceTimersByTime(31_000); });
    const enabled = screen.getByRole("button", { name: "Renvoyer le lien" }) as HTMLButtonElement;
    expect(enabled.disabled).toBe(false);
    fireEvent.click(enabled);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    expect(await screen.findByRole("button", { name: /dans 60 s/ })).toBeTruthy();
  });

  it("the countdown hook reaches zero after 60 seconds", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { result } = renderHook(() => useCooldown());
    expect(result.current.left).toBe(0);
    act(() => result.current.start());
    expect(result.current.left).toBe(60);
    await act(async () => { vi.advanceTimersByTime(5_000); });
    expect(result.current.left).toBe(55);
    await act(async () => { vi.advanceTimersByTime(56_000); });
    expect(result.current.left).toBe(0);
  });
});
