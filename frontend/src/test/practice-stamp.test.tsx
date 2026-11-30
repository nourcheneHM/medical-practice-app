import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { MemoryRouter } from "react-router-dom";
import { AuthProvider } from "../contexts/AuthContext";
import { ToastProvider } from "../contexts/ToastContext";
import { PracticeStampCard, STAMP_MAX_BYTES, stampFileProblem } from "../pages/admin/PracticeStampCard";
import { AppRoutes } from "../routes/AppRoutes";
import { setSession } from "../services/session";
import type { User } from "../types/domain";

const HOUR = 3_600_000;
const base: User = {
  id: "a1", email: "admin@test.local", firstName: "Admin", lastName: "Testeur", role: "ADMIN", phone: null, phoneVerified: false,
  emailVerified: true, enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const stamp = { id: "s1", widthPx: 400, heightPx: 200, sizeBytes: 20480, uploadedAt: "2026-11-30T09:00:00Z", uploadedById: "a1", uploadedByName: "Admin Testeur" };
const json = (body: unknown, status = 200) => Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json" } }));
const PNG = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]);

let calls: { url: string; method: string; body: unknown }[];
function stub(active: boolean, onUpload?: () => Promise<Response>) {
  calls = [];
  let current = active;
  vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) => {
    const method = init?.method ?? "GET";
    calls.push({ url: String(url), method, body: init?.body });
    if (String(url).endsWith("/settings/stamp/image")) return current ? Promise.resolve(new Response(PNG, { status: 200, headers: { "Content-Type": "image/png" } })) : json({ code: "STAMP_NOT_SET" }, 404);
    if (String(url).endsWith("/settings/stamp") && method === "PUT") { current = true; return onUpload ? onUpload() : json(stamp, 201); }
    if (String(url).endsWith("/settings/stamp") && method === "DELETE") { current = false; return Promise.resolve(new Response(null, { status: 204 })); }
    if (String(url).endsWith("/settings/stamp")) return current ? json(stamp) : json({ status: 404, code: "STAMP_NOT_SET" }, 404);
    if (String(url).endsWith("/users/me")) return json(base);
    return json({ practiceName: null, practiceAddress: null, practicePhone: null, practiceTaxId: null, invoiceFooter: null });
  }));
}

beforeEach(() => {
  setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user: base });
  Object.assign(URL, { createObjectURL: vi.fn(() => "blob:stamp"), revokeObjectURL: vi.fn() });
});
afterEach(() => {
  vi.unstubAllGlobals();
  delete (URL as unknown as Record<string, unknown>).createObjectURL;
  delete (URL as unknown as Record<string, unknown>).revokeObjectURL;
});

const mount = () => render(<ToastProvider><PracticeStampCard /></ToastProvider>);
const file = (bytes: BlobPart[], name: string, type: string) => new File(bytes, name, { type });

