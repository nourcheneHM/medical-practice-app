import { Link } from "react-router-dom";
import { CalendarPlus, FileText, Receipt, ShieldCheck } from "lucide-react";
import { api } from "../../services/api";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { useAuth } from "../../contexts/AuthContext";
import { AppointmentChip, ErrorBox, Loading, Empty } from "../../components/ui";
import { fmtDay, fmtMoney, fmtTime } from "../../utils/format";

export function PatientHome() {
  useDocumentTitle("My space");
  const { user } = useAuth();
  const appts = useAsync(() => api.myAppointments(), []);
  const invoices = useAsync(() => api.myInvoices(), []);
  const upcoming = (appts.data ?? []).filter((a) => Date.parse(a.start) > Date.now() && (a.status === "CONFIRMED" || a.status === "SCHEDULED")).sort((a, b) => a.start.localeCompare(b.start));
  const due = (invoices.data ?? []).filter((i) => ["SENT", "PARTIALLY_PAID", "OVERDUE"].includes(i.status));

  return (
    <div className="pub-main">
      <div className="page-head">
        <div>
          <h1>Hello {user?.firstName}</h1>
          <div className="sub">Your appointments, health record and invoices in one place.</div>
        </div>
        <div className="spacer" />
        <Link to="/patient/book" className="btn"><CalendarPlus size={16} /> Book an appointment</Link>
      </div>

      <div className="grid cols-3">
        <div className="card pad" style={{ gridColumn: "span 2" }}>
          <h2 style={{ marginBottom: 12 }}>Next appointment</h2>
          {appts.loading && <Loading />}
          {appts.error && <ErrorBox error={appts.error} onRetry={appts.reload} />}
          {!appts.loading && !upcoming.length && <Empty text="No upcoming appointment."><Link to="/patient/book">Book one now</Link></Empty>}
          {upcoming[0] && (
            <div className="row" style={{ alignItems: "flex-start", gap: 18 }}>
              <div className="card pad" style={{ textAlign: "center", minWidth: 110, background: "var(--p50)", borderColor: "var(--p100)" }}>
                <div className="small muted">{fmtDay(upcoming[0].start).split(" ")[0]}</div>
                <div style={{ fontSize: 28, fontWeight: 700 }}>{fmtTime(upcoming[0].start)}</div>
              </div>
              <div style={{ flex: 1 }}>
                <b>{upcoming[0].typeName} with {upcoming[0].doctorName}</b>
                <div className="muted">{fmtDay(upcoming[0].start)}</div>
                <div style={{ marginTop: 8 }}><AppointmentChip status={upcoming[0].status} /></div>
                <p className="small muted" style={{ marginTop: 10 }}>You can cancel or reschedule online until 24 hours before. A reminder arrives the day before.</p>
                <Link to="/patient/appointments">Manage my appointments</Link>
              </div>
            </div>
          )}
          {upcoming.length > 1 && <p className="small muted" style={{ marginTop: 12 }}>And {upcoming.length - 1} more upcoming.</p>}
        </div>
        <div className="stack">
          <Link to="/patient/invoices" className="card pad" style={{ color: "inherit" }}>
            <div className="row"><Receipt size={18} color="var(--p)" /><b>Invoices</b></div>
            <p className="muted" style={{ marginTop: 8 }}>{due.length ? `${due.length} to pay · ${fmtMoney(due.reduce((s, i) => s + i.total - i.paid, 0))}` : "Nothing to pay."}</p>
          </Link>
          <Link to="/patient/health" className="card pad" style={{ color: "inherit" }}>
            <div className="row"><FileText size={18} color="var(--p)" /><b>My health record</b></div>
            <p className="muted" style={{ marginTop: 8 }}>Consultations, prescriptions and documents shared by your doctor.</p>
          </Link>
          <Link to="/patient/privacy" className="card pad" style={{ color: "inherit" }}>
            <div className="row"><ShieldCheck size={18} color="var(--p)" /><b>Privacy & consent</b></div>
            <p className="muted" style={{ marginTop: 8 }}>Reminders, data export and erasure.</p>
          </Link>
        </div>
      </div>
    </div>
  );
}
