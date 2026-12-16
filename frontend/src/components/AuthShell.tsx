import type { ReactNode } from "react";
import { HeroIllustration } from "../pages/public/HeroIllustration";
import { t } from "../i18n";

/** Account pages: the form and, beside it on wide screens, the illustration. `steps`: what follows the registration. */
export function AuthShell({ children, steps }: { children: ReactNode; steps?: boolean }) {
  return (
    <div className="auth-split">
      <div className="auth-main">{children}</div>
      <aside className="auth-side">
        <HeroIllustration />
        <div className="auth-side-text">
          {steps ? (
            <ol className="auth-steps">
              <li>{t("Créez votre compte")}</li>
              <li>{t("Choisissez un médecin et un créneau")}</li>
              <li>{t("Recevez la confirmation")}</li>
            </ol>
          ) : <p>{t("Vos rendez-vous, votre dossier médical et vos factures au même endroit.")}</p>}
        </div>
      </aside>
    </div>
  );
}
