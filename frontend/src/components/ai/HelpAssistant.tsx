import { useEffect, useRef, useState } from "react";
import { ArrowRight, LifeBuoy, X } from "lucide-react";
import { askHelp, type HelpAnswer } from "../../services/assistant";
import { ApiError } from "../../services/http";
import { useAuth } from "../../contexts/AuthContext";
import { RichText } from "../ui";

const SUGGESTIONS: Record<string, string[]> = {
  VISITOR: ["How do I create an account?", "Why was my password refused?", "Comment annuler mon rendez-vous ?"],
  PATIENT: ["Can I cancel my appointment tomorrow morning?", "How do I stop SMS reminders?", "Is it safe to pay by card online?"],
  DOCTOR: ["How do I write a prescription?", "How do I add my holidays?", "How is the no-show rate calculated?"],
  SECRETARY: ["How do I read a patient's diagnosis?", "A reminder shows failed, what should I check?", "How do I book a patient by phone?"],
  ADMIN: ["How do I change the cancellation deadline?", "Can I delete an entry from the audit log?", "How do I create a staff account?"],
};

interface Turn {
  question: string;
  answer?: HelpAnswer;
  error?: string;
  seconds?: number;
}

/**
 * Help assistant (RAG over the application guide), available on every page, visitors included.
 * The backend filters the guide by the caller's role before searching, refuses emergencies and medical questions,
 * and says when the guide does not cover a question instead of guessing.
 */
export function HelpAssistant() {
  const { user } = useAuth();
  const [open, setOpen] = useState(false);
  const [turns, setTurns] = useState<Turn[]>([]);
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const thread = useRef<HTMLDivElement>(null);
  const input = useRef<HTMLTextAreaElement>(null);
  const roleKey = user?.role ?? "VISITOR";

  useEffect(() => setTurns([]), [roleKey]); // a new role starts a new conversation
  useEffect(() => { if (open) input.current?.focus(); }, [open]);

  async function ask(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setText("");
    setBusy(true);
    setTurns((t) => [...t, { question: q }]);
    const start = performance.now();
    try {
      const answer = await askHelp(q);
      setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, answer, seconds: (performance.now() - start) / 1000 } : x)));
    } catch (e) {
      const error = e instanceof ApiError
        ? e.code === "ASSISTANT_DISABLED" ? "The assistant is switched off on the server (LLM_ENABLED=false)." : e.message
        : "The assistant is not available right now.";
      setTurns((t) => t.map((x, i) => (i === t.length - 1 ? { ...x, error } : x)));
    } finally {
      setBusy(false);
      setTimeout(() => thread.current?.scrollTo?.({ top: thread.current.scrollHeight, behavior: "smooth" }), 50);
    }
  }

  if (!open) {
    return (
      <button className="help-fab" onClick={() => setOpen(true)} aria-label="Open the help assistant">
        <LifeBuoy size={18} /> <span className="fab-label">Help</span>
      </button>
    );
  }

  return (
    <section className="card help-drawer" aria-label="Help assistant">
      <div className="ai-head">
        <div className="spark"><LifeBuoy size={16} /></div>
        <div>
          <h2>Help assistant</h2>
          <div className="small muted">Answers from the application guide · {user ? user.role.toLowerCase() : "visitor"}</div>
        </div>
        <button className="iconbtn right" onClick={() => setOpen(false)} aria-label="Close the help assistant"><X size={16} /></button>
      </div>
      <div className="thread" ref={thread} aria-live="polite" style={{ marginTop: 10 }}>
        {turns.length === 0 && (
          <div className="bubble-a small">
            Ask how to use the application: booking, cancelling, invoices, your account, your privacy… I only answer from the guide and never give medical advice.
          </div>
        )}
        {turns.map((turn, i) => (
          <div key={i} className="stack" style={{ gap: 8 }}>
            <div className="bubble-q">{turn.question}</div>
            {!turn.answer && !turn.error && <div className="bubble-a muted"><span className="spinner" /> Searching the guide…</div>}
            {turn.error && <div className="bubble-a"><span className="kind k-ERROR">Unavailable</span> {turn.error}</div>}
            {turn.answer && (
              <div className="bubble-a">
                <div className="row" style={{ marginBottom: 6 }}>
                  <span className={`kind k-${turn.answer.kind}`}>{turn.answer.kind === "ANSWER" ? "From the guide" : turn.answer.kind === "NOT_COVERED" ? "Not in the guide" : "Emergency"}</span>
                  {turn.answer.aiGenerated && <span className="pill">AI-generated</span>}
                  {turn.seconds !== undefined && <span className="small muted right">{turn.seconds.toFixed(1)} s</span>}
                </div>
                <RichText text={turn.answer.answer} />
                {turn.answer.sources.length > 0 && (
                  <ol className="sources">
                    {turn.answer.sources.map((s) => (
                      <li key={s.id}>
                        {s.title} <i>› {s.section}</i>
                        {s.status === "planned" && <span className="planned"> · not built yet</span>}
                      </li>
                    ))}
                  </ol>
                )}
              </div>
            )}
          </div>
        ))}
      </div>
      <div className="foot">
        <div className="chips" style={{ margin: "10px 0 0" }}>
          {SUGGESTIONS[roleKey].map((s) => <button key={s} onClick={() => ask(s)} disabled={busy}>{s}</button>)}
        </div>
        <form className="ask" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
          <label className="sr-only" htmlFor="help-q">Your question</label>
          <textarea id="help-q" ref={input} rows={1} value={text} maxLength={500} placeholder="Ask a question about the application…" onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); ask(text); } }} />
          <button className="send" type="submit" disabled={busy || !text.trim()} aria-label="Send"><ArrowRight size={16} /></button>
        </form>
        <div className="priv">Do not type medical details, passwords or ID numbers. In an emergency, call 190 (SAMU).</div>
      </div>
    </section>
  );
}
