import { useEffect, useRef, useState } from "react";
import { ArrowRight, LifeBuoy, X } from "lucide-react";
import { askHelp, type HelpAnswer } from "../../services/api/assistant";
import { messageFor } from "../../services/errors";
import { useAuth } from "../../contexts/AuthContext";
import { t } from "../../i18n";

/** Questions offered per role (written in French, translated like every text). */
const SUGGESTIONS: Record<string, string[]> = {
  VISITOR: ["Comment créer un compte ?", "Pourquoi mon mot de passe est-il refusé ?", "Comment prendre rendez-vous ?"],
  PATIENT: ["Comment annuler mon rendez-vous ?", "Comment payer une facture en ligne ?", "Qui peut voir mon dossier médical ?"],
  DOCTOR: ["Comment rédiger une ordonnance ?", "Comment déclarer une absence ?", "Comment finaliser une consultation ?"],
  SECRETARY: ["Comment créer un dossier patient ?", "Un e-mail est en échec, que faire ?", "Comment enregistrer un paiement ?"],
  ADMIN: ["Comment créer un compte pour un médecin ?", "Comment rattacher un compte patient ?", "Comment ajouter une prestation au tarif ?"],
};

interface Turn {
  question: string;
  answer?: HelpAnswer;
  error?: string;
  seconds?: number;
}

/**
 * Help assistant (optional AI, G-33): answers how to use the application from the user guide, on every page,
 * visitors included. The backend filters the guide by role, refuses medical questions, handles emergencies with a fixed
 * message, and says so when the guide does not cover a question instead of guessing.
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
  useEffect(() => {
    if (open) input.current?.focus();
  }, [open]);

  async function ask(question: string) {
    const q = question.trim();
    if (!q || busy) return;
    setText("");
    setBusy(true);
    setTurns((all) => [...all, { question: q }]);
    const start = performance.now();
    try {
      const answer = await askHelp(q);
      setTurns((all) => all.map((x, i) => (i === all.length - 1 ? { ...x, answer, seconds: (performance.now() - start) / 1000 } : x)));
    } catch (e) {
      setTurns((all) => all.map((x, i) => (i === all.length - 1 ? { ...x, error: messageFor(e) } : x)));
    } finally {
      setBusy(false);
      setTimeout(() => thread.current?.scrollTo?.({ top: thread.current.scrollHeight, behavior: "smooth" }), 50);
    }
  }

  if (!open) {
    return (
      <button className="help-fab" onClick={() => setOpen(true)} aria-label={t("Ouvrir l'assistant d'aide")} data-testid="help-open">
        <LifeBuoy size={18} /> <span className="fab-label">{t("Aide")}</span>
      </button>
    );
  }

  const kindLabel = (k: HelpAnswer["kind"]) => (k === "ANSWER" ? t("D'après le guide") : k === "NOT_COVERED" ? t("Absent du guide") : t("Urgence"));
  return (
    <section className="card help-drawer" aria-label={t("Assistant d'aide")}>
      <div className="ai-head">
        <div className="spark"><LifeBuoy size={16} /></div>
        <div>
          <h2>{t("Assistant d'aide")}</h2>
          <div className="small muted">{t("Réponses tirées du guide de l'application")}</div>
        </div>
        <button className="iconbtn right" onClick={() => setOpen(false)} aria-label={t("Fermer l'assistant d'aide")}><X size={16} /></button>
      </div>
      <div className="thread" ref={thread} aria-live="polite" style={{ marginTop: 10 }}>
        {turns.length === 0 && (
          <div className="bubble-a small">{t("Posez une question sur l'utilisation de l'application : rendez-vous, annulation, factures, votre compte… Je réponds uniquement à partir du guide et je ne donne jamais d'avis médical.")}</div>
        )}
        {turns.map((turn, i) => (
          <div key={i} className="stack" style={{ gap: 8 }}>
            <div className="bubble-q">{turn.question}</div>
            {!turn.answer && !turn.error && <div className="bubble-a muted"><span className="spinner" /> {t("Recherche dans le guide…")}</div>}
            {turn.error && <div className="bubble-a"><span className="kind k-ERROR">{t("Indisponible")}</span> {turn.error}</div>}
            {turn.answer && (
              <div className="bubble-a" data-testid="help-answer">
                <div className="row" style={{ marginBottom: 6 }}>
                  <span className={`kind k-${turn.answer.kind}`}>{kindLabel(turn.answer.kind)}</span>
                  {turn.answer.aiGenerated && <span className="pill">{t("Rédigé par l'IA")}</span>}
                  {turn.seconds !== undefined && <span className="small muted right">{turn.seconds.toFixed(1)} s</span>}
                </div>
                <RichText text={turn.answer.answer} />
                {turn.answer.sources.length > 0 && (
                  <ol className="sources">
                    {turn.answer.sources.map((s) => <li key={s.id}>{s.title} <i>› {s.section}</i></li>)}
                  </ol>
                )}
              </div>
            )}
          </div>
        ))}
      </div>
      <div className="foot">
        <div className="chips" style={{ margin: "10px 0 0" }}>
          {SUGGESTIONS[roleKey].map((s) => <button key={s} onClick={() => ask(t(s))} disabled={busy}>{t(s)}</button>)}
        </div>
        <form className="ask" onSubmit={(e) => { e.preventDefault(); ask(text); }}>
          <label className="sr-only" htmlFor="help-q">{t("Votre question")}</label>
          <textarea id="help-q" ref={input} rows={1} value={text} maxLength={500} placeholder={t("Posez une question sur l'application…")} onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); ask(text); } }} data-testid="help-input" />
          <button className="send" type="submit" disabled={busy || !text.trim()} aria-label={t("Envoyer")}><ArrowRight size={16} /></button>
        </form>
        <div className="priv">{t("N'écrivez ni détail médical, ni mot de passe, ni numéro d'identité. En cas d'urgence, appelez le SAMU au 190.")}</div>
      </div>
    </section>
  );
}

/** Renders **bold** and line breaks without innerHTML: a model's answer can never inject markup. */
export function RichText({ text }: { text: string }) {
  return (
    <>
      {text.split("\n").map((line, li) => (
        <span key={li}>
          {li > 0 && <br />}
          {line.split(/\*\*(.+?)\*\*/g).map((part, i) => (i % 2 ? <b key={i}>{part}</b> : <span key={i}>{part}</span>))}
        </span>
      ))}
    </>
  );
}
