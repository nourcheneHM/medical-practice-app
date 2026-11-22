import { Download, ExternalLink, LifeBuoy, Lock } from "lucide-react";
import { config, isMock } from "../../config";
import { useAsync, useDocumentTitle } from "../../hooks/useAsync";
import { askAnalytics, type AnalyticsAnswer } from "../../services/assistant";
import { AnalyticsAssistant } from "../../components/ai/AnalyticsAssistant";
import { BarChart } from "../../components/BarChart";
import { ErrorBox, Loading, PageHeader, RichText } from "../../components/ui";
import { useAuth } from "../../contexts/AuthContext";

const PREVIEW = [
  "No-show rate by weekday over the last 30 days",
  "Appointments this month",
  "Cancellations by weekday last month",
  "Revenue this year",
  "Occupancy this week",
  "Occupancy last week",
];

function downloadCsv(name: string, table: NonNullable<AnalyticsAnswer["table"]>) {
  const cell = (v: string | number) => `"${String(v).replace(/"/g, '""')}"`;
  const csv = [table.columns, ...table.rows].map((r) => r.map(cell).join(",")).join("\r\n");
  const url = URL.createObjectURL(new Blob([`﻿${csv}`], { type: "text/csv;charset=utf-8" }));
  const a = Object.assign(document.createElement("a"), { href: url, download: `${name.replace(/\W+/g, "-").toLowerCase()}.csv` });
  a.click();
  URL.revokeObjectURL(url);
}

/** Metabase dashboard when configured (spec: analytics and CSV through Metabase), otherwise a built-in preview. */
export function Analytics() {
  useDocumentTitle("Analytics");
  const { user } = useAuth();
  const preview = useAsync(() => (isMock && !config.metabaseUrl ? Promise.all(PREVIEW.map((q) => askAnalytics(q))) : Promise.resolve([])), []);

  return (
    <div>
      <PageHeader title="Analytics" sub={user?.role === "DOCTOR" ? "Your own activity. Aggregated figures only: no names, no medical content." : "Practice-wide activity. Aggregated figures only."} />
      {config.metabaseUrl ? (
        <div className="card">
          <div className="card-head"><h2>Metabase dashboard</h2><span className="chip c-grey"><Lock size={11} /> read-only database account</span><div className="spacer" /><a href={config.metabaseUrl} target="_blank" rel="noreferrer">Open in Metabase <ExternalLink size={13} /></a></div>
          <iframe title="Metabase dashboard" src={config.metabaseUrl} style={{ width: "100%", height: "75vh", border: 0, borderTop: "1px solid var(--bd)" }} />
        </div>
      ) : !isMock ? (
        <div className="alert info"><div>Set <code>VITE_METABASE_DASHBOARD_URL</code> to embed the Metabase dashboard (connected to PostgreSQL with a read-only account).</div></div>
      ) : (
        <>
          <div className="alert info" style={{ marginBottom: 16 }}><LifeBuoy size={16} /><div><b>Preview</b> computed in the browser from the demo data with the same functions as the assistant. In production this page embeds the Metabase dashboard, which also provides the CSV exports.</div></div>
          {preview.loading && <Loading />}
          {preview.error && <ErrorBox error={preview.error} />}
          <div className="grid cols-2">
            {(preview.data ?? []).map((a, i) => (
              <div className="card pad" key={PREVIEW[i]}>
                <div className="row"><h2>{PREVIEW[i]}</h2><div className="spacer" />{a.table && <button className="btn ghost small" onClick={() => downloadCsv(PREVIEW[i], a.table!)}><Download size={14} /> CSV</button>}</div>
                <p className="muted" style={{ marginTop: 8 }}><RichText text={a.answer} /></p>
                {a.chart ? <BarChart spec={a.chart} /> : a.table && (
                  <table className="datatable"><thead><tr>{a.table.columns.map((c) => <th key={c}>{c}</th>)}</tr></thead><tbody>{a.table.rows.map((r, k) => <tr key={k}>{r.map((v, j) => <td key={j}>{v}</td>)}</tr>)}</tbody></table>
                )}
              </div>
            ))}
          </div>
        </>
      )}
    </div>
  );
}

export function AssistantPage() {
  useDocumentTitle("AI assistant");
  return (
    <div className="dash" style={{ "--aside": "380px" } as React.CSSProperties}>
      <AnalyticsAssistant />
      <div className="stack">
        <div className="card pad">
          <h2>How it works</h2>
          <ol className="muted" style={{ paddingLeft: 18, lineHeight: 1.6 }}>
            <li>You ask a question in plain language.</li>
            <li>The assistant picks one of five read-only functions: no-show rate, cancellations by weekday, number of appointments, occupancy, revenue.</li>
            <li>The backend computes the figures; doctors only get their own.</li>
            <li>Only these aggregates are used to write the answer. Names, identifiers and medical notes are never sent to the model.</li>
            <li>Every question is recorded in the audit log.</li>
          </ol>
          {isMock && <p className="small" style={{ color: "var(--warn)" }}>Demo mode: the answers come from a rule-based engine over the demo data (labelled "Rule-based preview"). With the backend module, a local Ollama model writes them ("AI-generated").</p>}
        </div>
        <div className="card pad">
          <h2>Help assistant</h2>
          <p className="muted">For questions about how to use the application, open <b>Help</b> at the bottom right of any page. It answers from the application guide (retrieval-augmented generation) with a local model.</p>
        </div>
      </div>
    </div>
  );
}
