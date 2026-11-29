import { useEffect, useState } from "react";
import { NavLink, Outlet, Link, useLocation } from "react-router-dom";
import { LogOut, Menu, Plus, X } from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { LogoutAction } from "../components/forms";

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
            <>
              <NavLink to="/patient" end>Accueil</NavLink>
              <NavLink to="/patient/book">Prendre rendez-vous</NavLink>
              <NavLink to="/patient/appointments">Mes rendez-vous</NavLink>
              <NavLink to="/patient/health">Mon dossier médical</NavLink>
              <NavLink to="/patient/invoices">Mes factures</NavLink>
              <NavLink to="/patient/profile">Mes coordonnées</NavLink>
            </>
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
