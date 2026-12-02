import { en } from "./en";
import { de } from "./de";

/**
 * Interface languages. French is the source and the default: every text is written in French in the code and that text
 * is the key of the English and German dictionaries (en.ts, de.ts). A text missing from a dictionary stays in French.
 */
export type Lang = "fr" | "en" | "de";
export const LANGUAGES: { code: Lang; label: string; locale: string }[] = [
  { code: "fr", label: "Français", locale: "fr-FR" },
  { code: "en", label: "English", locale: "en-GB" },
  { code: "de", label: "Deutsch", locale: "de-DE" },
];

const DICTIONARIES: Record<Lang, Record<string, string>> = { fr: {}, en, de };
const STORAGE_KEY = "cabinet.lang";
const listeners = new Set<(l: Lang) => void>();

function initial(): Lang {
  try {
    const saved = localStorage.getItem(STORAGE_KEY);
    if (saved === "fr" || saved === "en" || saved === "de") return saved;
  } catch {
    /* storage unavailable: default language */
  }
  return "fr";
}

let current: Lang = initial();

export const getLanguage = (): Lang => current;

/** Locale of Intl formatters (dates, numbers) for the current language. */
export const getLocale = (): string => LANGUAGES.find((l) => l.code === current)!.locale;

export function setLanguage(lang: Lang) {
  if (lang === current) return;
  current = lang;
  try {
    localStorage.setItem(STORAGE_KEY, lang);
  } catch {
    /* the choice lasts for this page only */
  }
  document.documentElement.lang = lang;
  listeners.forEach((l) => l(lang));
}

export function onLanguageChange(listener: (l: Lang) => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/**
 * Translates a French text. `{name}` placeholders are replaced by `vars.name` in every language, so word order can differ:
 * t("Rendez-vous avec {doctor}", { doctor: "Dr X" }).
 */
export function t(text: string, vars?: Record<string, string | number | null | undefined>): string {
  const out = DICTIONARIES[current][text] ?? text;
  return vars ? out.replace(/\{(\w+)\}/g, (m, k: string) => (k in vars ? String(vars[k] ?? "") : m)) : out;
}

if (typeof document !== "undefined") document.documentElement.lang = current;
