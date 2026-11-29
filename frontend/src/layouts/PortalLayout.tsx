import { useEffect, useState, type ReactNode } from "react";
import { NavLink, Outlet, Link, useLocation } from "react-router-dom";
import { CalendarDays, CalendarPlus, FileHeart, LayoutDashboard, LogOut, Menu, Plus, Receipt, UserCircle, UserRound, X } from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { LogoutAction } from "../components/forms";

const s = 16;
/**
 * Patient menu (OBS-10, OBS-12): same pattern as the staff menu (icon + label, the same icons for the same kind of
 * screen), ending with the two account entries, « Mes coordonnées » (patient file) and « Mon compte » (login account).
 */
export const PATIENT_NAV: { to: string; label: string; icon: ReactNode; end?: boolean }[] = [
  { to: "/patient", label: "Accueil", icon: <LayoutDashboard size={s} />, end: true },
  { to: "/patient/book", label: "Prendre rendez-vous", icon: <CalendarPlus size={s} /> },
  { to: "/patient/appointments", label: "Mes rendez-vous", icon: <CalendarDays size={s} /> },
  { to: "/patient/health", label: "Mon dossier médical", icon: <FileHeart size={s} /> },
  { to: "/patient/invoices", label: "Mes factures", icon: <Receipt size={s} /> },
  { to: "/patient/profile", label: "Mes coordonnées", icon: <UserRound size={s} /> },
  { to: "/account", label: "Mon compte", icon: <UserCircle size={s} /> },
];

/** Public site and patient portal: top navigation. */
export function PortalLayout() {
  const { user } = useAuth();
  const patient = user?.role === "PATIENT";
  const { pathname } = useLocation();
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [pathname]);

  return (
    <>
      <header className="pub-head">
        <Link to={patient ? "/patient" : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><Plus size={18} strokeWidth={3} /></div>CabinetCare
        </Link>
        {patient && (
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? "Fermer le menu" : "Ouvrir le menu"} aria-expanded={open}>{open ? <X size={18} /> : <Menu size={18} />}</button>
        )}
        <nav aria-label="Menu principal" className={open ? "open" : ""}>
          {patient ? (
            PATIENT_NAV.map((i) => <NavLink key={i.to} to={i.to} end={i.end}>{i.icon}{i.label}</NavLink>)
          ) : (
            <NavLink to="/" end>Accueil</NavLink>
          )}
        </nav>
        {user ? (
          <div className="row">
            {patient ? (
              <NavLink to="/account" className="person" style={{ color: "inherit", fontWeight: 500 }} title="Mon compte">
                <Avatar first={user.firstName} last={user.lastName} /> <span className="hide-sm">{user.firstName} {user.lastName}</span>
              </NavLink>
            ) : (
              <Link to="/app" className="btn secondary small">Espace professionnel</Link>
            )}
            <LogoutAction render={(open) => <button className="iconbtn" onClick={open} aria-label="Se déconnecter" title="Se déconnecter"><LogOut size={16} /></button>} />
          </div>
        ) : (
          <div className="row">
            <Link to="/login" className="btn secondary small">Se connecter</Link>
            <Link to="/register" className="btn small">Créer un compte</Link>
          </div>
        )}
      </header>
      <main id="main">
        <Outlet />
      </main>
      <footer className="pub-foot">
        <span>CabinetCare</span>
        <Link to="/privacy">Confidentialité</Link>
        <span>Urgence : SAMU 190</span>
      </footer>
    </>
  );
}
