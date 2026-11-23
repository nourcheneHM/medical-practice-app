import { useState } from "react";
import { Link } from "react-router-dom";
import { AlertTriangle, BarChart3, ClipboardList, ExternalLink, Link2, MailWarning, Receipt, Settings, UserCog, UsersRound } from "lucide-react";
import { appointmentsApi } from "../../services/api/scheduling";
import { billingAdminApi, notificationsApi } from "../../services/api/billing";
import { adminPeopleApi } from "../../services/api/people";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { AppointmentChip, Empty, ErrorBox, Loading } from "../../components/ui";
import { AppointmentModal } from "../../components/staff/AppointmentModal";
import type { Appointment } from "../../types/domain";
import { addDays, fmtTime, toInstantParam, todayKey } from "../../utils/format";
import { config } from "../../config";

/** Operational home (G-32: no statistics in the application; dashboards live in Metabase). */
export function Dashboard() {
  useDocumentTitle("Accueil");
  const { user } = useAuth();
  if (user?.role === "ADMIN") return <AdminHome />;
  return (
    <div className="dash">
      <TodayAgenda />
      <div className="stack">
        {user?.role === "SECRETARY" && <SecretaryTasks />}
        {config.metabaseUrl && (
          <a className="card pad tile" href={config.metabaseUrl} target="_blank" rel="noopener noreferrer">
            <div className="row"><BarChart3 size={18} color="var(--p)" /><b>Statistiques</b><ExternalLink size={14} className="right" /></div>
            <p className="muted" style={{ marginTop: 8 }}>Vos tableaux de bord dans Metabase (connexion avec votre compte Metabase).</p>
          </a>
        )}
      </div>
    </div>
  );
}

function TodayAgenda() {
  const { user } = useAuth();
  const today = todayKey();
  const list = useAsync(() => appointmentsApi.list({ from: toInstantParam(today), to: toInstantParam(addDays(today, 1)) }), [today]);
  const [open, setOpen] = useState<Appointment | null>(null);
  const items = (list.data ?? []).filter((a) => a.status !== "ANNULE").sort((a, b) => a.start.localeCompare(b.start));
  return (
    <div className="card">
      <div className="card-head"><h2>Rendez-vous du jour</h2><span className="chip c-grey">{items.length}</span><div className="spacer" /><Link to="/app/agenda">Ouvrir l'agenda →</Link></div>
      {list.loading && <Loading />}
      {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
      {list.data && (items.length ? (
        <div className="table-wrap">
          <table className="table">
            <thead><tr><th>Heure</th><th>Patient</th>{user?.role === "SECRETARY" && <th>Médecin</th>}<th>Statut</th></tr></thead>
            <tbody>
              {items.map((a) => (
                <tr key={a.id} className="clickable" onClick={() => setOpen(a)}>
                  <td className="strong num">{fmtTime(a.start)}</td>
                  <td>{a.patient ? `${a.patient.lastName.toUpperCase()} ${a.patient.firstName}` : "-"}<div className="small muted">{a.patient?.fileNumber}</div></td>
                  {user?.role === "SECRETARY" && <td className="muted">Dr {a.doctor.lastName}</td>}
                  <td><AppointmentChip status={a.status} /></td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : <Empty text="Aucun rendez-vous aujourd'hui." />)}
      {open && <AppointmentModal a={open} onClose={() => setOpen(null)} onChanged={list.reload} />}
    </div>
  );
}

function SecretaryTasks() {
  const failed = useAsync(() => notificationsApi.list({ status: "FAILED", size: 1 }), []);
  const alerts = useAsync(() => billingAdminApi.alerts(false), []);
  return (
    <div className="card">
      <div className="card-head"><h2>À traiter</h2></div>
      <div className="task-list">
        <Link to="/app/notifications" state={{ status: "FAILED" }}><MailWarning size={18} color="var(--bad)" /><span>E-mails en échec</span><b>{failed.data?.totalElements ?? "…"}</b></Link>
        <Link to="/app/invoices" state={{ tab: "alerts" }}><AlertTriangle size={18} color="var(--warn)" /><span>Alertes de paiement non traitées</span><b>{alerts.data ? alerts.data.length : alerts.error ? "-" : "…"}</b></Link>
      </div>
    </div>
  );
}

function AdminHome() {
  const links = useAsync(() => adminPeopleApi.pendingLinks({ size: 1 }), []);
  const alerts = useAsync(() => billingAdminApi.alerts(false), []);
  const tiles: [string, string, React.ReactNode, string, React.ReactNode?][] = [
    ["/app/users", "Utilisateurs", <UserCog key="i" size={18} color="var(--p)" />, "Comptes du personnel, rôles, médecins."],
    ["/app/patient-links", "Comptes à rattacher", <Link2 key="i" size={18} color="var(--p)" />, "Comptes patients en attente de leur dossier.", links.data ? <span className="chip c-warn">{links.data.totalElements}</span> : null],
    ["/app/assignments", "Attributions", <UsersRound key="i" size={18} color="var(--p)" />, "Quel médecin suit quel patient."],
    ["/app/billing", "Facturation", <Receipt key="i" size={18} color="var(--p)" />, "Tarifs, paiements, corrections et alertes.", alerts.data?.length ? <span className="chip c-bad">{alerts.data.length} alerte{alerts.data.length > 1 ? "s" : ""}</span> : null],
    ["/app/audit", "Journal d'audit", <ClipboardList key="i" size={18} color="var(--p)" />, "Qui a consulté ou modifié quoi (métadonnées)."],
    ["/app/settings", "Paramètres du cabinet", <Settings key="i" size={18} color="var(--p)" />, "Nom, adresse, téléphone, mentions des factures."],
  ];
  return (
    <div>
      <div className="page-head"><div><h1>Administration</h1><div className="sub">L'administrateur n'a accès ni aux rendez-vous, ni aux dossiers médicaux, ni aux factures des patients.</div></div></div>
      <div className="grid cols-3">
        {tiles.map(([to, title, icon, text, badge]) => (
          <Link key={to} to={to} className="card pad tile">
            <div className="row">{icon}<b>{title}</b><span className="right">{badge}</span></div>
            <p className="muted" style={{ marginTop: 8 }}>{text}</p>
          </Link>
        ))}
        {config.metabaseUrl && (
          <a className="card pad tile" href={config.metabaseUrl} target="_blank" rel="noopener noreferrer">
            <div className="row"><BarChart3 size={18} color="var(--p)" /><b>Statistiques</b><ExternalLink size={14} className="right" /></div>
            <p className="muted" style={{ marginTop: 8 }}>Tableau de bord du cabinet dans Metabase.</p>
          </a>
        )}
      </div>
    </div>
  );
}
