import { useEffect, useRef, useState } from "react";
import { NavLink, Outlet, Link, useLocation } from "react-router-dom";
import { LogOut, Menu, Siren, X } from "lucide-react";
import { useAuth, homeFor } from "../contexts/AuthContext";
import { LogoutAction } from "../components/forms";
import { PracticePhone } from "../components/ui";
import { LogoMark } from "../components/Logo";
import { HOME_SECTIONS } from "../pages/public/Home";
import { t } from "../i18n";
import { usePageFade } from "../hooks/motion";
import { LanguageSwitcher } from "../components/LanguageSwitcher";
import { ThemeToggle } from "../components/ThemeToggle";
import { HelpAssistant } from "../components/ai/HelpAssistant";
import { config } from "../config";

/**
 * Public site (home, login, registration, links received by e-mail, privacy): top bar. Since OBS-28 a signed-in patient
 * works in the sidebar shell (AppLayout) like the staff; here a signed-in user only gets a way back to their space.
 */
export function PortalLayout() {
  const { user } = useAuth();
  const location = useLocation();
  const main = useRef<HTMLElement>(null);
  usePageFade(main, location.pathname);
  const [open, setOpen] = useState(false);

  // The small-screen menu closes on every navigation.
  useEffect(() => setOpen(false), [location.pathname, location.hash]);

  return (
    <>
      <header className="pub-head">
        <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? t("Fermer le menu") : t("Ouvrir le menu")} aria-expanded={open} aria-controls="pub-nav">
          {open ? <X size={18} /> : <Menu size={18} />}
        </button>
        <Link to={user ? homeFor(user.role) : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><LogoMark /></div>{t("CabinetCare")}
        </Link>
        <nav id="pub-nav" aria-label={t("Menu principal")} className={open ? "open" : undefined}>
          <NavLink to="/" end>{t("Accueil")}</NavLink>
          {HOME_SECTIONS.map((s) => <Link key={s.id} to={{ pathname: "/", hash: `#${s.id}` }}>{t(s.label)}</Link>)}
          {/* Phones only (CSS): the header buttons do not fit there. */}
          {open && (user
            ? <Link to={homeFor(user.role)} className="menu-account">{user.role === "PATIENT" ? t("Mon espace") : t("Espace professionnel")}</Link>
            : <>
                <Link to="/login" className="menu-account">{t("Se connecter")}</Link>
                <Link to="/register" className="menu-account">{t("Créer un compte")}</Link>
              </>)}
        </nav>
        {user ? (
          <div className="row">
            <ThemeToggle />
            <LanguageSwitcher />
            <Link to={homeFor(user.role)} className="btn secondary small">{user.role === "PATIENT" ? t("Mon espace") : t("Espace professionnel")}</Link>
            <LogoutAction render={(open) => <button className="iconbtn" onClick={open} aria-label={t("Se déconnecter")} title={t("Se déconnecter")}><LogOut size={16} /></button>} />
          </div>
        ) : (
          <div className="row">
            <ThemeToggle />
            <LanguageSwitcher />
            <Link to="/login" className="btn secondary small">{t("Se connecter")}</Link>
            <Link to="/register" className="btn small">{t("Créer un compte")}</Link>
          </div>
        )}
      </header>
      <main id="main" ref={main}>
        <Outlet />
      </main>
      {config.assistantEnabled && <HelpAssistant />}
      <footer className="pub-foot">
        <div className="pub-foot-grid">
          <div className="pub-foot-brand">
            <div className="brand"><div className="logo"><LogoMark /></div>{t("CabinetCare")}</div>
            <p>{t("Prise de rendez-vous, dossier patient, rappels et facturation du cabinet CabinetCare.")}</p>
          </div>
          <nav aria-label={t("Liens du site")}>
            <h2>{t("Navigation")}</h2>
            <Link to="/">{t("Accueil")}</Link>
            {HOME_SECTIONS.map((s) => <Link key={s.id} to={{ pathname: "/", hash: `#${s.id}` }}>{t(s.label)}</Link>)}
          </nav>
          <nav aria-label={t("Votre compte")}>
            <h2>{t("Votre compte")}</h2>
            {user ? <Link to={homeFor(user.role)}>{user.role === "PATIENT" ? t("Mon espace") : t("Espace professionnel")}</Link> : (
              <>
                <Link to="/login">{t("Se connecter")}</Link>
                <Link to="/register">{t("Créer un compte")}</Link>
              </>
            )}
            <Link to="/privacy">{t("Confidentialité")}</Link>
          </nav>
          <div>
            <h2>{t("Contact")}</h2>
            {config.practicePhone && <p>{t("Téléphone")}<PracticePhone prefix=" : " /></p>}
            <p className="pub-foot-urgent"><Siren size={15} aria-hidden="true" /> {t("Urgence : SAMU 190")}</p>
          </div>
        </div>
        <div className="pub-foot-base">{t("CabinetCare")}</div>
      </footer>
    </>
  );
}
