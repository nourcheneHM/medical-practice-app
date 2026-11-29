import { NavLink, Outlet, Link } from "react-router-dom";
import { LogOut, Plus } from "lucide-react";
import { useAuth, homeFor } from "../contexts/AuthContext";
import { LogoutAction } from "../components/forms";

/**
 * Public site (home, login, registration, links received by e-mail, privacy): top bar. Since OBS-28 a signed-in patient
 * works in the sidebar shell (AppLayout) like the staff; here a signed-in user only gets a way back to their space.
 */
export function PortalLayout() {
  const { user } = useAuth();

  return (
    <>
      <header className="pub-head">
        <Link to={user ? homeFor(user.role) : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><Plus size={18} strokeWidth={3} /></div>CabinetCare
        </Link>
        <nav aria-label="Menu principal"><NavLink to="/" end>Accueil</NavLink></nav>
        {user ? (
          <div className="row">
            <Link to={homeFor(user.role)} className="btn secondary small">{user.role === "PATIENT" ? "Mon espace" : "Espace professionnel"}</Link>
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
