import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { Prescriptions } from "../pages/patient/MyHealth";
import { PrescriptionsTab } from "../pages/staff/MedicalTabs";
import { setSession } from "../services/session";
import type { Prescription, User } from "../types/domain";

/** Printable prescriptions (2 Dec. 2026): who gets « Imprimer / télécharger », which PDF it opens, and printing. */

const HOUR = 3_600_000;
const user = (id: string, role: User["role"]): User => ({
  id, email: `${id}@test.local`, firstName: "Test", lastName: id, role, phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
});
const rx = (id: string, status: Prescription["status"], doctorId = "d1"): Prescription => ({
  id, consultationId: "c1", patientId: "p1", doctor: { id: doctorId, firstName: "Sami", lastName: "Ben Ali", specialty: null },
  issuedAt: "2026-12-02T09:30:00Z", items: [{ medication: "Amoxicilline 1 g", dosage: "1 comprimé", frequency: "2 fois par jour", duration: "7 jours", instructions: null }],
  status, cancelledAt: status === "CANCELLED" ? "2026-12-02T10:00:00Z" : null,
} as Prescription);
const page = (content: unknown[]) => ({ content, page: 0, size: 10, totalElements: content.length, totalPages: 1 });
const json = (body: unknown) => Promise.resolve(new Response(JSON.stringify(body), { status: 200, headers: { "Content-Type": "application/json" } }));
const pdf = () => Promise.resolve(new Response("%PDF-1.7\n%test\n", { status: 200, headers: { "Content-Type": "application/pdf", "Content-Disposition": 'attachment; filename="ordonnance-2026-12-02.pdf"' } }));

function stubFetch(list: Prescription[], me: User) {
  const fetchMock = vi.fn((url: string) => (String(url).includes("/pdf") ? pdf() : String(url).includes("/prescriptions") ? json(page(list)) : json(me)));
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}

beforeEach(() => {
  Object.assign(URL, { createObjectURL: vi.fn(() => "blob:preview"), revokeObjectURL: vi.fn() });
});
afterEach(() => {
  setSession(null);
  vi.unstubAllGlobals();
  delete (URL as unknown as Record<string, unknown>).createObjectURL;
  delete (URL as unknown as Record<string, unknown>).revokeObjectURL;
});

describe("patient", () => {
  const patient = user("pa1", "PATIENT");
  beforeEach(() => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: patient }));

  it("can print or download an active prescription, never a cancelled one", async () => {
    stubFetch([rx("r1", "ACTIVE"), rx("r2", "CANCELLED")], patient);
    render(<MemoryRouter><AuthProvider><ToastProvider><Prescriptions /></ToastProvider></AuthProvider></MemoryRouter>);
    const buttons = await screen.findAllByRole("button", { name: /Imprimer \/ télécharger/ });
    expect(buttons).toHaveLength(1);
    const cancelledCard = screen.getByText("Annulée").closest(".rx-card") as HTMLElement;
    expect(within(cancelledCard).queryByRole("button", { name: /Imprimer/ })).toBeNull();
  });

  it("opens the PDF of their own prescription, which can be printed", async () => {
    const fetchMock = stubFetch([rx("r1", "ACTIVE")], patient);
    render(<MemoryRouter><AuthProvider><ToastProvider><Prescriptions /></ToastProvider></AuthProvider></MemoryRouter>);
    await userEvent.click(await screen.findByRole("button", { name: /Imprimer \/ télécharger/ }));
    const frame = (await screen.findByTitle("Aperçu : ordonnance-2026-12-02.pdf")) as HTMLIFrameElement;
    expect(fetchMock.mock.calls.map(([u]) => String(u)).some((u) => u.endsWith("/api/v1/patients/me/prescriptions/r1/pdf"))).toBe(true);
    expect(screen.getByRole("dialog", { name: "Ordonnance du 2 déc. 2026" })).toBeTruthy();
    const print = vi.fn();
    Object.defineProperty(frame, "contentWindow", { value: { focus: vi.fn(), print }, configurable: true });
    await userEvent.click(screen.getByRole("button", { name: "Imprimer" }));
    expect(print).toHaveBeenCalledTimes(1);
    expect(screen.getByRole("button", { name: "Télécharger" })).toBeTruthy();
  });

  it("falls back to a new tab when the browser refuses to print the frame", async () => {
    stubFetch([rx("r1", "ACTIVE")], patient);
    const open = vi.fn();
    vi.stubGlobal("open", open);
    render(<MemoryRouter><AuthProvider><ToastProvider><Prescriptions /></ToastProvider></AuthProvider></MemoryRouter>);
    await userEvent.click(await screen.findByRole("button", { name: /Imprimer \/ télécharger/ }));
    const frame = (await screen.findByTitle("Aperçu : ordonnance-2026-12-02.pdf")) as HTMLIFrameElement;
    Object.defineProperty(frame, "contentWindow", { value: { focus: vi.fn(), print: () => { throw new Error("blocked"); } }, configurable: true });
    await userEvent.click(screen.getByRole("button", { name: "Imprimer" }));
    expect(open).toHaveBeenCalledWith("blob:preview", "_blank", "noopener");
  });
});

describe("doctor", () => {
  const doctor = user("d1", "DOCTOR");
  beforeEach(() => setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: doctor }));

  it("can print every prescription they see; only the author can cancel an active one", async () => {
    const fetchMock = stubFetch([rx("r1", "ACTIVE"), rx("r2", "CANCELLED"), rx("r3", "ACTIVE", "d2")], doctor);
    render(<MemoryRouter><AuthProvider><ToastProvider><PrescriptionsTab patientId="p1" /></ToastProvider></AuthProvider></MemoryRouter>);
    expect(await screen.findAllByRole("button", { name: /Imprimer \/ télécharger/ })).toHaveLength(3);
    expect(screen.getAllByRole("button", { name: "Annuler" })).toHaveLength(1);
    // the cancelled one opens too (watermarked « ANNULÉE » by the server), from the doctor's endpoint
    const cancelledCard = screen.getByText("Annulée").closest(".rx-card") as HTMLElement;
    await userEvent.click(within(cancelledCard).getByRole("button", { name: /Imprimer \/ télécharger/ }));
    await screen.findByTitle("Aperçu : ordonnance-2026-12-02.pdf");
    const urls = fetchMock.mock.calls.map(([u]) => String(u));
    expect(urls.some((u) => u.endsWith("/api/v1/prescriptions/r2/pdf"))).toBe(true);
    expect(urls.some((u) => u.includes("/patients/me/"))).toBe(false);
  });
});
