import type { ReactNode } from "react";
import { Navigate, useLocation } from "react-router-dom";
import { useAuth, homeFor } from "../contexts/AuthContext";
import { Loading } from "../components/ui";
import type { Role } from "../types/domain";
import { t } from "../i18n";

/**
 * Navigation only: the backend checks the role and the scope on every request, so hiding a page is never the protection.
 * A pending forced password change sends every page to /account/password.
 */
export function RequireRole({ roles, children }: { roles?: Role[]; children: ReactNode }) {
  const { user, ready } = useAuth();
  const location = useLocation();
  if (!ready) return <Loading label={t("Vérification de la session…")} />;
  if (!user) return <Navigate to="/login" replace state={{ from: location.pathname + location.search }} />;
  if (user.mustChangePassword && location.pathname !== "/account/password") return <Navigate to="/account/password" replace />;
  if (roles && !roles.includes(user.role)) return <Navigate to={homeFor(user.role)} replace />;
  return <>{children}</>;
}

/** Pages for visitors only (login, register): a logged-in user goes to their home. */
export function GuestOnly({ children }: { children: ReactNode }) {
  const { user, ready } = useAuth();
  if (!ready) return <Loading />;
  if (user) return <Navigate to={user.mustChangePassword ? "/account/password" : homeFor(user.role)} replace />;
  return <>{children}</>;
}
