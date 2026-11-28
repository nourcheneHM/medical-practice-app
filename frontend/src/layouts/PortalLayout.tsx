import { useEffect, useState } from "react";
import { NavLink, Outlet, Link, useLocation, useNavigate } from "react-router-dom";
import { LogOut, Menu, Plus, X } from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { t } from "../i18n";
import { LanguageSwitcher } from "../components/LanguageSwitcher";
import { HelpAssistant } from "../components/ai/HelpAssistant";
import { config } from "../config";

/** Public site and patient portal: top navigation. */
export function PortalLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const patient = user?.role === "PATIENT";
  const { pathname } = useLocation();
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [pathname]);

  return (
    <>
      <header className="pub-head">
        <Link to={patient ? "/patient" : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><Plus size={18} strokeWidth={3} /></div>{t("CabinetCare")}
        </Link>
        {patient && (
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? t("Fermer le menu") : t("Ouvrir le menu")} aria-expanded={open}>{open ? <X size={18} /> : <Menu size={18} />}</button>
        )}
        <nav aria-label={t("Menu principal")} className={open ? "open" : ""}>
          {patient ? (
            <>
              <NavLink to="/patient" end>{t("Accueil")}</NavLink>
              <NavLink to="/patient/book">{t("Prendre rendez-vous")}</NavLink>
              <NavLink to="/patient/appointments">{t("Mes rendez-vous")}</NavLink>
              <NavLink to="/patient/health">{t("Mon dossier médical")}</NavLink>
              <NavLink to="/patient/invoices">{t("Mes factures")}</NavLink>
              <NavLink to="/patient/profile">{t("Mes coordonnées")}</NavLink>
            </>
          ) : (
            <NavLink to="/" end>{t("Accueil")}</NavLink>
          )}
        </nav>
        {user ? (
          <div className="row">
            <LanguageSwitcher />
            {patient ? (
              <NavLink to="/account" className="person" style={{ color: "inherit", fontWeight: 500 }} title={t("Mon compte")}>
                <Avatar first={user.firstName} last={user.lastName} /> <span className="hide-sm">{user.firstName} {user.lastName}</span>
              </NavLink>
            ) : (
              <Link to="/app" className="btn secondary small">{t("Espace professionnel")}</Link>
            )}
            <button className="iconbtn" onClick={() => { logout(); navigate("/"); }} aria-label={t("Se déconnecter")} title={t("Se déconnecter")}><LogOut size={16} /></button>
          </div>
        ) : (
          <div className="row">
            <LanguageSwitcher />
            <Link to="/login" className="btn secondary small">{t("Se connecter")}</Link>
            <Link to="/register" className="btn small">{t("Créer un compte")}</Link>
          </div>
        )}
      </header>
      <main id="main">
        <Outlet />
      </main>
      {config.assistantEnabled && <HelpAssistant />}
      <footer className="pub-foot">
        <span>{t("CabinetCare")}</span>
        <Link to="/privacy">{t("Confidentialité")}</Link>
        <span>{t("Urgence : SAMU 190")}</span>
      </footer>
    </>
  );
}
