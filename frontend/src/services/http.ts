import { config } from "../config";
import { getSession, setSession } from "./session";
import type { Session } from "../types/domain";

/** Error of the API, built from the backend's application/problem+json body (RFC 9457). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly fieldErrors?: Record<string, string>;

  constructor(status: number, code: string, message: string, fieldErrors?: Record<string, string>) {
    super(message);
    this.status = status;
    this.code = code;
    this.fieldErrors = fieldErrors;
  }
}

interface RequestOptions {
  method?: string;
  body?: unknown;
  /** Send the access token (default true). */
  auth?: boolean;
  /** Override the token, e.g. a dev token for the assistant in mock mode. */
  token?: string;
  /** Internal: retry once after refreshing the session. */
  retried?: boolean;
}

export async function http<T>(path: string, opts: RequestOptions = {}): Promise<T> {
  const headers: Record<string, string> = { "X-Requested-With": "XMLHttpRequest" };
  if (opts.body !== undefined && !(opts.body instanceof FormData)) headers["Content-Type"] = "application/json";
  const token = opts.token ?? (opts.auth === false ? undefined : getSession()?.accessToken);
  if (token) headers.Authorization = `Bearer ${token}`;

  let res: Response;
  try {
    res = await fetch(config.apiUrl + path, {
      method: opts.method ?? (opts.body === undefined ? "GET" : "POST"),
      headers,
      credentials: "include", // the refresh cookie (httpOnly, path /api/auth)
      body: opts.body === undefined ? undefined : opts.body instanceof FormData ? opts.body : JSON.stringify(opts.body),
    });
  } catch {
    throw new ApiError(0, "NETWORK_ERROR", `The server does not answer (${config.apiUrl}). Is the backend running?`);
  }

  // Access token expired: refresh once, then replay the request.
  if (res.status === 401 && opts.auth !== false && !opts.token && !opts.retried && getSession()) {
    if (await refreshSession()) return http<T>(path, { ...opts, retried: true });
  }

  if (res.status === 204) return undefined as T;
  const text = await res.text();
  const data = text ? safeJson(text) : undefined;
  if (!res.ok) {
    const body = (data ?? {}) as { code?: string; detail?: string; title?: string; errors?: Record<string, string> };
    throw new ApiError(res.status, body.code ?? `HTTP_${res.status}`, body.detail ?? body.title ?? res.statusText, body.errors);
  }
  return data as T;
}

function safeJson(text: string): unknown {
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

let refreshing: Promise<boolean> | null = null;

/** Exchanges the refresh cookie for a new access token. Concurrent callers share one request. */
export function refreshSession(): Promise<boolean> {
  refreshing ??= (async () => {
    try {
      const r = await http<{ accessToken: string; expiresIn: number; user: Session["user"] }>("/api/auth/refresh", {
        method: "POST",
        auth: false,
        retried: true,
      });
      setSession({ accessToken: r.accessToken, expiresIn: r.expiresIn, user: r.user });
      return true;
    } catch {
      setSession(null);
      return false;
    } finally {
      refreshing = null;
    }
  })();
  return refreshing;
}
