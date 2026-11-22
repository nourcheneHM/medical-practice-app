import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { api } from "../services/api";
import { getSession, onSessionChange } from "../services/session";
import type { Role, User } from "../types/domain";
import { isMock } from "../config";

interface AuthState {
  user: User | null;
  /** false until the session has been restored on page load (live mode refreshes from the httpOnly cookie). */
  ready: boolean;
  login(email: string, password: string): Promise<User>;
  logout(): Promise<void>;
  hasRole(...roles: Role[]): boolean;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [user, setUser] = useState<User | null>(getSession()?.user ?? null);
  const [ready, setReady] = useState(isMock);

  useEffect(() => onSessionChange((s) => setUser(s?.user ?? null)), []);

  useEffect(() => {
    if (isMock) return;
    api.restoreSession().finally(() => setReady(true));
  }, []);

  const login = useCallback(async (email: string, password: string) => (await api.login(email, password)).user, []);
  const logout = useCallback(() => api.logout(), []);
  const hasRole = useCallback((...roles: Role[]) => !!user && roles.includes(user.role), [user]);

  const value = useMemo(() => ({ user, ready, login, logout, hasRole }), [user, ready, login, logout, hasRole]);
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside <AuthProvider>");
  return ctx;
}

/** Where each role lands after login. */
export function homeFor(role: Role): string {
  return role === "PATIENT" ? "/patient" : "/app";
}
