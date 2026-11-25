import type { User } from "../types/domain";

/**
 * Current session (auth.md): `{accessToken, expiresAt, user}` kept in sessionStorage, so a reload keeps the session and
 * closing the tab ends it. Never localStorage, never a cookie, never a URL. There is no refresh token: when the token
 * expires (60 min) or the backend answers 401, the session is dropped and the user logs in again.
 */
export interface Session {
  accessToken: string;
  expiresAt: string;
  user: User;
}

const KEY = "cabinet.session";
const listeners = new Set<(s: Session | null) => void>();
let current: Session | null = read();

function read(): Session | null {
  try {
    const raw = sessionStorage.getItem(KEY);
    if (!raw) return null;
    const s = JSON.parse(raw) as Session;
    return s.accessToken && Date.parse(s.expiresAt) > Date.now() ? s : null;
  } catch {
    return null;
  }
}

export function getSession(): Session | null {
  if (current && Date.parse(current.expiresAt) <= Date.now()) setSession(null);
  return current;
}

export function getUser(): User | null {
  return getSession()?.user ?? null;
}

export function setSession(s: Session | null) {
  current = s;
  try {
    if (s) sessionStorage.setItem(KEY, JSON.stringify(s));
    else sessionStorage.removeItem(KEY);
  } catch {
    /* storage unavailable: the session stays in memory for this page */
  }
  listeners.forEach((l) => l(s));
}

/** Keeps the token, replaces the user (after GET /users/me or PUT /users/me). */
export function updateUser(user: User) {
  if (current) setSession({ ...current, user });
}

/** After PUT /users/me/password: the old token no longer works. */
export function replaceToken(accessToken: string, expiresAt: string) {
  if (current) setSession({ ...current, accessToken, expiresAt });
}

export function onSessionChange(listener: (s: Session | null) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
