import { t } from "../i18n";
import { Link } from "react-router-dom";
import { Phone, Smartphone } from "lucide-react";

/**
 * OBS-13: the patient has two independent phone numbers (decision B-02), and this box says which is which, on both
 * pages where they are edited. Display only: the two fields and their behaviour are unchanged.
 */
export function PhoneNumbersHelp({ here }: { here: "account" | "contact" }) {
  return (
    <section className="card pad form phone-help" aria-labelledby="phone-help-title">
      <h2 id="phone-help-title">{t("Deux numéros de téléphone distincts")}</h2>
      <div className="phone-help-grid">
        <div className={`phone-help-item${here === "account" ? " here" : ""}`}>
          <div className="row" style={{ gap: 6 }}><Smartphone size={16} /><b>{t("Téléphone du compte")}</b>{here === "account" && <span className="chip c-blue">{t("sur cette page")}</span>}</div>
          <ul className="list small">
            <li>{t("Sert à votre")} <b>{t("compte de connexion")}</b>.</li>
            <li>{t("Peut être")} <b>{t("vérifié par SMS")}</b>.</li>
            <li>{t("Se modifie dans")} {here === "account" ? t("« Mon compte »") : <Link to="/account">{t("Mon compte")}</Link>}.</li>
          </ul>
        </div>
        <div className={`phone-help-item${here === "contact" ? " here" : ""}`}>
          <div className="row" style={{ gap: 6 }}><Phone size={16} /><b>{t("Téléphone de contact")}</b>{here === "contact" && <span className="chip c-blue">{t("sur cette page")}</span>}</div>
          <ul className="list small">
            <li>{t("Enregistré dans votre")} <b>{t("dossier patient")}</b>.</li>
            <li>{t("Sert au cabinet pour")} <b>{t("vous joindre")}</b> {t("; il n'est pas vérifié par SMS.")}</li>
            <li>{t("Se modifie dans")} {here === "contact" ? t("« Mes coordonnées »") : <Link to="/patient/profile">{t("Mes coordonnées")}</Link>}.</li>
          </ul>
        </div>
      </div>
      <p className="small muted" style={{ margin: 0 }}>{t("Modifier l'un ne change jamais l'autre. Vous pouvez indiquer le même numéro aux deux endroits.")}</p>
    </section>
  );
}
