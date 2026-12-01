import { useEffect, useState } from "react";
import { NavLink, Outlet, Link, useLocation } from "react-router-dom";
import { LogOut, Menu, Siren, X } from "lucide-react";
import { useAuth, homeFor } from "../contexts/AuthContext";
import { LogoutAction } from "../components/forms";
import { PracticePhone } from "../components/ui";
import { LogoMark } from "../components/Logo";
import { HOME_SECTIONS } from "../pages/public/Home";
import { config } from "../config";

/**
 * Public site (home, login, registration, links received by e-mail, privacy): top bar. Since OBS-28 a signed-in patient
 * works in the sidebar shell (AppLayout) like the staff; here a signed-in user only gets a way back to their space.
 */
export function PortalLayout() {
  const { user } = useAuth();
  const location = useLocation();
  const [open, setOpen] = useState(false);

  // The small-screen menu closes on every navigation.
  useEffect(() => setOpen(false), [location.pathname, location.hash]);

  return (
    <>
      <header className="pub-head">
        <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? "Fermer le menu" : "Ouvrir le menu"} aria-expanded={open} aria-controls="pub-nav">
          {open ? <X size={18} /> : <Menu size={18} />}
        </button>
        <Link to={user ? homeFor(user.role) : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><LogoMark /></div>CabinetCare
        </Link>
        <nav id="pub-nav" aria-label="Menu principal" className={open ? "open" : undefined}>
          <NavLink to="/" end>Accueil</NavLink>
          {HOME_SECTIONS.map((s) => <Link key={s.id} to={{ pathname: "/", hash: `#${s.id}` }}>{s.label}</Link>)}
        </nav>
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
        <div className="pub-foot-grid">
          <div className="pub-foot-brand">
            <div className="brand"><div className="logo"><LogoMark /></div>CabinetCare</div>
            <p>Prise de rendez-vous, dossier patient, rappels et facturation du cabinet médical.</p>
          </div>
          <nav aria-label="Liens du site">
            <h2>Navigation</h2>
            <Link to="/">Accueil</Link>
            {HOME_SECTIONS.map((s) => <Link key={s.id} to={{ pathname: "/", hash: `#${s.id}` }}>{s.label}</Link>)}
          </nav>
          <nav aria-label="Votre compte">
            <h2>Votre compte</h2>
            {user ? <Link to={homeFor(user.role)}>{user.role === "PATIENT" ? "Mon espace" : "Espace professionnel"}</Link> : (
              <>
                <Link to="/login">Se connecter</Link>
                <Link to="/register">Créer un compte</Link>
              </>
            )}
            <Link to="/privacy">Confidentialité</Link>
          </nav>
          <div>
            <h2>Contact</h2>
            {config.practicePhone && <p>Téléphone<PracticePhone prefix=" : " /></p>}
            <p className="pub-foot-urgent"><Siren size={15} aria-hidden="true" /> Urgence : SAMU 190</p>
          </div>
        </div>
        <div className="pub-foot-base">CabinetCare</div>
      </footer>
    </>
  );
}