describe("OBS-30: practice stamp card (admin)", () => {
  it("checks type and size before sending", () => {
    expect(stampFileProblem(file([PNG], "cachet.png", "image/png"))).toBeNull();
    expect(stampFileProblem(file([PNG], "cachet.jpg", "image/jpeg"))).toBeNull();
    expect(stampFileProblem(file(["<svg/>"], "cachet.svg", "image/svg+xml"))).toBe("Choisissez une image PNG ou JPEG.");
    expect(stampFileProblem(file([new Uint8Array(STAMP_MAX_BYTES + 1)], "big.png", "image/png"))).toBe("L'image dépasse 512 Ko.");
  });

  it("shows the active stamp and its details", async () => {
    stub(true);
    mount();
    expect(await screen.findByAltText("Cachet du cabinet actuel")).toBeTruthy();
    expect(screen.getByText("400 × 200 px")).toBeTruthy();
    expect(screen.getByText("Admin Testeur")).toBeTruthy();
    expect(screen.getByRole("button", { name: /Remplacer le cachet/ })).toBeTruthy();
    expect(calls.find((c) => c.url.endsWith("/settings/stamp/image"))!.url).toMatch(/\/api\/v1\/settings\/stamp\/image$/);
  });

  it("without a stamp, offers to add one; a wrong file is refused without any request", async () => {
    stub(false);
    mount();
    expect(await screen.findByText("Aucun cachet : les documents sont émis sans cachet.")).toBeTruthy();
    await waitFor(() => expect((screen.getByRole("button", { name: /Ajouter un cachet/ }) as HTMLButtonElement).disabled).toBe(false));
    fireEvent.change(screen.getByTestId("stamp-file"), { target: { files: [file(["<svg/>"], "x.svg", "image/svg+xml")] } });
    expect(screen.getByRole("alert").textContent).toBe("Choisissez une image PNG ou JPEG.");
    expect(calls.some((c) => c.method === "PUT")).toBe(false);
  });

  it("sends one multipart upload and shows the new stamp", async () => {
    stub(false);
    mount();
    await screen.findByText(/Aucun cachet/);
    fireEvent.change(screen.getByTestId("stamp-file"), { target: { files: [file([PNG], "cachet.png", "image/png")] } });
    expect(await screen.findByAltText("Cachet du cabinet actuel")).toBeTruthy();
    const puts = calls.filter((c) => c.method === "PUT");
    expect(puts).toHaveLength(1);
    expect(puts[0].body).toBeInstanceOf(FormData);
    expect((puts[0].body as FormData).get("file")).toBeInstanceOf(File);
  });

  it("shows the API's refusal", async () => {
    stub(false, () => json({ status: 400, code: "STAMP_FILE_INVALID", reason: "DIMENSIONS" }, 400));
    mount();
    await screen.findByText(/Aucun cachet/);
    fireEvent.change(screen.getByTestId("stamp-file"), { target: { files: [file([PNG], "petit.png", "image/png")] } });
    expect((await screen.findByRole("alert")).textContent).toBe("Image refusée : PNG ou JPEG lisible, de 50 à 2000 pixels de côté.");
  });

  it("retiring asks first, then sends DELETE", async () => {
    stub(true);
    mount();
    await userEvent.click(await screen.findByRole("button", { name: /Retirer le cachet/ }));
    expect(screen.getByRole("dialog", { name: "Retirer le cachet ?" }).textContent).toContain("gardent leur cachet");
    expect(calls.some((c) => c.method === "DELETE")).toBe(false);
    await userEvent.click(screen.getByTestId("confirm-action"));
    await waitFor(() => expect(calls.filter((c) => c.method === "DELETE")).toHaveLength(1));
    expect(await screen.findByText(/Aucun cachet/)).toBeTruthy();
  });

  it("a failed preview keeps the active stamp, its details and its actions", async () => {
    stub(true);
    const inner = globalThis.fetch as typeof fetch;
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) =>
      String(url).endsWith("/settings/stamp/image") ? json({ status: 500, code: "INTERNAL_ERROR" }, 500) : inner(url, init)));
    mount();
    expect(await screen.findByTestId("stamp-preview-unavailable")).toBeTruthy();
    expect(screen.getByText("Aperçu indisponible")).toBeTruthy();
    expect(screen.getByText("400 × 200 px")).toBeTruthy();
    expect(screen.getByText("Admin Testeur")).toBeTruthy();
    expect(screen.queryByText(/Aucun cachet/)).toBeNull();
    expect(screen.queryByAltText("Cachet du cabinet actuel")).toBeNull();
    expect((screen.getByRole("button", { name: /Remplacer le cachet/ }) as HTMLButtonElement).disabled).toBe(false);
    expect((screen.getByRole("button", { name: /Retirer le cachet/ }) as HTMLButtonElement).disabled).toBe(false);
  });

  it("when the details cannot be loaded, says so, offers a retry and never shows the empty state", async () => {
    stub(true);
    const inner = globalThis.fetch as typeof fetch;
    let failing = true;
    vi.stubGlobal("fetch", vi.fn((url: string, init?: RequestInit) =>
      failing && String(url).endsWith("/settings/stamp") ? json({ status: 500, code: "INTERNAL_ERROR" }, 500) : inner(url, init)));
    mount();
    const error = await screen.findByTestId("stamp-load-error");
    expect(error.textContent).toContain("Impossible de savoir si un cachet est enregistré");
    expect(screen.queryByText(/Aucun cachet/)).toBeNull();
    expect((screen.getByRole("button", { name: /Ajouter un cachet/ }) as HTMLButtonElement).disabled).toBe(true);
    failing = false;
    await userEvent.click(within(error).getByRole("button", { name: "Réessayer" }));
    expect(await screen.findByAltText("Cachet du cabinet actuel")).toBeTruthy();
    expect(screen.queryByTestId("stamp-load-error")).toBeNull();
  });

  it("only the administrator reaches the settings page", async () => {
    stub(true);
    for (const role of ["DOCTOR", "SECRETARY", "PATIENT"] as const) {
      const user = { ...base, id: `u-${role}`, role };
      setSession({ accessToken: "tok", expiresAt: new Date(Date.now() + HOUR).toISOString(), user });
      vi.stubGlobal("fetch", vi.fn(() => json(user)));
      const { unmount } = render(<MemoryRouter initialEntries={["/app/settings"]}><AuthProvider><ToastProvider><AppRoutes /></ToastProvider></AuthProvider></MemoryRouter>);
      await waitFor(() => expect(screen.queryByText("Cachet du cabinet")).toBeNull());
      expect(screen.queryByRole("heading", { name: "Paramètres du cabinet" })).toBeNull();
      unmount();
    }
  });
});
