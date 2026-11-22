import { en } from "./en";

/**
 * Minimal translation layer (NFR-14): English now, French and Arabic later.
 * To add a language: create fr.ts with the same keys, add it below, and set <html lang dir>.
 * Arabic needs dir="rtl"; the layout uses flex and logical spacing so it can be mirrored.
 */
const dictionaries = { en } as const;
type Lang = keyof typeof dictionaries;
export type MessageKey = keyof typeof en;

let lang: Lang = "en";

export function setLanguage(next: Lang) {
  lang = next;
  document.documentElement.lang = next;
  document.documentElement.dir = "ltr";
}

export function t(key: MessageKey, vars?: Record<string, string | number>): string {
  let text: string = dictionaries[lang][key] ?? key;
  if (vars) {
    for (const [k, v] of Object.entries(vars)) text = text.replaceAll(`{${k}}`, String(v));
  }
  return text;
}
