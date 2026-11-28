import { useState, type ReactNode } from "react";
import { NavLink, Outlet, useNavigate } from "react-router-dom";
import {
  BarChart3, Bell, Sparkles, CalendarDays, ClipboardList, Clock, ExternalLink, FileSpreadsheet, FileText, LayoutDashboard, Link2, LogOut, Menu, Plus, Receipt,
  Search, Settings, UserCircle, UserCog, Users, UsersRound,
} from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import type { Role } from "../types/domain";
import { ROLE } from "../i18n/labels";
import { fmtDay, greeting } from "../utils/format";
import { config } from "../config";
import { t } from "../i18n";
import { LanguageSwitcher } from "../components/LanguageSwitcher";
import { HelpAssistant } from "../components/ai/HelpAssistant";

interface Item {
  to: string;
  label: string;
  icon: ReactNode;
  roles: Role[];
  group?: string;
  /** Shown only when the optional AI assistant is enabled. */
  assistant?: boolean;
}

const s = 18;
/** Menus by role (remediation §6): each role only sees the screens whose calls succeed for it. */
const NAV: Item[] = [
  { to: "/app", label: "Accueil", icon: <LayoutDashboard size={s} />, roles: ["DOCTOR", "SECRETARY", "ADMIN"] },
  { to: "/app/agenda", label: "Agenda", icon: <CalendarDays size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/patients", label: "Patients", icon: <Users size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/availability", label: "Horaires et absences", icon: <Clock size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/notifications", label: "Suivi des e-mails", icon: <Bell size={s} />, roles: ["SECRETARY"] },
  { to: "/app/invoices", label: "Factures", icon: <FileText size={s} />, roles: ["SECRETARY"], group: "Facturation" },
  { to: "/app/users", label: "Utilisateurs", icon: <UserCog size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/assignments", label: "Attributions", icon: <UsersRound size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/patient-links", label: "Comptes à rattacher", icon: <Link2 size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/audit", label: "Journal d'audit", icon: <ClipboardList size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/settings", label: "Paramètres du cabinet", icon: <Settings size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/billing", label: "Facturation", icon: <Receipt size={s} />, roles: ["ADMIN"], group: "Facturation" },
  { to: "/app/reporting", label: "Export statistiques", icon: <FileSpreadsheet size={s} />, roles: ["ADMIN"], group: "Facturation" },
  { to: "/app/assistant", label: "Assistant statistiques", icon: <Sparkles size={s} />, roles: ["DOCTOR", "ADMIN"], group: "Statistiques", assistant: true },
  { to: "/account", label: "Mon compte", icon: <UserCircle size={s} />, roles: ["DOCTOR", "SECRETARY", "ADMIN"], group: "Compte" },
];

/** Back-office shell for doctors, secretaries and the administrator. */
export function AppLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  if (!user) return null;
  const items = NAV.filter((i) => i.roles.includes(user.role) && (!i.assistant || config.assistantEnabled));
  const canSearch = user.role === "DOCTOR" || user.role === "SECRETARY";
  let lastGroup: string | undefined;

  return (
    <div className="shell">
      <aside className={`side${open ? " open" : ""}`} onClick={(e) => (e.target as HTMLElement).closest("a") && setOpen(false)}>
        <div className="brand"><div className="logo"><Plus size={18} strokeWidth={3} /></div>{t("CabinetCare")}</div>
        <nav aria-label={t("Menu principal")}>
          {items.map((i) => {
            const header = i.group !== lastGroup && i.group ? <div className="grp" key={`g-${i.group}`}>{t(i.group)}</div> : null;
            lastGroup = i.group;
            return [header, <NavLink key={i.to} to={i.to} end={i.to === "/app"}>{i.icon}{t(i.label)}</NavLink>];
          })}
          {config.metabaseUrl && (
            <a href={config.metabaseUrl} target="_blank" rel="noopener noreferrer"><BarChart3 size={s} />{t("Statistiques")} <ExternalLink size={13} style={{ marginLeft: "auto" }} /></a>
          )}
        </nav>
        <div className="me">
          <Avatar first={user.firstName} last={user.lastName} />
          <div>
            <b>{user.role === "DOCTOR" ? "Dr " : ""}{user.firstName} {user.lastName}</b>
            <small>{ROLE[user.role]}</small>
          </div>
          <button onClick={() => { logout(); navigate("/login"); }} title={t("Se déconnecter")} aria-label={t("Se déconnecter")}><LogOut size={17} /></button>
        </div>
      </aside>
      <div className="main">
        <header className="topbar">
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label={t("Menu")}><Menu size={18} /></button>
          <div className="title">
            <h1>{greeting()}, {user.role === "DOCTOR" ? `Dr ${user.lastName}` : user.firstName}</h1>
            <div>{fmtDay(new Date())}</div>
          </div>
          {canSearch ? (
            <form className="search" role="search" onSubmit={(e) => { e.preventDefault(); navigate("/app/patients", { state: { q } }); }}>
              <Search size={16} />
              <label className="sr-only" htmlFor="top-search">{t("Rechercher un patient")}</label>
              <input id="top-search" placeholder={user.role === "SECRETARY" ? t("Nom, n° de dossier, téléphone…") : t("Rechercher un patient…")} value={q} onChange={(e) => setQ(e.target.value)} />
            </form>
          ) : <div className="spacer" />}
          <LanguageSwitcher />
        </header>
        <main className="content" id="main">
          <Outlet />
        </main>
      {config.assistantEnabled && <HelpAssistant />}
      </div>
    </div>
  );
}
