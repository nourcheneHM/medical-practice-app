import { Link } from "react-router-dom";
import { Phone, Smartphone } from "lucide-react";

/**
 * OBS-13: the patient has two independent phone numbers (decision B-02), and this box says which is which, on both
 * pages where they are edited. Display only: the two fields and their behaviour are unchanged.
 */
export function PhoneNumbersHelp({ here }: { here: "account" | "contact" }) {
  return (
    <section className="card pad form phone-help" aria-labelledby="phone-help-title">
      <h2 id="phone-help-title">Deux numéros de téléphone distincts</h2>
      <div className="phone-help-grid">
        <div className={`phone-help-item${here === "account" ? " here" : ""}`}>
          <div className="row" style={{ gap: 6 }}><Smartphone size={16} /><b>Téléphone du compte</b>{here === "account" && <span className="chip c-blue">sur cette page</span>}</div>
          <ul className="list small">
            <li>Sert à votre <b>compte de connexion</b>.</li>
            <li>Peut être <b>vérifié par SMS</b>.</li>
            <li>Se modifie dans {here === "account" ? "« Mon compte »" : <Link to="/account">Mon compte</Link>}.</li>
          </ul>
        </div>
        <div className={`phone-help-item${here === "contact" ? " here" : ""}`}>
          <div className="row" style={{ gap: 6 }}><Phone size={16} /><b>Téléphone de contact</b>{here === "contact" && <span className="chip c-blue">sur cette page</span>}</div>
          <ul className="list small">
            <li>Enregistré dans votre <b>dossier patient</b>.</li>
            <li>Sert au cabinet pour <b>vous joindre</b> ; il n'est pas vérifié par SMS.</li>
            <li>Se modifie dans {here === "contact" ? "« Mes coordonnées »" : <Link to="/patient/profile">Mes coordonnées</Link>}.</li>
          </ul>
        </div>
      </div>
      <p className="small muted" style={{ margin: 0 }}>Modifier l'un ne change jamais l'autre. Vous pouvez indiquer le même numéro aux deux endroits.</p>
    </section>
  );
}
