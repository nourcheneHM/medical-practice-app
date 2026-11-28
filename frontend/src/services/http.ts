import { config } from "../config";
import { getSession, setSession } from "./session";
import { t } from "../i18n";

/** Error built from the backend's problem+json body (api-conventions.md). Screens switch on `code`, never on the text. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  /** Field messages of a 400 VALIDATION_FAILED (`errors: [{field, message}]`). */
  readonly fieldErrors: Record<string, string>;
  /** The whole body, for the special fields: duplicateFileNumbers, conflictingAppointments, balance, reason, cancellableUntil. */
  readonly extra: Record<string, unknown>;
  /** Seconds from the Retry-After header (409 ONLINE_PAYMENT_IN_PROGRESS). */
  readonly retryAfter?: number;

  constructor(status: number, code: string, message: string, fieldErrors: Record<string, string> = {}, extra: Record<string, unknown> = {}, retryAfter?: number) {
    super(message);
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
    this.extra = extra;
    this.retryAfter = retryAfter;
  }
}

/** Events the application reacts to (AuthContext): the session ended (401), or a password change is required (403). */
export type HttpEvent = "session-ended" | "password-change-required";
const eventListeners = new Set<(e: HttpEvent) => void>();
export function onHttpEvent(l: (e: HttpEvent) => void): () => void {
  eventListeners.add(l);
  return () => eventListeners.delete(l);
}
const emit = (e: HttpEvent) => eventListeners.forEach((l) => l(e));

export type Query = Record<string, string | number | boolean | null | undefined>;

export interface RequestOptions {
  method?: "GET" | "POST" | "PUT" | "PATCH" | "DELETE";
  body?: unknown;
  query?: Query;
  /** Extra headers, e.g. Idempotency-Key for desk payments. Only the headers allowed by the backend CORS may be sent. */
  headers?: Record<string, string>;
  /** Send the Bearer token (default true). */
  auth?: boolean;
}

export function buildUrl(path: string, query?: Query): string {
  const params = new URLSearchParams();
  for (const [k, v] of Object.entries(query ?? {})) if (v !== undefined && v !== null && v !== "") params.set(k, String(v));
  const qs = params.toString();
  return `${config.apiBase}${path}${qs ? `?${qs}` : ""}`;
}

export function authHeader(): Record<string, string> {
  const token = getSession()?.accessToken;
  return token ? { Authorization: `Bearer ${token}` } : {};
}

/** Sends a request to /api/v1. No cookies and no custom headers: the backend CORS allows Authorization, Content-Type, Accept and Idempotency-Key only. */
export async function send(path: string, opts: RequestOptions = {}): Promise<Response> {
  const headers: Record<string, string> = { Accept: "application/json", ...(opts.auth === false ? {} : authHeader()), ...opts.headers };
  const isForm = opts.body instanceof FormData;
  if (opts.body !== undefined && !isForm) headers["Content-Type"] = "application/json";
  let res: Response;
  try {
    res = await fetch(buildUrl(path, opts.query), {
      method: opts.method ?? (opts.body === undefined ? "GET" : "POST"),
      headers,
      body: opts.body === undefined ? undefined : isForm ? (opts.body as FormData) : JSON.stringify(opts.body),
    });
  } catch {
    throw new ApiError(0, "NETWORK_ERROR", t("Le serveur ne répond pas."));
  }
  if (!res.ok) throw await toApiError(res, path, opts.auth !== false);
  return res;
}

/** JSON request; 202/204 and empty bodies resolve to undefined. */
export async function http<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const res = await send(path, opts);
  if (res.status === 204 || res.status === 202) return undefined as T;
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}

export async function toApiError(res: Response, path = "", authenticated = true): Promise<ApiError> {
  let body: Record<string, unknown> = {};
  try {
    const text = await res.text();
    body = text ? (JSON.parse(text) as Record<string, unknown>) : {};
  } catch {
    body = {};
  }
  const code = typeof body.code === "string" ? body.code : `HTTP_${res.status}`;
  const list = Array.isArray(body.errors) ? (body.errors as { field?: string; message?: string }[]) : [];
  const fieldErrors = Object.fromEntries(list.filter((e) => e.field).map((e) => [e.field!, e.message ?? ""]));
  const retry = Number(res.headers.get("Retry-After"));
  const err = new ApiError(res.status, code, String(body.detail ?? body.title ?? res.statusText), fieldErrors, body, Number.isFinite(retry) && retry > 0 ? retry : undefined);

  // 401 on an authenticated call = the session is over (expired, password changed elsewhere, account disabled).
  if (res.status === 401 && authenticated && !path.startsWith("/auth/login") && getSession()) {
    setSession(null);
    emit("session-ended");
  }
  if (res.status === 403 && code === "PASSWORD_CHANGE_REQUIRED") emit("password-change-required");
  return err;
}
