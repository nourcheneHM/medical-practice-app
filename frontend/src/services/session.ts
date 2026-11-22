import type { Session, User } from "../types/domain";
import { isMock } from "../config";

/**
 * Current session. The access token lives in memory only (never in localStorage, which any injected script could read).
 * The refresh token is an httpOnly cookie set by the backend: JavaScript never sees it.
 * Mock mode keeps the session in sessionStorage so a page reload does not log you out while developing.
 */
let current: Session | null = null;
const listeners = new Set<(s: Session | null) => void>();
const MOCK_KEY = "cabinet-mock-session";

if (isMock) {
  try {
    const saved = sessionStorage.getItem(MOCK_KEY);
    if (saved) current = JSON.parse(saved) as Session;
  } catch {
    current = null;
  }
}

export function getSession(): Session | null {
  return current;
}

export function getUser(): User | null {
  return current?.user ?? null;
}

export function setSession(s: Session | null) {
  current = s;
  if (isMock) {
    try {
      if (s) sessionStorage.setItem(MOCK_KEY, JSON.stringify(s));
      else sessionStorage.removeItem(MOCK_KEY);
    } catch {
      /* storage unavailable: session stays in memory */
    }
  }
  listeners.forEach((l) => l(s));
}

export function onSessionChange(listener: (s: Session | null) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}
