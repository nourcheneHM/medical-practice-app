import { useId } from "react";
import { Minus, Plus } from "lucide-react";
import { t } from "../i18n";

export type StepKind = "dosage" | "frequency" | "duration";

const LEADING = /^\s*(\d+(?:[.,]\d+)?)(.*)$/s;
/** Unit added when + is pressed on an empty field. */
const DEFAULT_UNIT: Record<StepKind, string> = { dosage: "", frequency: " fois par jour", duration: " jours" };

/** Dosage steps grow with the value (1, 5, 50, 250); frequency and duration move by 1. */
function stepFor(kind: StepKind, value: number): number {
  if (kind !== "dosage") return 1;
  return value < 10 ? 1 : value < 100 ? 5 : value < 1000 ? 50 : 250;
}

/** Keeps "jour"/"jours" and "semaine"/"semaines" in agreement with the number. */
function agree(rest: string, n: number): string {
  return rest.replace(/^(\s*)(jours?|semaines?)\b/i, (_, space: string, word: string) => {
    const singular = word.toLowerCase().replace(/s$/, "");
    return `${space}${n > 1 ? `${singular}s` : singular}`;
  });
}

/**
 * Applies + or − to a free-text value whose first word is a number ("500 mg", "2 fois par jour", "7 jours"), keeping the
 * rest as typed (OBS-20). Returns null when the text does not start with a number: the text stays as it is, since the
 * field remains free text (the API stores up to 200 characters, unchanged).
 */
export function stepText(text: string, direction: 1 | -1, kind: StepKind): string | null {
  if (!text.trim()) return direction > 0 ? `1${agree(DEFAULT_UNIT[kind], 1)}` : null;
  const m = LEADING.exec(text);
  if (!m) return null;
  const comma = m[1].includes(",");
  const decimals = (m[1].split(/[.,]/)[1] ?? "").length;
  const value = Number(m[1].replace(",", "."));
  const step = stepFor(kind, direction > 0 ? value : Math.max(0, value - 1e-9));
  const min = kind === "dosage" && value < 1 ? 0 : 1;
  const next = Math.max(min, Math.round((value + direction * step) * 10 ** decimals) / 10 ** decimals);
  if (next === value) return text;
  const shown = decimals ? next.toFixed(decimals) : String(next);
  return `${comma ? shown.replace(".", ",") : shown}${agree(m[2], next)}`;
}

/** Free-text input with optional − / + buttons and arrow keys (OBS-20). Typing always works; the buttons only help. */
export function StepperInput({ label, kind, value, onChange, placeholder, maxLength = 200 }: {
  label: string; kind: StepKind; value: string; onChange: (v: string) => void; placeholder?: string; maxLength?: number;
}) {
  const id = useId();
  const down = stepText(value, -1, kind);
  const up = stepText(value, 1, kind);
  const apply = (next: string | null) => { if (next !== null && next.length <= maxLength) onChange(next); };
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <div className="num-stepper">
        <button type="button" className="stepper-btn" onClick={() => apply(down)} disabled={down === null || down === value} aria-label={`Diminuer : ${label}`} tabIndex={-1}><Minus size={14} /></button>
        <input id={id} value={value} maxLength={maxLength} placeholder={placeholder} onChange={(e) => onChange(e.target.value)}
          onKeyDown={(e) => {
            if (e.key !== "ArrowUp" && e.key !== "ArrowDown") return;
            const next = e.key === "ArrowUp" ? up : down;
            if (next === null) return;
            e.preventDefault();
            apply(next);
          }}
          aria-describedby={`${id}-help`} />
        <button type="button" className="stepper-btn" onClick={() => apply(up)} disabled={up === null} aria-label={`Augmenter : ${label}`} tabIndex={-1}><Plus size={14} /></button>
      </div>
      <span id={`${id}-help`} className="sr-only">{t("Texte libre. Flèches haut et bas pour changer le nombre au début.")}</span>
    </div>
  );
}
