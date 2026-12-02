import { useEffect, useState } from "react";
import { Globe } from "lucide-react";
import { LANGUAGES, getLanguage, onLanguageChange, setLanguage, t, type Lang } from "../i18n";

/** Language menu of the headers (French, English, German). The choice is kept in this browser. */
export function LanguageSwitcher() {
  const lang = useLanguage();
  const narrow = useNarrowScreen();
  return (
    <label className="lang-switch" title={t("Langue")}>
      <Globe size={15} aria-hidden="true" />
      <span className="sr-only">{t("Langue")}</span>
      <select value={lang} onChange={(e) => setLanguage(e.target.value as Lang)} data-testid="language-select">
        {LANGUAGES.map((l) => <option key={l.code} value={l.code} title={l.label}>{narrow ? l.code.toUpperCase() : l.label}</option>)}
      </select>
    </label>
  );
}

/** Current language; re-renders the component when it changes. */
export function useLanguage(): Lang {
  const [lang, setLang] = useState(getLanguage());
  useEffect(() => onLanguageChange(setLang), []);
  return lang;
}

/** Phones show the short codes (FR, EN, DE) so the header keeps one row. */
function useNarrowScreen(): boolean {
  const query = "(max-width: 600px)";
  const [narrow, setNarrow] = useState(() => typeof window !== "undefined" && !!window.matchMedia?.(query).matches);
  useEffect(() => {
    const m = window.matchMedia?.(query);
    if (!m) return;
    const update = () => setNarrow(m.matches);
    m.addEventListener("change", update);
    return () => m.removeEventListener("change", update);
  }, []);
  return narrow;
}
