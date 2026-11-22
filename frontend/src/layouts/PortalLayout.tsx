import { useEffect, useState } from "react";
import { NavLink, Outlet, Link, useLocation, useNavigate } from "react-router-dom";
import { LogOut, Menu, Plus, X } from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { HelpAssistant } from "../components/ai/HelpAssistant";
import { DemoBanner } from "../components/DemoBanner";
import { t } from "../i18n";

/** Public site and patient portal: top navigation, as in the patient booking mockup. */
export function PortalLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const patient = user?.role === "PATIENT";
  const { pathname } = useLocation();
  const [open, setOpen] = useState(false);
  useEffect(() => setOpen(false), [pathname]);

  return (
    <>
      <DemoBanner />
      <header className="pub-head">
        <Link to={patient ? "/patient" : "/"} className="brand" style={{ textDecoration: "none" }}>
          <div className="logo"><Plus size={18} strokeWidth={3} /></div>CabinetCare
        </Link>
        {patient && (
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? "Close the menu" : "Open the menu"} aria-expanded={open}>{open ? <X size={18} /> : <Menu size={18} />}</button>
        )}
        <nav aria-label="Main" className={open ? "open" : ""}>
          {patient ? (
            <>
              <NavLink to="/patient" end>Home</NavLink>
              <NavLink to="/patient/book">{t("nav.book")}</NavLink>
              <NavLink to="/patient/appointments">{t("nav.myAppointments")}</NavLink>
              <NavLink to="/patient/health">{t("nav.myHealth")}</NavLink>
              <NavLink to="/patient/invoices">{t("nav.myInvoices")}</NavLink>
              <NavLink to="/patient/privacy">{t("nav.privacy")}</NavLink>
            </>
          ) : (
            <NavLink to="/" end>Home</NavLink>
          )}
        </nav>
        {user ? (
          <div className="row">
            {patient ? (
              <NavLink to="/patient/profile" className="person" style={{ color: "inherit", fontWeight: 500 }}>
                <Avatar first={user.firstName} last={user.lastName} /> <span className="hide-sm">{user.firstName} {user.lastName}</span>
              </NavLink>
            ) : (
              <Link to="/app" className="btn secondary small">Back-office</Link>
            )}
            <button className="iconbtn" onClick={async () => { await logout(); navigate("/"); }} aria-label="Log out" title="Log out"><LogOut size={16} /></button>
          </div>
        ) : (
          <div className="row">
            <Link to="/login" className="btn secondary small">Log in</Link>
            <Link to="/register" className="btn small">Create an account</Link>
          </div>
        )}
      </header>
      <main id="main">
        <Outlet />
      </main>
      <HelpAssistant />
    </>
  );
}
