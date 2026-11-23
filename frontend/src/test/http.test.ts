import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ApiError, http, onHttpEvent, type HttpEvent } from "../services/http";
import { download, fileNameFrom } from "../services/download";
import { getSession, setSession } from "../services/session";
import { messageFor } from "../services/errors";
import type { User } from "../types/domain";

const user: User = {
  id: "u1", email: "a@b.tn", firstName: "A", lastName: "B", role: "PATIENT", phone: null, phoneVerified: false, emailVerified: true,
  enabled: true, mustChangePassword: false, passwordSet: true, createdAt: "2026-11-01T00:00:00Z",
};
const problem = (status: number, body: object, headers: Record<string, string> = {}) =>
  Promise.resolve(new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/problem+json", ...headers } }));

beforeEach(() => setSession({ accessToken: "tok-123", expiresAt: new Date(Date.now() + 3_600_000).toISOString(), user }));
afterEach(() => vi.unstubAllGlobals());

describe("http() against the backend contract (G-01 … G-04)", () => {
  it("calls /api/v1 with the Bearer token, no cookies and no X-Requested-With", async () => {
    const f = vi.fn(() => Promise.resolve(new Response("[]", { status: 200 })));
    vi.stubGlobal("fetch", f);
    await http("/doctors");
    const [url, init] = f.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe("http://localhost:8080/api/v1/doctors");
    const headers = init.headers as Record<string, string>;
    expect(headers.Authorization).toBe("Bearer tok-123");
    expect(headers["X-Requested-With"]).toBeUndefined();
    expect(init.credentials).toBeUndefined();
  });

  it("turns the errors array of a VALIDATION_FAILED into field messages", async () => {
    vi.stubGlobal("fetch", () => problem(400, { status: 400, code: "VALIDATION_FAILED", detail: "Request validation failed.", errors: [{ field: "password", message: "too short" }] }));
    const err = (await http("/auth/register", { body: {}, auth: false }).catch((e) => e)) as ApiError;
    expect(err).toBeInstanceOf(ApiError);
    expect(err.code).toBe("VALIDATION_FAILED");
    expect(err.fieldErrors).toEqual({ password: "too short" });
  });

  it("keeps special body fields and reads Retry-After", async () => {
    vi.stubGlobal("fetch", () => problem(409, { code: "ONLINE_PAYMENT_IN_PROGRESS" }, { "Retry-After": "120" }));
    const err = (await http("/invoices/x/payments", { body: {} }).catch((e) => e)) as ApiError;
    expect(err.retryAfter).toBe(120);
    expect(messageFor(err)).toContain("2 min");
    vi.stubGlobal("fetch", () => problem(409, { code: "CANCELLATION_TOO_LATE", cancellableUntil: "2026-12-09T08:00:00Z" }));
    const late = (await http("/appointments/x/status", { method: "PATCH", body: {} }).catch((e) => e)) as ApiError;
    expect(messageFor(late)).toMatch(/limite : 9 déc\. 2026 à 09:00/); // shown in Tunis time
  });

  it("401 ends the session and emits session-ended; 403 PASSWORD_CHANGE_REQUIRED emits its event", async () => {
    const events: HttpEvent[] = [];
    const off = onHttpEvent((e) => events.push(e));
    vi.stubGlobal("fetch", () => problem(401, { code: "UNAUTHENTICATED" }));
    await http("/users/me").catch(() => undefined);
    expect(getSession()).toBeNull();
    expect(sessionStorage.getItem("cabinet.session")).toBeNull();
    setSession({ accessToken: "t", expiresAt: new Date(Date.now() + 60_000).toISOString(), user });
    vi.stubGlobal("fetch", () => problem(403, { code: "PASSWORD_CHANGE_REQUIRED" }));
    await http("/doctors").catch(() => undefined);
    off();
    expect(events).toEqual(["session-ended", "password-change-required"]);
  });

  it("a wrong password on login does not count as an ended session", async () => {
    const events: HttpEvent[] = [];
    const off = onHttpEvent((e) => events.push(e));
    vi.stubGlobal("fetch", () => problem(401, { code: "INVALID_CREDENTIALS" }));
    const err = (await http("/auth/login", { body: {}, auth: false }).catch((e) => e)) as ApiError;
    off();
    expect(err.code).toBe("INVALID_CREDENTIALS");
    expect(events).toEqual([]);
    expect(messageFor(err)).toContain("temporairement bloqué");
  });
});

describe("session (G-03)", () => {
  it("lives in sessionStorage and is dropped once expired", () => {
    expect(JSON.parse(sessionStorage.getItem("cabinet.session")!).accessToken).toBe("tok-123");
    expect(localStorage.length).toBe(0);
    setSession({ accessToken: "old", expiresAt: new Date(Date.now() - 1000).toISOString(), user });
    expect(getSession()).toBeNull();
  });
});

describe("downloads (G-31)", () => {
  it("fetch with the Authorization header, never with the token in the URL", async () => {
    const f = vi.fn(() => Promise.resolve(new Response(new Blob(["%PDF"]), { status: 200, headers: { "Content-Disposition": 'attachment; filename="facture-F-2026-000001.pdf"' } })));
    vi.stubGlobal("fetch", f);
    const created = vi.fn(() => "blob:x");
    vi.stubGlobal("URL", Object.assign(Object.create(URL), { createObjectURL: created, revokeObjectURL: vi.fn() }));
    await download("/invoices/1/pdf");
    const [url, init] = f.mock.calls[0] as unknown as [string, RequestInit];
    expect(url).toBe("http://localhost:8080/api/v1/invoices/1/pdf");
    expect(url).not.toContain("tok-123");
    expect((init.headers as Record<string, string>).Authorization).toBe("Bearer tok-123");
    expect(created).toHaveBeenCalled();
  });
  it("reads the file name of Content-Disposition (RFC 5987 form first)", () => {
    expect(fileNameFrom('attachment; filename="a.pdf"')).toBe("a.pdf");
    expect(fileNameFrom("attachment; filename=\"x.csv\"; filename*=UTF-8''statistiques-%C3%A9t%C3%A9.csv")).toBe("statistiques-été.csv");
    expect(fileNameFrom(null)).toBeUndefined();
  });
});
