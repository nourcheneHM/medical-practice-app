import { t } from "./i18n";
import { BrowserRouter } from "react-router-dom";
import { AuthProvider } from "./contexts/AuthContext";
import { ToastProvider } from "./contexts/ToastContext";
import { AppRoutes } from "./routes/AppRoutes";
import { useLanguage } from "./components/LanguageSwitcher";

export function App() {
  // A language change re-renders every page in the new language; the session (AuthProvider) is kept.
  const lang = useLanguage();
  return (
    <BrowserRouter>
      <AuthProvider>
        <ToastProvider>
          <a href="#main" className="sr-only">{t("Aller au contenu")}</a>
          <AppRoutes key={lang} />
        </ToastProvider>
      </AuthProvider>
    </BrowserRouter>
  );
}
