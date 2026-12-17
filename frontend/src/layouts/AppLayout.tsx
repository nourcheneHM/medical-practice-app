import { t } from "../i18n";
import { usePageFade } from "../hooks/motion";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import {
  BarChart3, Bell, CalendarDays, CalendarPlus, ChevronsLeft, ChevronsRight, ClipboardList, Clock, FileHeart, FileSpreadsheet, FileText,
  LayoutDashboard, Link2, LogOut, Menu, Receipt, Search, Settings, Sparkles, UserCircle, UserCog, UserRound, Users, UsersRound, X,
} from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { LogoMark } from "../components/Logo";
import { LogoutAction } from "../components/forms";
import type { Role } from "../types/domain";
import { ROLE } from "../i18n/labels";
import { fmtDay, greeting } from "../utils/format";
import { config } from "../config";
import { LanguageSwitcher } from "../components/LanguageSwitcher";
import { ThemeToggle } from "../components/ThemeToggle";
import { HelpAssistant } from "../components/ai/HelpAssistant";

export interface NavItem {
  to: string;
  label: string;
  icon: ReactNode;
  roles: Role[];
  group?: string;
  end?: boolean;
  /** Shown only when the optional AI assistant is enabled. */
  assistant?: boolean;
}

const s = 18;
const STAFF: Role[] = ["DOCTOR", "SECRETARY", "ADMIN"];
/**
 * Menus by role (remediation §6): each role only sees the screens whose calls succeed for it. Since OBS-28 the patient
 * menu lives in the same sidebar as the staff menus (OBS-10, OBS-12: same pattern, « Mon compte » included).
 */
