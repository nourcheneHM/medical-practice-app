import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { act, fireEvent, render, renderHook, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { AppLayout, NAV } from "../layouts/AppLayout";
import { MyContact } from "../pages/patient/MyContact";
import { Account } from "../pages/account/Account";
import { LogoutAction, PasswordField, PasswordMatch, useCooldown } from "../components/forms";
import { ForgotPassword, ResetPassword } from "../pages/public/AccountPages";
import { Login } from "../pages/public/Login";
import { getSession, setSession } from "../services/session";
import { previewKind, type FetchedFile } from "../services/download";
import { FilePreview } from "../components/FilePreview";
import { Modal } from "../components/ui";
import { DateField, parseFrDate } from "../components/DateField";
import { stepText } from "../components/StepperInput";
import { PrescriptionForm } from "../pages/staff/MedicalTabs";
import { LinesEditor, type LineDraft } from "../pages/staff/Invoices";
import { multiplyAmount, sumAmounts } from "../utils/format";
import type { Consultation } from "../types/domain";
import { useState } from "react";
import { EditUser, Users } from "../pages/admin/Users";
import { PatientLinks } from "../pages/admin/PatientAdmin";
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
    // the link is checked as the page opens (OBS-09/18): a usable link shows the form
    vi.stubGlobal("fetch", vi.fn(() => Promise.resolve(new Response(null, { status: 204 }))));
    render(<MemoryRouter initialEntries={["/reset-password?token=t"]}><ResetPassword /></MemoryRouter>);
    expect(await screen.findAllByRole("button", { name: /^Afficher :/ })).toHaveLength(2);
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
        <AuthProvider><ToastProvider><Routes><Route element={<AppLayout />}><Route path="/patient" element={<p>Accueil patient</p>} /></Route></Routes></ToastProvider></AuthProvider>
      </MemoryRouter>,
    );
    // Since OBS-28 the patient menu is in the shared sidebar (AppLayout).
    const nav = screen.getByRole("navigation", { name: "Menu principal" });
    const links = within(nav).getAllByRole("link");
    expect(links.map((a) => a.textContent)).toEqual(NAV.filter((i) => i.roles.includes("PATIENT")).map((i) => i.label));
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

describe("batch 4: date of birth (OBS-04, now the shared DateField of OBS-27)", () => {
  it("only real calendar dates are accepted", () => {
    expect(parseFrDate("02/04/1990")).toBe("1990-04-02");
    expect(parseFrDate("29/02/2024")).toBe("2024-02-29");
    expect(parseFrDate("29/02/2023")).toBeNull();
    expect(parseFrDate("31/04/1990")).toBeNull();
    expect(parseFrDate("02/04/199")).toBeNull();
  });

  it("the date of birth is typed directly; the form receives YYYY-MM-DD, or nothing while incomplete", async () => {
    const onChange = vi.fn();
    render(<DateField label="Date de naissance" birth min="1900-01-01" max="2026-11-28" value="" onChange={onChange} />);
    const input = screen.getByLabelText("Date de naissance") as HTMLInputElement;
    await userEvent.type(input, "0204");
    expect(input.value).toBe("02/04");
    expect(onChange).toHaveBeenLastCalledWith("");
    await userEvent.type(input, "19a90");
    expect(input.value).toBe("02/04/1990");
    expect(onChange).toHaveBeenLastCalledWith("1990-04-02");
  });

  it("shows an existing date and says when a typed day does not exist", async () => {
    const onChange = vi.fn();
    render(<DateField label="Date de naissance" birth value="1990-01-31" onChange={onChange} />);
    const input = screen.getByLabelText("Date de naissance") as HTMLInputElement;
    expect(input.value).toBe("31/01/1990");
    await userEvent.clear(input);
    await userEvent.type(input, "31021990");
    expect(onChange).toHaveBeenLastCalledWith("");
    expect(screen.getByText("Cette date n'existe pas.")).toBeTruthy();
  });
});

