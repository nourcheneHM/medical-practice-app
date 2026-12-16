import { useState } from "react";
import { Moon, Sun } from "lucide-react";
import { t } from "../i18n";
import { getTheme, setTheme } from "../theme";

/** Light / dark switch of the headers. The choice is kept in this browser. */
export function ThemeToggle() {
  const [theme, setCurrent] = useState(getTheme);
  const next = theme === "dark" ? "light" : "dark";
  const label = next === "dark" ? t("Passer en mode sombre") : t("Passer en mode clair");
  return (
    <button type="button" className="iconbtn theme-toggle" aria-label={label} title={label} onClick={() => { setTheme(next); setCurrent(next); }}>
      {next === "dark" ? <Moon size={17} /> : <Sun size={17} />}
    </button>
  );
}
