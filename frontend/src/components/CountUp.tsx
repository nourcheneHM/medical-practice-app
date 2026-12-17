import { useEffect, useRef, useState } from "react";
import { motionAllowed } from "../hooks/motion";
import { getLanguage } from "../i18n";

/** A quantity, with its unit or not: "1 234", "25,0 %", "48 h", "1.234,500 TND". A date or a time is not counted. */
const QUANTITY = /^\d[\d\s.,]*(%|h|[A-Z]{3})?$/;

/** The figure at a part (0 to 1) of its value, written like the final one: same separators, decimals and unit. */
export function partOf(text: string, part: number): string {
  const digits = text.replace(/\D/g, "");
  const now = String(Math.round(Number(digits) * part)).padStart(digits.length, "0");
  let i = 0;
  const group = { fr: "\\s", en: ",", de: "\\." }[getLanguage()];
  return text.replace(/\d/g, () => now[i++]).replace(new RegExp(`^(?:0${group}?)+(?=\\d)`), "");
}

/** A key figure counts up to its value the first time it shows. */
export function CountUp({ text }: { text: string }) {
  const [part, setPart] = useState(() => (motionAllowed() && QUANTITY.test(text) ? 0 : 1));
  const start = useRef(0);
  useEffect(() => {
    if (part === 1) return;
    const frame = requestAnimationFrame((now) => {
      start.current ||= now;
      const x = Math.min(1, (now - start.current) / 1400);
      setPart(x === 1 ? 1 : Math.max(0.0001, 1 - (1 - x) ** 4));
    });
    return () => cancelAnimationFrame(frame);
  });
  return <>{part === 1 ? text : partOf(text, part)}</>;
}
