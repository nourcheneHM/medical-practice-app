import { useState } from "react";
import { Link, useNavigate } from "react-router-dom";
import { AlertTriangle, BellRing, CheckCircle2, FileWarning, ShieldCheck } from "lucide-react";
import { api } from "../../services/api";
import { ApiError } from "../../services/http";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { useToast } from "../../contexts/ToastContext";
import { AnalyticsAssistant } from "../../components/ai/AnalyticsAssistant";
import { AppointmentChip, Avatar, Empty, ErrorBox, Kpi, Loading } from "../../components/ui";
import type { Appointment } from "../../types/domain";
import { fmtPercent, fmtTime, todayKey } from "../../utils/format";

const pts = (a: number, b: number) => `${Math.abs((a - b) * 100).toFixed(1)} pts`;

export function Dashboard() {
  useDocumentTitle("Dashboard");
  const { user } = useAuth();
  const toast = useToast();
  const navigate = useNavigate();
  const today = todayKey();
  const kpis = useAsync(() => api.kpis(), []);
  const agenda = useAsync(() => api.agenda({ from: today, to: today }), [today]);
  const [view, setView] = useState<"all" | "upcoming">("all");
  const isSecretary = user?.role === "SECRETARY";
  const isAdmin = user?.role === "ADMIN";
  const now = Date.now();

  const rows = (agenda.data ?? []).filter((a) => a.status !== "CANCELLED" && (view === "all" || Date.parse(a.end) > now));

  async function setStatus(a: Appointment, status: Appointment["status"]) {
    try {
      await api.setAppointmentStatus(a.id, status);
      toast(`Appointment of ${a.patientName} marked as ${status.toLowerCase().replace("_", "-")}.`);
      agenda.reload();
      kpis.reload();
    } catch (e) {
      toast(e instanceof ApiError ? e.message : "Change failed.", true);
    }
  }

  const k = kpis.data;
  return (
    <div className="dash">
      <div className="stack" style={{ minWidth: 0 }}>
        {kpis.error && <ErrorBox error={kpis.error} onRetry={kpis.reload} />}
        <div className="grid cols-4">
          <Kpi label="Appointments today" value={k?.appointmentsToday ?? "…"} unit={k ? `/ ${k.slotsToday} slots` : undefined} progress={k ? k.appointmentsToday / Math.max(1, k.slotsToday) : 0} />
          <Kpi label="No-show rate · 30 days" value={k ? fmtPercent(k.noShowRate30) : "…"}
            trend={k ? `${k.noShowRate30 <= k.noShowRatePrev30 ? "▼" : "▲"} ${pts(k.noShowRate30, k.noShowRatePrev30)} vs previous 30 days` : undefined}
            trendTone={k && k.noShowRate30 > k.noShowRatePrev30 ? "bad" : "good"} />
          <Kpi label="Occupancy this week" value={k ? fmtPercent(k.occupancyWeek, 0) : "…"}
            trend={k ? `${k.occupancyWeek >= k.occupancyPrevWeek ? "▲" : "▼"} ${pts(k.occupancyWeek, k.occupancyPrevWeek)} vs last week` : undefined} />
          <Kpi label={user?.role === "DOCTOR" ? "My revenue · this month" : "Revenue · this month"} value={k ? Math.round(k.revenueMonth).toLocaleString("en-GB") : "…"} unit="TND"
            trend={k ? (k.overdueInvoices ? `${k.overdueInvoices} invoices overdue` : "No overdue invoice") : undefined} trendTone={k?.overdueInvoices ? "warn" : "good"} />
        </div>

        <section className="card">
          <div className="card-head">
            <h2>Today's agenda</h2>
            <div className="tabs" role="tablist">
              <button className={view === "all" ? "on" : ""} onClick={() => setView("all")}>All day</button>
              <button className={view === "upcoming" ? "on" : ""} onClick={() => setView("upcoming")}>Upcoming</button>
            </div>
            <div className="spacer" />
            <Link to="/app/agenda">Open agenda →</Link>
          </div>
          {agenda.loading && <Loading />}
          {agenda.error && <div className="pad"><ErrorBox error={agenda.error} onRetry={agenda.reload} /></div>}
          {agenda.data && (rows.length ? (
            <div className="table-wrap">
              <table className="table">
                <thead><tr><th>Time</th><th>Patient</th><th>Type</th>{user?.role !== "DOCTOR" && <th>Doctor</th>}<th>Status</th><th /></tr></thead>
                <tbody>
                  {rows.map((a) => {
                    const inProgress = a.status === "CONFIRMED" && Date.parse(a.start) <= now && Date.parse(a.end) > now;
                    const [first, ...rest] = a.patientName.split(" ");
                    return (
                      <tr key={a.id} className={inProgress ? "hl" : undefined}>
                        <td className="strong num">{fmtTime(a.start)}</td>
                        <td>
                          <div className="person">
                            <Avatar first={first} last={rest.join(" ")} />
                            <span>{isAdmin ? "Patient" : a.patientName}</span>
                            {!isAdmin && a.tags?.map((t) => <span className="tag" key={t}>{t}</span>)}
                          </div>
                        </td>
                        <td>{a.typeName}</td>
                        {user?.role !== "DOCTOR" && <td className="muted">{a.doctorName}</td>}
                        <td><AppointmentChip status={a.status} inProgress={inProgress} /></td>
                        <td style={{ textAlign: "right", whiteSpace: "nowrap" }}>
                          {user?.role === "DOCTOR" && a.status !== "NO_SHOW" && (
                            <button className="btn ghost small" onClick={() => navigate(`/app/patients/${a.patientId}${a.status === "COMPLETED" ? "" : `?consult=${a.id}`}`)}>
                              {inProgress ? "Open record" : a.status === "COMPLETED" ? "Record" : "Brief"}
                            </button>
                          )}
                          {isSecretary && a.status === "SCHEDULED" && <button className="btn ghost small" onClick={() => setStatus(a, "CONFIRMED")}>Confirm</button>}
                          {isSecretary && a.status === "CONFIRMED" && Date.parse(a.start) < now && <button className="btn ghost small" style={{ color: "var(--bad)" }} onClick={() => setStatus(a, "NO_SHOW")}>No-show</button>}
                          {isSecretary && a.status === "COMPLETED" && <Link className="btn ghost small" to={`/app/invoices?patient=${a.patientId}`}>Invoice</Link>}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          ) : <Empty text="No appointment today." />)}
          {isAdmin && <p className="small muted pad" style={{ paddingTop: 0 }}>The administrator sees the agenda without patient names.</p>}
        </section>
      </div>

      {isSecretary ? <SecretaryTodo /> : <AnalyticsAssistant />}
    </div>
  );
}

function SecretaryTodo() {
  const today = todayKey();
  const upcoming = useAsync(() => api.agenda({ from: today, to: today.slice(0, 8) + "31" }), [today]);
  const failed = useAsync(() => api.listNotifications("FAILED"), []);
  const overdue = useAsync(() => api.listInvoices({ status: "OVERDUE" }), []);
  const requests = useAsync(() => api.listRequests(), []);
  const toConfirm = (upcoming.data ?? []).filter((a) => a.status === "SCHEDULED").length;
  const item = (icon: React.ReactNode, label: string, count: number | undefined, to: string) => (
    <Link to={to} className="row" style={{ padding: "12px 0", borderBottom: "1px solid var(--bd)", color: "inherit", fontWeight: 500 }}>
      {icon}<span style={{ flex: 1 }}>{label}</span>
      {count === undefined ? <span className="spinner" /> : <span className={`chip ${count ? "c-warn" : "c-ok"}`}>{count}</span>}
    </Link>
  );
  return (
    <section className="card pad">
      <h2 style={{ marginBottom: 6 }}>To do</h2>
      {item(<CheckCircle2 size={18} color="var(--blue)" />, "Bookings to confirm", upcoming.data ? toConfirm : undefined, "/app/agenda")}
      {item(<BellRing size={18} color="var(--bad)" />, "Failed reminders", failed.data?.length, "/app/notifications")}
      {item(<FileWarning size={18} color="var(--warn)" />, "Overdue invoices", overdue.data?.length, "/app/invoices?status=OVERDUE")}
      {item(<ShieldCheck size={18} color="var(--p)" />, "Pending privacy requests", requests.data?.filter((r) => r.status === "PENDING").length, "/app/requests")}
      <div className="alert info small" style={{ marginTop: 14 }}><AlertTriangle size={15} /><div>As a secretary you manage files, the agenda and billing. Medical content is reserved to doctors.</div></div>
    </section>
  );
}
