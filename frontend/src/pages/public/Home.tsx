import { Link } from "react-router-dom";
import { BellRing, CalendarCheck, FileLock2, Receipt, ShieldCheck, Stethoscope } from "lucide-react";
import { useDocumentTitle } from "../../hooks/useAsync";
import { PracticePhone } from "../../components/ui";
import { t } from "../../i18n";

export function Home() {
  useDocumentTitle(t("Cabinet médical"));
  return (
    <div className="pub-main">
      <section className="hero">
        <div>
          <span className="chip c-blue">{t("Prise de rendez-vous en ligne")}</span>
          <h1 style={{ marginTop: 14 }}>{t("Prenez rendez-vous en une minute et retrouvez votre dossier en toute sécurité.")}</h1>
          <p>{t("Consultez les créneaux libres de nos médecins, recevez un rappel par e-mail la veille, et retrouvez vos factures, ordonnances et documents dans un espace protégé.")}</p>
          <div className="row">
            <Link to="/register" className="btn">{t("Créer un compte")}</Link>
            <Link to="/login" className="btn secondary">{t("J'ai déjà un compte")}</Link>
          </div>
        </div>
        <div className="hero-card">
          <h2 style={{ marginBottom: 10 }}>{t("Bon à savoir")}</h2>
          {[
            [t("Annulation en ligne"), t("jusqu'à 24 h avant")],
            [t("Rappel par e-mail"), t("24 h avant le rendez-vous")],
            [t("Paiement en ligne"), t("sécurisé (Stripe)")],
          ].map(([d, h]) => (
            <div className="row" key={d} style={{ justifyContent: "space-between", padding: "10px 0", borderBottom: "1px solid rgba(255,255,255,.18)" }}>
              <span>{d}</span><b>{h}</b>
            </div>
          ))}
          <p style={{ marginTop: 14, opacity: 0.92 }}>{t("Pour déplacer un rendez-vous, appelez le cabinet")}<PracticePhone />{t(". En cas d'urgence, appelez le SAMU au 190 : n'utilisez pas la prise de rendez-vous en ligne.")}</p>
        </div>
      </section>

      <section className="grid cols-3" style={{ marginTop: 34 }}>
        {[
          [<CalendarCheck key="i" />, t("Créneaux en temps réel"), t("Seuls les créneaux libres sont proposés, et un créneau ne peut jamais être réservé deux fois.")],
          [<BellRing key="i" />, t("E-mails automatiques"), t("Confirmation, annulation, déplacement, et un rappel 24 heures avant votre rendez-vous.")],
          [<FileLock2 key="i" />, t("Dossier protégé"), t("Vos données médicales sont chiffrées et réservées à vos médecins. Vous voyez qui a consulté votre dossier.")],
          [<Receipt key="i" />, t("Factures en ligne"), t("Téléchargez vos factures et reçus, et réglez en ligne en toute sécurité.")],
          [<Stethoscope key="i" />, t("Suivi"), t("Vos consultations, ordonnances et documents, toujours à jour.")],
          [<ShieldCheck key="i" />, t("Confidentialité"), t("Le cabinet ne collecte que les données nécessaires à vos soins.")],
        ].map(([icon, title, text]) => (
          <div className="card pad" key={String(title)}>
            <div className="spark" style={{ marginBottom: 10 }}>{icon}</div>
            <h3>{title}</h3>
            <p className="muted" style={{ marginTop: 6 }}>{text}</p>
          </div>
        ))}
      </section>
    </div>
  );
}
