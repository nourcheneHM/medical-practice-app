import { Link } from "react-router-dom";
import { BellRing, CalendarCheck, FileLock2, Receipt, ShieldCheck, Stethoscope } from "lucide-react";
import { useDocumentTitle } from "../../hooks/useAsync";
import { PracticePhone } from "../../components/ui";

export function Home() {
  useDocumentTitle("Cabinet médical");
  return (
    <div className="pub-main">
      <section className="hero">
        <div>
          <span className="chip c-blue">Prise de rendez-vous en ligne</span>
          <h1 style={{ marginTop: 14 }}>Prenez rendez-vous en une minute et retrouvez votre dossier en toute sécurité.</h1>
          <p>Consultez les créneaux libres de nos médecins, recevez un rappel par e-mail la veille, et retrouvez vos factures, ordonnances et documents dans un espace protégé.</p>
          <div className="row">
            <Link to="/register" className="btn">Créer un compte</Link>
            <Link to="/login" className="btn secondary">J'ai déjà un compte</Link>
          </div>
        </div>
        <div className="hero-card">
          <h2 style={{ marginBottom: 10 }}>Bon à savoir</h2>
          {[
            ["Annulation en ligne", "jusqu'à 24 h avant"],
            ["Rappel par e-mail", "24 h avant le rendez-vous"],
            ["Paiement en ligne", "sécurisé (Stripe)"],
          ].map(([d, h]) => (
            <div className="row" key={d} style={{ justifyContent: "space-between", padding: "10px 0", borderBottom: "1px solid rgba(255,255,255,.18)" }}>
              <span>{d}</span><b>{h}</b>
            </div>
          ))}
          <p style={{ marginTop: 14, opacity: 0.92 }}>Pour déplacer un rendez-vous, appelez le cabinet<PracticePhone />. En cas d'urgence, appelez le SAMU au 190 : n'utilisez pas la prise de rendez-vous en ligne.</p>
        </div>
      </section>

      <section className="grid cols-3" style={{ marginTop: 34 }}>
        {[
          [<CalendarCheck key="i" />, "Créneaux en temps réel", "Seuls les créneaux libres sont proposés, et un créneau ne peut jamais être réservé deux fois."],
          [<BellRing key="i" />, "E-mails automatiques", "Confirmation, annulation, déplacement, et un rappel 24 heures avant votre rendez-vous."],
          [<FileLock2 key="i" />, "Dossier protégé", "Vos données médicales sont chiffrées et réservées à vos médecins. Vous voyez qui a consulté votre dossier."],
          [<Receipt key="i" />, "Factures en ligne", "Téléchargez vos factures et reçus, et réglez en ligne en toute sécurité."],
          [<Stethoscope key="i" />, "Suivi", "Vos consultations, ordonnances et documents, toujours à jour."],
          [<ShieldCheck key="i" />, "Confidentialité", "Le cabinet ne collecte que les données nécessaires à vos soins."],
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
