import { useRef, useState } from "react";
import { ArrowRight, Sparkles } from "lucide-react";
import { askAnalytics, ANALYTICS_SUGGESTIONS, type AnalyticsAnswer } from "../../services/assistant";
import { ApiError } from "../../services/http";
import { BarChart } from "../BarChart";
import { RichText } from "../ui";

interface Turn {
  question: string;
  answer?: AnalyticsAnswer;
  error?: string;
}

/**
 * Analytics assistant (FR-6), as in the dashboard mockup: plain-language questions about the practice's activity,
 * answered with aggregated figures, a chart and the underlying data. Doctors get their own figures only.
 */
export function AnalyticsAssistant({ compact = false }: { compact?: boolean }) {
  const [turns, setTurns] = useState<Turn[]>([]);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [showData, setShowData] = useState<number | null>(null);
  const thread = useRef<HTMLDivElement>(null);

  async function ask(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setText("");
    setBusy(true);
    setTurns((t) => [...t, { question: q }]);
    try {
      const answer = await askAnalytics(q);
      setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, answer } : x)));
    } catch (e) {
      const error = e instanceof ApiError ? e.message : "The assistant is not available right now.";
      setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, error } : x)));
    } finally {
      setBusy(false);
      setTimeout(() => thread.current?.scrollTo?.({ top: thread.current.scrollHeight, behavior: "smooth" }), 50);
    }
  }

  return (
    <section className="card ai-panel" aria-label="Analytics assistant" style={compact ? { minHeight: 0 } : undefined}>
      <div className="ai-head">
        <div className="spark"><Sparkles size={16} /></div>
        <h2>Analytics assistant</h2>
        <span className="pill">Optional · FR-6</span>
      </div>

      <div className="thread" ref={thread} aria-live="polite">
        {turns.length === 0 && (
          <p className="muted small">Ask about no-shows, cancellations, appointments, occupancy or revenue. Answers use aggregated figures only.</p>
        )}
        {turns.map((turn, i) => (
          <div key={i} className="stack" style={{ gap: 10 }}>
            <div className="bubble-q">{turn.question}</div>
            {!turn.answer && !turn.error && <div className="bubble-a muted"><span className="spinner" /> Computing…</div>}
            {turn.error && <div className="bubble-a"><span className="kind k-ERROR">Error</span> {turn.error}</div>}
            {turn.answer && (
              <div className="bubble-a">
                <RichText text={turn.answer.answer} />
                {turn.answer.chart && <BarChart spec={turn.answer.chart} />}
                {!turn.answer.refused && (
                  <div className="src">
                    <span className="lbl">{turn.answer.aiGenerated ? "AI-generated" : "Rule-based preview"}</span>
                    <span>Source: {turn.answer.source}</span>
                    {turn.answer.table && (
                      <button className="link-btn right" onClick={() => setShowData(showData === i ? null : i)}>{showData === i ? "Hide data" : "View data"}</button>
                    )}
                  </div>
                )}
                {showData === i && turn.answer.table && (
                  <table className="datatable">
                    <thead><tr>{turn.answer.table.columns.map((c) => <th key={c}>{c}</th>)}</tr></thead>
                    <tbody>{turn.answer.table.rows.map((r, k) => <tr key={k}>{r.map((v, j) => <td key={j}>{v}</td>)}</tr>)}</tbody>
                  </table>
                )}
              </div>
            )}
          </div>
        ))}
      </div>

      <div className="chips">
        {ANALYTICS_SUGGESTIONS.slice(0, compact ? 3 : 5).map((s) => (
          <button key={s} onClick={() => ask(s)} disabled={busy}>{s}</button>
        ))}
      </div>
      <form className="ask" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
        <label className="sr-only" htmlFor="analytics-q">Ask about your practice statistics</label>
        <textarea id="analytics-q" rows={1} value={text} placeholder="Ask about your practice statistics…" onChange={(e) => setText(e.target.value)}
          onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); ask(text); } }} maxLength={500} />
        <button className="send" type="submit" disabled={busy || !text.trim()} aria-label="Send"><ArrowRight size={16} /></button>
      </form>
      <div className="priv">Only aggregated statistics are used. No patient data leaves the practice.</div>
    </section>
  );
}
