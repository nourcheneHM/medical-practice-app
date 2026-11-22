import { useState } from "react";
import { Mail, MessageSquare } from "lucide-react";
import { api } from "../../services/api";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { Empty, ErrorBox, Loading, NotificationChip, PageHeader } from "../../components/ui";
import type { NotificationStatus } from "../../types/domain";
import { fmtDateTime } from "../../utils/format";

export function Notifications() {
  useDocumentTitle("Notifications");
  const [status, setStatus] = useState<NotificationStatus | "">("");
  const list = useAsync(() => api.listNotifications(status || undefined), [status]);
  return (
    <div>
      <PageHeader title="Notifications" sub="Every email and SMS sent by the application, with its delivery status. Failed messages are retried automatically before being marked failed." />
      <div className="card">
        <div className="card-head">
          <div className="tabs">
            {(["", "PENDING", "SENT", "FAILED"] as const).map((s) => <button key={s} className={status === s ? "on" : ""} onClick={() => setStatus(s)}>{s ? s.toLowerCase() : "all"}</button>)}
          </div>
        </div>
        {list.loading && <Loading />}
        {list.error && <div className="pad"><ErrorBox error={list.error} onRetry={list.reload} /></div>}
        {list.data && (list.data.length ? (
          <div className="table-wrap">
            <table className="table">
              <thead><tr><th>Scheduled</th><th>Type</th><th>Channel</th><th>Patient</th><th>Recipient</th><th>Status</th><th>Details</th></tr></thead>
              <tbody>
                {list.data.map((n) => (
                  <tr key={n.id}>
                    <td className="num">{fmtDateTime(n.scheduledAt)}</td>
                    <td>{n.type.replace("_", " ").toLowerCase()}</td>
                    <td>{n.channel === "EMAIL" ? <Mail size={15} /> : <MessageSquare size={15} />} {n.channel.toLowerCase()}</td>
                    <td>{n.patientName}</td>
                    <td className="muted">{n.recipient}</td>
                    <td><NotificationChip status={n.status} /></td>
                    <td className="small">{n.status === "FAILED" ? <span style={{ color: "var(--bad)" }}>{n.lastError} · {n.retryCount} attempts. Check the patient's contact details.</span> : n.sentAt ? `Sent ${fmtDateTime(n.sentAt)}` : "Waiting"}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        ) : <Empty />)}
      </div>
      <p className="small muted" style={{ marginTop: 10 }}>Messages contain only the practice name, the date and the time, never medical details.</p>
    </div>
  );
}
