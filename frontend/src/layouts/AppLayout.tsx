import { useState, type ReactNode } from "react";
import { NavLink, Outlet, useNavigate } from "react-router-dom";
import {
  Bell, CalendarDays, ClipboardList, Clock, FileText, LayoutDashboard, LogOut, Menu, Plus, Search, Settings, ShieldCheck,
  Sparkles, BarChart3, Users, UserCog, Lock,
} from "lucide-react";
import { useAuth } from "../contexts/AuthContext";
import { Avatar } from "../components/ui";
import { HelpAssistant } from "../components/ai/HelpAssistant";
import { DemoBanner } from "../components/DemoBanner";
import type { Role } from "../types/domain";
import { t } from "../i18n";
import { fmtDay, greeting } from "../utils/format";

interface Item {
  to: string;
  label: string;
  icon: ReactNode;
  roles: Role[];
  group?: string;
}

const s = 18;
const NAV: Item[] = [
  { to: "/app", label: t("nav.dashboard"), icon: <LayoutDashboard size={s} />, roles: ["DOCTOR", "SECRETARY", "ADMIN"] },
  { to: "/app/agenda", label: t("nav.agenda"), icon: <CalendarDays size={s} />, roles: ["DOCTOR", "SECRETARY", "ADMIN"] },
  { to: "/app/patients", label: t("nav.patients"), icon: <Users size={s} />, roles: ["DOCTOR", "SECRETARY"] },
  { to: "/app/invoices", label: t("nav.invoices"), icon: <FileText size={s} />, roles: ["DOCTOR", "SECRETARY", "ADMIN"] },
  { to: "/app/notifications", label: t("nav.notifications"), icon: <Bell size={s} />, roles: ["SECRETARY", "ADMIN"] },
  { to: "/app/analytics", label: t("nav.analytics"), icon: <BarChart3 size={s} />, roles: ["DOCTOR", "ADMIN"], group: "Insights" },
  { to: "/app/assistant", label: t("nav.assistant"), icon: <Sparkles size={s} />, roles: ["DOCTOR", "ADMIN"], group: "Insights" },
  { to: "/app/availability", label: t("nav.availability"), icon: <Clock size={s} />, roles: ["DOCTOR"], group: "Settings" },
  { to: "/app/users", label: t("nav.users"), icon: <UserCog size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/audit", label: t("nav.audit"), icon: <ClipboardList size={s} />, roles: ["ADMIN"], group: "Administration" },
  { to: "/app/requests", label: t("nav.requests"), icon: <ShieldCheck size={s} />, roles: ["SECRETARY", "ADMIN"], group: "Administration" },
  { to: "/app/settings", label: t("nav.settings"), icon: <Settings size={s} />, roles: ["ADMIN"], group: "Administration" },
];

/** Back-office shell for doctors, secretaries and the administrator (style of the dashboard mockup). */
export function AppLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const [open, setOpen] = useState(false);
  const [q, setQ] = useState("");
  if (!user) return null;
  const items = NAV.filter((i) => i.roles.includes(user.role));
  const canSearch = user.role === "DOCTOR" || user.role === "SECRETARY";
  let lastGroup: string | undefined;

  return (
    <div className="shell">
      <aside className={`side${open ? " open" : ""}`} onClick={(e) => (e.target as HTMLElement).closest("a") && setOpen(false)}>
        <div className="brand"><div className="logo"><Plus size={18} strokeWidth={3} /></div>CabinetCare</div>
        <nav aria-label="Main">
          {items.map((i) => {
            const header = i.group !== lastGroup && i.group ? <div className="grp" key={`g-${i.group}`}>{i.group}</div> : null;
            lastGroup = i.group;
            return [header, <NavLink key={i.to} to={i.to} end={i.to === "/app"}>{i.icon}{i.label}</NavLink>];
          })}
        </nav>
        <div className="me">
          <Avatar first={user.firstName} last={user.lastName} light />
          <div>
            <b>{user.role === "DOCTOR" ? "Dr. " : ""}{user.firstName} {user.lastName}</b>
            <small>{t(`role.${user.role}`)}</small>
          </div>
          <button onClick={async () => { await logout(); navigate("/login"); }} title="Log out" aria-label="Log out"><LogOut size={17} /></button>
        </div>
      </aside>
      <div className="main">
        <DemoBanner />
        <header className="topbar">
          <button className="iconbtn menu-toggle" onClick={() => setOpen(!open)} aria-label="Menu"><Menu size={18} /></button>
          <div className="title">
            <h1>{greeting()}, {user.role === "DOCTOR" ? `Dr. ${user.lastName}` : user.firstName}</h1>
            <div>{fmtDay(new Date())}</div>
          </div>
          {canSearch ? (
            <form className="search" role="search" onSubmit={(e) => { e.preventDefault(); navigate(`/app/patients?q=${encodeURIComponent(q)}`); }}>
              <Search size={16} />
              <label className="sr-only" htmlFor="top-search">Search patients</label>
              <input id="top-search" placeholder="Search patients by name or phone…" value={q} onChange={(e) => setQ(e.target.value)} />
            </form>
          ) : <div className="spacer" />}
          {user.role === "ADMIN" && <span className="chip c-grey" title="The administrator never sees medical content"><Lock size={12} /> No medical access</span>}
        </header>
        <main className="content" id="main">
          <Outlet />
        </main>
      </div>
      <HelpAssistant />
    </div>
  );
}
