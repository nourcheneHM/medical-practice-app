import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter, Route, Routes } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { passwordRules } from "../components/forms";
import { Account, ChangePassword } from "../pages/account/Account";
import { COMMON_SPECIALTIES, SpecialtyField, specialtySuggestions } from "../components/SpecialtyField";
import { Assignments, LinkComparison, PatientLinks } from "../pages/admin/PatientAdmin";
import { AuditLog } from "../pages/admin/AdminPages";
import { RoleChangeSummary } from "../pages/admin/Users";
import { AUDIT_TARGET } from "../i18n/labels";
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

  /** /reset-password/check answers `check()`, /reset-password answers `reset()`; every call is recorded. */
  function route(check: () => Promise<Response>, reset: () => Promise<Response>) {
    const calls: { url: string; body: unknown }[] = [];
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      calls.push({ url: String(url), body: init?.body ? JSON.parse(String(init.body)) : undefined });
      return String(url).endsWith("/reset-password/check") ? check() : reset();
    }));
    return calls;
  }
  const noContent = () => Promise.resolve(new Response(null, { status: 204 }));
  const invalid = () => json({ status: 400, code: "INVALID_TOKEN" }, 400);

  it("a link refused at submission replaces the form; the set-up wording explains how to get a new link", async () => {
    route(noContent, invalid);
    mountReset("?token=used&setup=1");
    await userEvent.type(await screen.findByLabelText("Nouveau mot de passe"), "Abcdefgh12");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "Abcdefgh12");
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect(await screen.findByTestId("invalid-link")).toBeTruthy();
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
    expect(screen.getByTestId("invalid-link").textContent).toContain("création de compte est valable 24 heures");
  });

  it("other errors keep the form with their message; a valid link still succeeds", async () => {
    let answer = () => json({ status: 400, code: "VALIDATION_FAILED", errors: [{ field: "newPassword", message: "trop faible" }] }, 400);
    route(noContent, () => answer());
    mountReset("?token=fresh");
    await userEvent.type(await screen.findByLabelText("Nouveau mot de passe"), "Abcdefgh12");
    await userEvent.type(screen.getByLabelText("Confirmez le mot de passe"), "Abcdefgh12");
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect((await screen.findByRole("alert")).textContent).toBe("trop faible");
    expect(screen.getByLabelText("Nouveau mot de passe")).toBeTruthy();
    answer = noContent;
    await userEvent.click(screen.getByRole("button", { name: "Enregistrer" }));
    expect(await screen.findByText(/Vous avez été déconnecté de tous vos appareils/)).toBeTruthy();
  });

  it("B1: the link is checked when the page opens; an unusable link never shows the form", async () => {
    const calls = route(invalid, noContent);
    mountReset("?token=used");
    expect(screen.getByRole("status").textContent).toContain("Vérification du lien");
    expect(await screen.findByTestId("invalid-link")).toBeTruthy();
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
    expect(calls).toEqual([{ url: expect.stringMatching(/\/api\/v1\/auth\/reset-password\/check$/), body: { token: "used" } }]);
  });

  it("B1: a usable link shows the form after the check, which is made once and consumes nothing", async () => {
    const calls = route(noContent, noContent);
    mountReset("?token=fresh&setup=1");
    expect(await screen.findByLabelText("Nouveau mot de passe")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Définissez votre mot de passe" })).toBeTruthy();
    expect(calls.filter((c) => c.url.endsWith("/check"))).toHaveLength(1);
    expect(calls.some((c) => c.url.endsWith("/reset-password"))).toBe(false);
  });

  it.each([
    ["a network error", () => Promise.reject(new TypeError("Failed to fetch"))],
    ["a 500", () => json({ status: 500, code: "INTERNAL_ERROR" }, 500)],
    ["a 429", () => json({ status: 429, code: "TOO_MANY_REQUESTS" }, 429)],
  ] as [string, () => Promise<Response>][])("M1: after %s the form stays hidden; « Réessayer » checks again", async (_label, failure) => {
    let answer = failure;
    const calls = route(() => answer(), noContent);
    mountReset("?token=maybe");
    const box = await screen.findByTestId("link-unverified");
    expect(box.textContent).toContain("n'a pas pu être vérifié");
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
    expect(screen.queryByRole("button", { name: "Enregistrer" })).toBeNull();
    expect(screen.queryByTestId("invalid-link")).toBeNull();
    answer = noContent;
    await userEvent.click(within(box).getByRole("button", { name: "Réessayer" }));
    expect(await screen.findByLabelText("Nouveau mot de passe")).toBeTruthy();
    expect(calls.filter((c) => c.url.endsWith("/check"))).toHaveLength(2);
    expect(calls.some((c) => c.url.endsWith("/reset-password"))).toBe(false);   // nothing submitted while unverified
  });

  it("M1: a retry that finds the link unusable shows « Lien non valide »", async () => {
    let answer: () => Promise<Response> = () => Promise.reject(new TypeError("Failed to fetch"));
    route(() => answer(), noContent);
    mountReset("?token=maybe");
    await screen.findByTestId("link-unverified");
    answer = invalid;
    await userEvent.click(screen.getByRole("button", { name: "Réessayer" }));
    expect(await screen.findByTestId("invalid-link")).toBeTruthy();
  });

  it("L1: a malformed token (VALIDATION_FAILED) gets the same generic « Lien non valide » state", async () => {
    route(() => json({ status: 400, code: "VALIDATION_FAILED", errors: [{ field: "token", message: "size must be between 0 and 128" }] }, 400), noContent);
    mountReset(`?token=${"x".repeat(200)}`);
    const panel = await screen.findByTestId("invalid-link");
    expect(screen.getByRole("heading", { name: "Lien non valide" })).toBeTruthy();
    expect(panel.textContent).not.toContain("128");
    expect(panel.textContent).not.toContain("size");
    expect(screen.queryByLabelText("Nouveau mot de passe")).toBeNull();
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
    expect(screen.queryByTestId("password-rules")).toBeNull();   // shown once the new password is being typed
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

describe("A4: confirmation before linking a patient account (OBS-19)", () => {
  const admin: User = { ...base, id: "a1", firstName: "Admin", role: "ADMIN" };
  const account = { userId: "u9", firstName: "Lina", lastName: "Testeur", birthDate: "1991-05-06", maskedEmail: "p***@test.local" };
  const candidate = { id: "f3", fileNumber: "P-000003", firstName: "Lina", lastName: "TESTEUR", birthDate: "1991-05-06", maskedEmail: "l***@test.local", active: true, linked: false };
  const other = { ...candidate, id: "f7", fileNumber: "P-000007", firstName: "Léna", birthDate: "1990-01-01" };
  let calls: { url: string; method: string; body: unknown }[];
  let linkAnswer: () => Promise<Response>;

  beforeEach(() => {
    login(admin);
    calls = [];
    linkAnswer = () => json(candidate);
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url: String(url), method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      if (String(url).includes("/patient-links/u9/link")) return linkAnswer();
      if (String(url).includes("/patient-links")) return json({ content: [{ requestId: "r1", reason: "AMBIGUOUS_MATCH", createdAt: "2026-11-28T14:24:00Z", account, candidates: [candidate, other] }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
      return json(admin);
    }));
  });
  const links = () => calls.filter((c) => c.method === "POST");
  const open = async () => {
    render(<MemoryRouter><ToastProvider><PatientLinks /></ToastProvider></MemoryRouter>);
    await userEvent.click(await screen.findByRole("button", { name: /Traiter/ }));
  };

  it("indicators compare names (case and accents ignored) and birth dates", () => {
    const { unmount } = render(<LinkComparison account={account} file={candidate} />);
    expect(screen.getByTestId("name-match").textContent).toContain("identiques");
    expect(screen.getByTestId("birth-match").textContent).toContain("identique");
    unmount();
    render(<LinkComparison account={{ ...account, birthDate: null }} file={other} />);
    expect(screen.getByTestId("name-match").textContent).toContain("différents");
    expect(screen.getByTestId("birth-match").textContent).toContain("non renseignée sur le compte");
  });

  it("clicking a file only opens the side-by-side comparison; « Annuler » links nothing", async () => {
    await open();
    await userEvent.click(screen.getAllByTestId("link-candidate")[1]);
    const dialog = screen.getByRole("dialog", { name: "Rattacher ce compte à ce dossier ?" });
    const cmp = within(dialog).getByTestId("link-comparison");
    expect(cmp.textContent).toContain("Compte en attente");
    expect(cmp.textContent).toContain("Dossier P-000007");
    expect(cmp.textContent).toContain("p***@test.local");
    expect(cmp.textContent).toContain("6 mai 1991");
    expect(within(dialog).getByTestId("birth-match").textContent).toContain("différente");
    await userEvent.click(within(dialog).getByRole("button", { name: "Annuler" }));
    expect(screen.queryByRole("dialog", { name: "Rattacher ce compte à ce dossier ?" })).toBeNull();
    expect(links()).toHaveLength(0);
  });

  it("confirming sends exactly one link request for the chosen file", async () => {
    await open();
    await userEvent.click(screen.getAllByTestId("link-candidate")[0]);
    await userEvent.click(screen.getByRole("button", { name: "Rattacher au dossier P-000003" }));
    await vi.waitFor(() => expect(links()).toHaveLength(1));
    expect(links()[0].url).toMatch(/\/patient-links\/u9\/link$/);
    expect(links()[0].body).toEqual({ patientId: "f3" });
  });

  it("a refused link closes the confirmation and keeps the case open", async () => {
    linkAnswer = () => json({ status: 409, code: "PATIENT_ALREADY_LINKED" }, 409);
    await open();
    await userEvent.click(screen.getAllByTestId("link-candidate")[0]);
    await userEvent.click(screen.getByRole("button", { name: "Rattacher au dossier P-000003" }));
    await vi.waitFor(() => expect(screen.queryByRole("dialog", { name: "Rattacher ce compte à ce dossier ?" })).toBeNull());
    expect(screen.getByRole("dialog", { name: /Rattacher le compte de Lina Testeur/ })).toBeTruthy();
  });
});

describe("B2: role changes in the audit log (OBS-08)", () => {
  it("the audit log offers and names the new item; the role dialog says the change is recorded", async () => {
    expect(AUDIT_TARGET.USER_ROLE).toBe("Rôle utilisateur");
    login({ ...base, id: "a1", role: "ADMIN" });
    vi.stubGlobal("fetch", vi.fn((url: string) => json(String(url).includes("/audit")
      ? { content: [{ id: 1, occurredAt: "2026-11-30T10:00:00Z", actorId: "a1", actorRole: "ADMIN", action: "UPDATE", targetType: "USER_ROLE", targetId: "s1", patientId: null }], page: 0, size: 50, totalElements: 1 }
      : base)));
    render(<MemoryRouter><ToastProvider><AuditLog /></ToastProvider></MemoryRouter>);
    expect(within(screen.getByLabelText("Élément")).getByRole("option", { name: "Rôle utilisateur" })).toBeTruthy();
    expect(await screen.findByText("Rôle utilisateur", { selector: "td, td *" })).toBeTruthy();
    render(<RoleChangeSummary user={{ ...base, id: "s1" }} to="DOCTOR" />);
    expect(screen.getByTestId("role-change-summary").textContent).toContain("enregistré dans le journal d'audit");
  });
});

describe("B3: no e-mail in the assignment workflow (OBS-19)", () => {
  const admin: User = { ...base, id: "a1", firstName: "Admin", role: "ADMIN" };
  const smaller = { id: "f3", fileNumber: "P-000003", firstName: "Lina", lastName: "Testeur", birthDate: "1991-05-06", active: true };
  const withEmail = { ...smaller, maskedEmail: "l***@test.local", linked: false };
  let urls: string[];
  beforeEach(() => {
    login(admin);
    urls = [];
    vi.stubGlobal("fetch", vi.fn((url: string) => {
      const u = String(url);
      urls.push(u);
      if (u.includes("/assignments/patients")) return json({ content: [smaller], page: 0, size: 8, totalElements: 1, totalPages: 1 });
      if (u.includes("/admin/patients")) return json({ content: [withEmail], page: 0, size: 8, totalElements: 1, totalPages: 1 });
      if (u.includes("/assignments")) return json({ content: [{ id: "as1", doctor: { id: "d1", firstName: "Amine", lastName: "Testeur" }, patient: smaller, active: true, assignedAt: "2026-11-29T10:00:00Z", assignedBy: "a1", revokedAt: null, revokedBy: null }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
      if (u.endsWith("/doctors")) return json([{ id: "d1", firstName: "Amine", lastName: "Testeur", specialty: null, appointmentDurationMinutes: 30 }]);
      if (u.includes("/patient-links")) return json({ content: [{ requestId: "r1", reason: "AMBIGUOUS_MATCH", createdAt: "2026-11-28T14:24:00Z", account: { userId: "u9", firstName: "Lina", lastName: "Testeur", birthDate: "1991-05-06", maskedEmail: "p***@test.local" }, candidates: [] }], page: 0, size: 20, totalElements: 1, totalPages: 1 });
      return json(admin);
    }));
  });

  it("the assignment list and the assignment patient search show no e-mail", async () => {
    render(<MemoryRouter><ToastProvider><Assignments /></ToastProvider></MemoryRouter>);
    expect(await screen.findByText("P-000003")).toBeTruthy();
    await userEvent.click(screen.getByRole("button", { name: /Attribuer un patient/ }));
    const dialog = screen.getByRole("dialog", { name: "Attribuer un patient à un médecin" });
    await userEvent.type(within(dialog).getByPlaceholderText("Nom ou n° de dossier"), "Testeur");
    const pick = await within(dialog).findByTestId("patient-pick");
    expect(pick.textContent).toContain("P-000003");
    expect(pick.textContent).not.toContain("@");
    expect(urls.some((u) => u.includes("/assignments/patients?"))).toBe(true);
    expect(urls.some((u) => u.includes("/admin/patients"))).toBe(false);
    expect(document.body.textContent).not.toContain("@test.local");
  });

  it("the linking search still uses /admin/patients and shows the masked e-mail", async () => {
    render(<MemoryRouter><ToastProvider><PatientLinks /></ToastProvider></MemoryRouter>);
    await userEvent.click(await screen.findByRole("button", { name: /Traiter/ }));
    await userEvent.type(screen.getByPlaceholderText("Nom ou n° de dossier"), "Testeur");
    const pick = await screen.findByTestId("patient-pick");
    expect(pick.textContent).toContain("l***@test.local");
    expect(urls.some((u) => u.includes("/admin/patients?"))).toBe(true);
    expect(urls.some((u) => u.includes("/assignments/patients"))).toBe(false);
  });
});
