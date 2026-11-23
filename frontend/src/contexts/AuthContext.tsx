import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import { authApi, meApi } from "../services/api/account";
import { getSession, onSessionChange, setSession, updateUser } from "../services/session";
import { onHttpEvent } from "../services/http";
import type { Role, User } from "../types/domain";

interface AuthState {
  user: User | null;
  /** false until a stored session has been checked with GET /users/me on page load. */
  ready: boolean;
  login(email: string, password: string): Promise<User>;
  logout(): void;
  /** Reloads the account (after a profile change or a phone verification). */
  refresh(): Promise<void>;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const navigate = useNavigate();
  const location = useLocation();
  const [user, setUser] = useState<User | null>(getSession()?.user ?? null);
  const [ready, setReady] = useState(!getSession());

  useEffect(() => onSessionChange((s) => setUser(s?.user ?? null)), []);

  // Page load with a stored session: GET /users/me refreshes the user (401 drops the session in http.ts).
  useEffect(() => {
    if (!getSession()) return;
    meApi.get().then(updateUser).catch(() => undefined).finally(() => setReady(true));
  }, []);

  // 401 anywhere = session over; 403 PASSWORD_CHANGE_REQUIRED = forced change screen.
  useEffect(
    () =>
      onHttpEvent((e) => {
        if (e === "session-ended") navigate("/login", { replace: true, state: { from: location.pathname, expired: true } });
        else navigate("/account/password", { replace: true });
      }),
    [navigate, location.pathname],
  );

  const login = useCallback(async (email: string, password: string) => {
    const r = await authApi.login(email, password);
    setSession({ accessToken: r.accessToken, expiresAt: r.expiresAt, user: r.user });
    return r.user;
  }, []);
  const logout = useCallback(() => setSession(null), []);
  const refresh = useCallback(async () => updateUser(await meApi.get()), []);

  const value = useMemo(() => ({ user, ready, login, logout, refresh }), [user, ready, login, logout, refresh]);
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
