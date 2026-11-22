import type { ReactNode } from "react";
import { Navigate, useLocation } from "react-router-dom";
import { useAuth, homeFor } from "../contexts/AuthContext";
import { Loading } from "../components/ui";
import type { Role } from "../types/domain";

/**
 * Hides pages from the wrong roles. This is for navigation only: the backend (and the mock) checks the role and the
 * ownership again on every request, so hiding a page is never the security barrier.
 */
export function RequireRole({ roles, children }: { roles: Role[]; children: ReactNode }) {
  const { user, ready } = useAuth();
  const location = useLocation();
  if (!ready) return <Loading label="Restoring your session…" />;
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname }} />;
  if (!roles.includes(user.role)) return <Navigate to={homeFor(user.role)} replace />;
  return <>{children}</>;
}

/** Pages for visitors only (login, register): a logged-in user goes to their home. */
export function GuestOnly({ children }: { children: ReactNode }) {
  const { user, ready } = useAuth();
  if (!ready) return <Loading />;
  if (user) return <Navigate to={homeFor(user.role)} replace />;
  return <>{children}</>;
}
