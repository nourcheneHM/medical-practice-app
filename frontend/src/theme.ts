/** Light or dark theme. index.html applies the saved choice (or the system setting) before the first paint. */
export type Theme = "light" | "dark";

/** Also read by the script of index.html. */
export const THEME_KEY = "cabinet.theme";

export const getTheme = (): Theme => (document.documentElement.dataset.theme === "dark" ? "dark" : "light");

export function setTheme(theme: Theme) {
  document.documentElement.dataset.theme = theme;
  try {
    localStorage.setItem(THEME_KEY, theme);
  } catch {
    /* the choice lasts for this page only */
  }
}