describe("batch 4: prescription form (OBS-20)", () => {
  it("steps the leading number and keeps the rest of the free text", () => {
    expect(stepText("500 mg", 1, "dosage")).toBe("550 mg");
    expect(stepText("100 mg", -1, "dosage")).toBe("95 mg");
    expect(stepText("0,5 mg", 1, "dosage")).toBe("1,5 mg");
    expect(stepText("2 fois par jour", 1, "frequency")).toBe("3 fois par jour");
    expect(stepText("1 jour", 1, "duration")).toBe("2 jours");
    expect(stepText("2 jours", -1, "duration")).toBe("1 jour");
    expect(stepText("1 jour", -1, "duration")).toBe("1 jour");
    expect(stepText("", 1, "duration")).toBe("1 jour");
    expect(stepText("", 1, "frequency")).toBe("1 fois par jour");
    expect(stepText("", -1, "dosage")).toBeNull();
    expect(stepText("matin et soir", 1, "frequency")).toBeNull();
  });

  const consultation = { id: "c1", consultedAt: "2026-11-29T10:00:00Z", status: "FINAL" } as unknown as Consultation;

  it("one separated block per medication; a new one gets the focus; removing one never moves typed text", async () => {
    render(<ToastProvider><PrescriptionForm c={consultation} onClose={() => undefined} onSaved={() => undefined} /></ToastProvider>);
    await userEvent.type(screen.getByLabelText("Nom du médicament"), "Paracétamol");
    await userEvent.click(screen.getByRole("button", { name: /Ajouter un médicament/ }));
    const blocks = screen.getAllByTestId("rx-item");
    expect(blocks).toHaveLength(2);
    const second = within(blocks[1]).getByLabelText("Nom du médicament");
    expect(document.activeElement).toBe(second);
    await userEvent.type(second, "Ibuprofène");
    await userEvent.click(screen.getByRole("button", { name: "Retirer le médicament 1" }));
    const left = screen.getAllByTestId("rx-item");
    expect(left).toHaveLength(1);
    expect((within(left[0]).getByLabelText("Nom du médicament") as HTMLInputElement).value).toBe("Ibuprofène");
    expect((screen.getByRole("button", { name: "Retirer le médicament 1" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("dosage, frequency and duration stay typeable, with − / + buttons and arrow keys", async () => {
    render(<ToastProvider><PrescriptionForm c={consultation} onClose={() => undefined} onSaved={() => undefined} /></ToastProvider>);
    const dosage = screen.getByLabelText("Dosage") as HTMLInputElement;
    await userEvent.type(dosage, "500 mg");
    expect(dosage.value).toBe("500 mg");
    await userEvent.click(screen.getByRole("button", { name: "Augmenter : Dosage" }));
    expect(dosage.value).toBe("550 mg");
    const duration = screen.getByLabelText("Durée") as HTMLInputElement;
    expect((screen.getByRole("button", { name: "Diminuer : Durée" }) as HTMLButtonElement).disabled).toBe(true);
    await userEvent.click(screen.getByRole("button", { name: "Augmenter : Durée" }));
    expect(duration.value).toBe("1 jour");
    duration.focus();
    await userEvent.keyboard("{ArrowUp}{ArrowUp}");
    expect(duration.value).toBe("3 jours");
    const frequency = screen.getByLabelText("Fréquence") as HTMLInputElement;
    await userEvent.type(frequency, "matin et soir");
    expect((screen.getByRole("button", { name: "Augmenter : Fréquence" }) as HTMLButtonElement).disabled).toBe(true);
    expect(frequency.value).toBe("matin et soir");
  });
});

describe("batch 4: invoice lines (OBS-22)", () => {
  const items = [
    { id: "i1", label: "Consultation RT", unitPrice: "60.000", active: true, updatedAt: "2026-11-29T10:00:00Z" },
    { id: "i2", label: "ECG RT", unitPrice: "25.000", active: true, updatedAt: "2026-11-29T10:00:00Z" },
  ];
  beforeEach(() => {
    setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: staff });
    vi.stubGlobal("fetch", vi.fn(() => json(items)));
  });

  function Harness() {
    const [lines, setLines] = useState<LineDraft[]>([{ itemId: "", quantity: 1, unitPrice: "" }]);
    return <LinesEditor lines={lines} setLines={setLines} />;
  }

  it("exact money helpers", () => {
    expect(multiplyAmount("60.000", 2)).toBe("120.000");
    expect(multiplyAmount("0.1", 3)).toBe("0.300");
    expect(sumAmounts(["60.000", "25.5", "0.001"])).toBe("85.501");
  });

  it("aligned rows with line amounts and the total; the new row is focused; the tariff or a typed price applies", async () => {
    render(<Harness />);
    await userEvent.selectOptions(await screen.findByLabelText("Prestation, ligne 1"), "i1");
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : 60,000 TND");
    await userEvent.click(screen.getByRole("button", { name: /Ajouter une ligne/ }));
    expect(document.activeElement).toBe(screen.getByLabelText("Prestation, ligne 2"));
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : -");
    await userEvent.selectOptions(screen.getByLabelText("Prestation, ligne 2"), "i2");
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : 85,000 TND");
    fireEvent.change(screen.getByLabelText("Quantité, ligne 1"), { target: { value: "2" } });
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : 145,000 TND");
    await userEvent.type(screen.getByLabelText(/Prix unitaire en TND, ligne 2/), "30,5");
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : 150,500 TND");
    await userEvent.type(screen.getByLabelText(/Prix unitaire en TND, ligne 2/), "1234");
    expect(screen.getByText("3 décimales max.")).toBeTruthy();
    expect(screen.getByTestId("lines-total").textContent).toBe("Total : -");
    expect(screen.getAllByTestId("invoice-line")).toHaveLength(2);
  });
});

describe("batch 5: staff edit screen (OBS-06, OBS-07)", () => {
  const doctorUser: User = { ...staff, id: "d1", email: "dr@b.tn", firstName: "Amine", lastName: "Testeur", role: "DOCTOR" };
  const doctorProfile = { id: "d1", firstName: "Amine", lastName: "Testeur", specialty: "Médecine générale", appointmentDurationMinutes: 30 };
  let calls: { url: string; method: string; body: unknown }[];
  function stub(failDoctorPut = false) {
    calls = [];
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url: String(url), method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (String(url).includes("/doctors/") && method === "PUT" && failDoctorPut) return json({ status: 400, code: "VALIDATION_FAILED", errors: [] }, 400);
      if (String(url).endsWith("/doctors")) return json([doctorProfile]);   // the specialty suggestions (OBS-05)
      if (String(url).includes("/doctors/")) return json(doctorProfile);
      return json(doctorUser);
    }));
  }
  beforeEach(() => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: { ...staff, role: "ADMIN" } }));
  const mount = (u: User, onSaved = vi.fn(), onChanged = vi.fn()) =>
    render(<ToastProvider><EditUser u={u} onClose={() => undefined} onSaved={onSaved} onChanged={onChanged} /></ToastProvider>);

  it("a doctor's account and doctor profile are edited in one dialog; only the changed part is sent", async () => {
    stub();
    const onSaved = vi.fn();
    mount(doctorUser, onSaved);
    expect(screen.getByRole("region", { name: "Compte" })).toBeTruthy();
    const profile = await screen.findByRole("region", { name: "Profil médecin" });
    const spec = within(profile).getByLabelText("Spécialité") as HTMLInputElement;
    await waitFor(() => expect(spec.value).toBe("Médecine générale"));
    await userEvent.clear(spec);
    await userEvent.type(spec, "Cardiologie");
    await userEvent.click(screen.getByTestId("save-user"));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    const writes = calls.filter((c) => c.method !== "GET");
    expect(writes).toEqual([{ url: expect.stringMatching(/\/api\/v1\/doctors\/d1$/), method: "PUT", body: { specialty: "Cardiologie", appointmentDurationMinutes: 30 } }]);
  });

  it("changing only the account sends only PATCH /users/{id}", async () => {
    stub();
    const onSaved = vi.fn();
    mount(doctorUser, onSaved);
    await screen.findByDisplayValue("Médecine générale");
    const first = screen.getByLabelText("Prénom");
    await userEvent.clear(first);
    await userEvent.type(first, "Amin");
    await userEvent.click(screen.getByTestId("save-user"));
    await waitFor(() => expect(onSaved).toHaveBeenCalled());
    const writes = calls.filter((c) => c.method !== "GET");
    expect(writes).toHaveLength(1);
    expect(writes[0]).toMatchObject({ method: "PATCH", body: { firstName: "Amin", lastName: "Testeur", phone: null } });
    expect(writes[0].url).toMatch(/\/api\/v1\/users\/d1$/);
  });

  it("if the doctor part fails after the account part, says so, keeps the dialog and refreshes the list", async () => {
    stub(true);
    const onSaved = vi.fn();
    const onChanged = vi.fn();
    mount(doctorUser, onSaved, onChanged);
    await screen.findByDisplayValue("Médecine générale");
    await userEvent.type(screen.getByLabelText("Prénom"), "e");
    await userEvent.type(screen.getByLabelText("Spécialité"), " et sport");
    await userEvent.click(screen.getByTestId("save-user"));
    expect((await screen.findByRole("alert")).textContent).toContain("Le compte est enregistré, mais pas le profil médecin");
    expect(onSaved).not.toHaveBeenCalled();
    expect(onChanged).toHaveBeenCalled();
  });

  it("a secretary has no doctor section and no doctor request", async () => {
    stub();
    mount({ ...staff, role: "SECRETARY" });
    expect(screen.getByRole("region", { name: "Compte" })).toBeTruthy();
    expect(screen.queryByRole("region", { name: "Profil médecin" })).toBeNull();
    await act(async () => { await Promise.resolve(); });
    expect(calls.some((c) => c.url.includes("/doctors/"))).toBe(false);
  });

  it("the user list offers one explicit edit action, naming the doctor profile for doctors", async () => {
    vi.stubGlobal("fetch", vi.fn(() => json({ content: [doctorUser, { ...staff, id: "s2" }], page: 0, size: 20, totalElements: 2, totalPages: 1 })));
    render(<MemoryRouter><AuthProvider><ToastProvider><Users /></ToastProvider></AuthProvider></MemoryRouter>);
    expect(await screen.findByRole("button", { name: /Modifier · profil médecin/ })).toBeTruthy();
    expect(screen.getAllByRole("button", { name: /^Modifier/ })).toHaveLength(2);
    expect(screen.queryByRole("button", { name: /^Médecin$/ })).toBeNull();
  });
});

