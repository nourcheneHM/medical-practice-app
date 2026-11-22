import { Link } from "react-router-dom";
import { BellRing, CalendarCheck, FileLock2, Receipt, ShieldCheck, Stethoscope } from "lucide-react";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { api } from "../../services/api";
import { Avatar } from "../../components/ui";
import { fmtMoney } from "../../utils/format";

export function Home() {
  useDocumentTitle("Medical practice");
  const doctors = useAsync(() => api.listDoctors(), []);
  const types = useAsync(() => api.listAppointmentTypes(), []);

  return (
    <div className="pub-main">
      <section className="hero">
        <div>
          <span className="chip c-blue">Online booking · Tunis</span>
          <h1 style={{ marginTop: 14 }}>Book your appointment in a minute, and keep your health records safe.</h1>
          <p>See the free slots of our doctors in real time, get reminders before your visit, and find your invoices and documents in one secure place.</p>
          <div className="row">
            <Link to="/register" className="btn">Create an account</Link>
            <Link to="/login" className="btn secondary">I already have an account</Link>
          </div>
        </div>
        <div className="hero-card" aria-label="Opening hours">
          <h2 style={{ marginBottom: 10 }}>Opening hours</h2>
          {[["Monday to Friday", "08:30 – 17:00"], ["Saturday", "09:00 – 12:00"], ["Sunday", "Closed"]].map(([d, h]) => (
            <div className="row" key={d} style={{ justifyContent: "space-between", padding: "10px 0", borderBottom: "1px solid rgba(255,255,255,.18)" }}>
              <span>{d}</span><b>{h}</b>
            </div>
          ))}
          <p style={{ marginTop: 14, opacity: 0.9 }}>In an emergency, call the SAMU at 190. Do not use online booking.</p>
        </div>
      </section>

      <section className="grid cols-3" style={{ marginTop: 34 }}>
        {[
          [<CalendarCheck key="i" />, "Real-time booking", "Only free slots are shown, and a slot can never be booked twice."],
          [<BellRing key="i" />, "Reminders", "An email the day before and, if you wish, an SMS two hours before."],
          [<FileLock2 key="i" />, "Protected records", "Medical data is encrypted and only your doctors can read it. Every access is recorded."],
          [<Receipt key="i" />, "Invoices online", "Download your invoices and pay securely online. Card details never reach the practice."],
          [<ShieldCheck key="i" />, "Your rights", "Export your data or ask for its erasure from your patient area (GDPR)."],
          [<Stethoscope key="i" />, "Follow-up", "Your past and upcoming appointments and your documents, always up to date."],
        ].map(([icon, title, text]) => (
          <div className="card pad" key={String(title)}>
            <div className="spark" style={{ marginBottom: 10 }}>{icon}</div>
            <h3>{title}</h3>
            <p className="muted" style={{ marginTop: 6 }}>{text}</p>
          </div>
        ))}
      </section>

      <section style={{ marginTop: 34 }}>
        <h2 style={{ marginBottom: 12 }}>Our doctors</h2>
        <div className="grid cols-2">
          {(doctors.data ?? []).map((d) => (
            <div className="card pad person" key={d.id}>
              <Avatar first={d.firstName} last={d.lastName} large />
              <div style={{ flex: 1 }}>
                <b>Dr. {d.firstName} {d.lastName}</b>
                <div className="muted small">{d.specialty}</div>
              </div>
              <Link to="/patient/book" className="btn secondary small">Book</Link>
            </div>
          ))}
        </div>
        <div className="card" style={{ marginTop: 18 }}>
          <div className="card-head"><h2>Services and prices</h2></div>
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Service</th><th>Duration</th><th>Price</th></tr></thead>
              <tbody>
                {(types.data ?? []).map((t) => (
                  <tr key={t.id}><td className="strong">{t.name}</td><td>{t.durationMinutes} min</td><td className="num">{fmtMoney(t.price)}</td></tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      </section>
    </div>
  );
}