export const NAV: NavItem[] = [
  { to: "/patient", label: "Accueil", icon: <LayoutDashboard size={s} />, roles: ["PATIENT"], end: true },
  { to: "/patient/book", label: "Prendre rendez-vous", icon: <CalendarPlus size={s} />, roles: ["PATIENT"] },
  { to: "/patient/appointments", label: "Mes rendez-vous", icon: <CalendarDays size={s} />, roles: ["PATIENT"] },
  { to: "/patient/health", label: "Mon dossier médical", icon: <FileHeart size={s} />, roles: ["PATIENT"] },
  { to: "/patient/invoices", label: "Mes factures", icon: <Receipt size={s} />, roles: ["PATIENT"] },
  { to: "/patient/statistics", label: "Statistiques", icon: <BarChart3 size={s} />, roles: ["PATIENT"] },
  { to: "/app", label: "Accueil", icon: <LayoutDashboard size={s} />, roles: STAFF, end: true },
  { to: "/app/agenda", label: "Agenda", icon: <CalendarDays size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/patients", label: "Patients", icon: <Users size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/availability", label: "Horaires et absences", icon: <Clock size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/notifications", label: "Suivi des e-mails", icon: <Bell size={s} />, roles: ["SECRETARY"] },
  // OBS-25: in-app statistics of each role (the external Metabase item is gone; Metabase stays an admin option on the page).
  { to: "/app/statistics", label: "Statistiques", icon: <BarChart3 size={s} />, roles: STAFF },
  { to: "/app/assistant", label: "Assistant statistiques", icon: <Sparkles size={s} />, roles: ["DOCTOR", "ADMIN"], assistant: true },
  { to: "/app/invoices", label: "Factures", icon: <FileText size={s} />, roles: ["SECRETARY"], group: "Facturation" },
  { to: "/app/users", label: "Utilisateurs", icon: <UserCog size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/assignments", label: "Attributions", icon: <UsersRound size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/patient-links", label: "Comptes à rattacher", icon: <Link2 size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/audit", label: "Journal d'audit", icon: <ClipboardList size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/settings", label: "Paramètres du cabinet", icon: <Settings size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/billing", label: "Facturation", icon: <Receipt size={s} />, roles: ["ADMIN"], group: "Facturation" },
  { to: "/app/reporting", label: "Export statistiques", icon: <FileSpreadsheet size={s} />, roles: ["ADMIN"], group: "Facturation" },
  { to: "/patient/profile", label: "Mes coordonnées", icon: <UserRound size={s} />, roles: ["PATIENT"], group: "Compte" },
  { to: "/account", label: "Mon compte", icon: <UserCircle size={s} />, roles: ["PATIENT", ...STAFF], group: "Compte" },
];

/** Where the collapsed state is remembered: a per-browser convenience only (OBS-28); the page works without it. */
export const SIDEBAR_KEY = "cabinet.sidebar.collapsed";
const readCollapsed = () => {
  try {
    return localStorage.getItem(SIDEBAR_KEY) === "1";
  } catch {
    return false;
  }
};
const writeCollapsed = (v: boolean) => {
  try {
    localStorage.setItem(SIDEBAR_KEY, v ? "1" : "0");
  } catch {
    /* storage blocked: the choice simply is not remembered */
  }
};

/**
 * Signed-in shell of every role (OBS-28): the same sidebar for patients and staff, with an arrow at its top to collapse
 * it to icons (desktop) and the off-canvas drawer on small screens. The public pages keep the top bar (PortalLayout).
 */
export function AppLayout() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const main = useRef<HTMLElement>(null);
  usePageFade(main, pathname);
  const [open, setOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(readCollapsed);
  const [q, setQ] = useState("");
  useEffect(() => setOpen(false), [pathname]);
  useEffect(() => {
    if (!open) return;
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && setOpen(false);
    document.addEventListener("keydown", onKey);
    return () => document.removeEventListener("keydown", onKey);
  }, [open]);
  if (!user) return null;
  const items = NAV.filter((i) => i.roles.includes(user.role) && (!i.assistant || config.assistantEnabled));
  const canSearch = user.role === "DOCTOR" || user.role === "SECRETARY";
  const toggleCollapsed = () => setCollapsed((c) => { writeCollapsed(!c); return !c; });
  let lastGroup: string | undefined;

  return (
    <div className={`shell${collapsed ? " side-collapsed" : ""}`}>
      <aside className={`side${open ? " open" : ""}${collapsed ? " collapsed" : ""}`} id="sidebar" aria-label={t("Navigation")}>
        <div className="side-top">
          <div className="brand"><div className="logo"><LogoMark /></div><span className="nav-label">{t("CabinetCare")}</span></div>
          <button type="button" className="side-collapse" onClick={toggleCollapsed} aria-expanded={!collapsed} aria-controls="sidebar-nav"
            aria-label={collapsed ? t("Déplier le menu") : t("Réduire le menu")} title={collapsed ? t("Déplier le menu") : t("Réduire le menu")} data-testid="sidebar-collapse">
            {collapsed ? <ChevronsRight size={17} /> : <ChevronsLeft size={17} />}
          </button>
          <button type="button" className="side-close" onClick={() => setOpen(false)} aria-label={t("Fermer le menu")}><X size={17} /></button>
        </div>
        <nav aria-label={t("Menu principal")} id="sidebar-nav">
          {items.map((i) => {
            const header = i.group !== lastGroup && i.group ? <div className="grp" key={`g-${i.group}`}><span className="nav-label">{t(i.group)}</span></div> : null;
            lastGroup = i.group;
            return [header, (
              <NavLink key={i.to} to={i.to} end={i.end} title={collapsed ? t(i.label) : undefined}>
                {i.icon}<span className="nav-label">{t(i.label)}</span>
              </NavLink>
            )];
          })}
        </nav>
        <div className="me">
          <Avatar first={user.firstName} last={user.lastName} />
          <div className="nav-label me-name">
            <b>{user.role === "DOCTOR" ? "Dr " : ""}{user.firstName} {user.lastName}</b>
            <small>{ROLE[user.role]}</small>
          </div>
          <LogoutAction render={(openDialog) => <button onClick={openDialog} title={t("Se déconnecter")} aria-label={t("Se déconnecter")}><LogOut size={17} /></button>} />
        </div>
      </aside>
      {open && <div className="side-backdrop" onClick={() => setOpen(false)} aria-hidden="true" />}
      <div className="main">
        <header className="topbar">
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={open ? t("Fermer le menu") : t("Ouvrir le menu")} aria-expanded={open} aria-controls="sidebar"><Menu size={18} /></button>
          <div className="title">
            <p>{greeting()}, {user.role === "DOCTOR" ? `Dr ${user.lastName}` : user.firstName}</p>
            <div>{fmtDay(new Date())}</div>
          </div>
          {canSearch ? (
            <form className="search" role="search" onSubmit={(e) => { e.preventDefault(); navigate("/app/patients", { state: { q } }); }}>
              <Search size={16} />
              <label className="sr-only" htmlFor="top-search">{t("Rechercher un patient")}</label>
              <input id="top-search" placeholder={user.role === "SECRETARY" ? t("Nom, n° de dossier, téléphone…") : t("Rechercher un patient…")} value={q} onChange={(e) => setQ(e.target.value)} />
            </form>
          ) : <div className="spacer" />}
          <ThemeToggle />
          <LanguageSwitcher />
        </header>
        <main className="content" id="main" ref={main}>
          <Outlet />
        </main>
          {config.assistantEnabled && <HelpAssistant />}
      </div>
    </div>
  );
}