describe("batch 5: patient file number first (OBS-19)", () => {
  beforeEach(() => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: { ...staff, role: "ADMIN" } }));

  it("each candidate starts with its file number; the same fields as before are still shown", async () => {
    const candidate = { id: "f3", fileNumber: "P-000003", firstName: "Lina", lastName: "Testeur", birthDate: "1991-05-06", maskedEmail: "p***@test.local", active: true, linked: false };
    const pending = { requestId: "r1", reason: "AMBIGUOUS_MATCH", createdAt: "2026-11-28T14:24:00Z", account: { userId: "u9", firstName: "Lina", lastName: "Testeur", birthDate: "1991-05-06", maskedEmail: "p***@test.local" }, candidates: [candidate] };
    vi.stubGlobal("fetch", vi.fn(() => json({ content: [pending], page: 0, size: 20, totalElements: 1, totalPages: 1 })));
    render(<MemoryRouter><ToastProvider><PatientLinks /></ToastProvider></MemoryRouter>);
    await userEvent.click(await screen.findByRole("button", { name: /Traiter/ }));
    const button = screen.getByTestId("link-candidate");
    const badge = button.querySelector(".file-no")!;
    expect(badge.textContent).toBe("Dossier P-000003");
    expect(button.firstElementChild!.firstElementChild).toBe(badge);
    expect(button.textContent).toContain("TESTEUR Lina");
    expect(button.textContent).toContain("6 mai 1991");
    expect(button.textContent).toContain("p***@test.local");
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
