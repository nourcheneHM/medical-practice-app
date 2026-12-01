import { useEffect } from "react";
import { Link, useLocation } from "react-router-dom";
import {
  ArrowRight, BellRing, CalendarCheck, CalendarClock, CreditCard, FileLock2, Receipt, ShieldCheck, Siren, Stethoscope, UserPlus,
  UserRoundCog, Eye, MailCheck, Phone,
} from "lucide-react";
import { useDocumentTitle } from "../../hooks/useAsync";
import { PracticePhone } from "../../components/ui";
import { useAuth, homeFor } from "../../contexts/AuthContext";
import { HeroIllustration } from "./HeroIllustration";

/** Section anchors of the landing page, also used by the links of the public header. */
export const HOME_SECTIONS = [
  { id: "services", label: "Services" },
  { id: "rendez-vous", label: "Rendez-vous" },
  { id: "cabinet", label: "Le cabinet" },
] as const;

/** What the application actually offers: every card describes an existing feature. */
const SERVICES = [
  { icon: <CalendarCheck />, title: "Créneaux en temps réel", text: "Seuls les créneaux libres sont proposés, et un créneau ne peut jamais être réservé deux fois." },
  { icon: <BellRing />, title: "E-mails automatiques", text: "Confirmation, annulation, déplacement, et un rappel 24 heures avant votre rendez-vous." },
  { icon: <FileLock2 />, title: "Dossier protégé", text: "Vos données médicales sont chiffrées et réservées à vos médecins. Vous voyez qui a consulté votre dossier." },
  { icon: <Receipt />, title: "Factures en ligne", text: "Téléchargez vos factures et reçus, et réglez en ligne en toute sécurité." },
  { icon: <Stethoscope />, title: "Suivi", text: "Vos consultations, ordonnances et documents, toujours à jour." },
  { icon: <ShieldCheck />, title: "Confidentialité", text: "Le cabinet ne collecte que les données nécessaires à vos soins." },
];

export function Home() {
  useDocumentTitle("Cabinet médical");
  const { user } = useAuth();
  const { hash } = useLocation();

  // Links of the header point to "/#section": scroll to the section once the page is shown.
  useEffect(() => {
    if (!hash) return;
    const target = document.getElementById(decodeURIComponent(hash.slice(1)));
    target?.scrollIntoView?.({ block: "start" });
  }, [hash]);

  return (
    <div className="lp">
      <section className="lp-hero" aria-labelledby="lp-title">
        <div className="lp-wrap lp-hero-grid">
          <div className="lp-hero-text">
            <span className="chip c-brand">Prise de rendez-vous en ligne</span>
            <h1 id="lp-title">Prenez rendez-vous en ligne et retrouvez votre dossier en toute sécurité.</h1>
            <p className="lp-lead">
              Consultez les créneaux libres de nos médecins, recevez un rappel par e-mail la veille, et retrouvez vos factures,
              ordonnances et documents dans un espace protégé.
            </p>
            <div className="lp-cta">
              {user ? (
                <Link to={homeFor(user.role)} className="btn lp-btn">
                  {user.role === "PATIENT" ? "Accéder à mon espace" : "Espace professionnel"} <ArrowRight size={17} />
                </Link>
              ) : (
                <>
                  <Link to="/register" className="btn lp-btn">Créer un compte <ArrowRight size={17} /></Link>
                  <Link to="/login" className="btn secondary lp-btn">J'ai déjà un compte</Link>
                </>
              )}
            </div>
            <ul className="lp-facts" aria-label="Bon à savoir">
              <li><CalendarClock size={18} aria-hidden="true" /><span><b>Annulation en ligne</b> jusqu'à 24 h avant</span></li>
              <li><MailCheck size={18} aria-hidden="true" /><span><b>Rappel par e-mail</b> 24 h avant le rendez-vous</span></li>
              <li><CreditCard size={18} aria-hidden="true" /><span><b>Paiement en ligne</b> sécurisé (Stripe)</span></li>
            </ul>
          </div>
          <div className="lp-hero-art">
            <HeroIllustration />
          </div>
        </div>
      </section>

      <section id="services" className="lp-section" aria-labelledby="lp-services">
        <div className="lp-wrap">
          <header className="lp-head">
            <span className="lp-eyebrow">Services</span>
            <h2 id="lp-services">Votre suivi médical, en ligne</h2>
            <p className="muted">Tout ce que votre espace patient vous permet de faire, sans vous déplacer.</p>
          </header>
          <div className="lp-services">
            {SERVICES.map((s) => (
              <article className="lp-card" key={s.title}>
                <div className="lp-icon" aria-hidden="true">{s.icon}</div>
                <h3>{s.title}</h3>
                <p className="muted">{s.text}</p>
              </article>
            ))}
          </div>
        </div>
      </section>

      <section id="rendez-vous" className="lp-section lp-band" aria-labelledby="lp-steps">
        <div className="lp-wrap">
          <header className="lp-head">
            <span className="lp-eyebrow">Rendez-vous</span>
            <h2 id="lp-steps">Comment prendre rendez-vous</h2>
          </header>
          <ol className="lp-steps">
            <li>
              <span className="lp-step-no" aria-hidden="true">1</span>
              <UserPlus className="lp-step-icon" aria-hidden="true" />
              <h3>Créez votre compte</h3>
              <p className="muted">Inscrivez-vous avec votre adresse e-mail et confirmez-la. Le cabinet rattache ensuite votre compte à votre dossier patient.</p>
            </li>
            <li>
              <span className="lp-step-no" aria-hidden="true">2</span>
              <CalendarCheck className="lp-step-icon" aria-hidden="true" />
              <h3>Choisissez un médecin et un créneau</h3>
              <p className="muted">Seuls les créneaux encore libres vous sont proposés.</p>
            </li>
            <li>
              <span className="lp-step-no" aria-hidden="true">3</span>
              <MailCheck className="lp-step-icon" aria-hidden="true" />
              <h3>Recevez la confirmation</h3>
              <p className="muted">Un e-mail confirme votre rendez-vous, puis un rappel vous est envoyé 24 heures avant.</p>
            </li>
            <li>
              <span className="lp-step-no" aria-hidden="true">4</span>
              <CalendarClock className="lp-step-icon" aria-hidden="true" />
              <h3>Gérez vos rendez-vous</h3>
              <p className="muted">Annulez en ligne jusqu'à 24 h avant. Pour déplacer un rendez-vous, appelez le cabinet<PracticePhone />.</p>
            </li>
          </ol>
          <div className="alert bad lp-urgent" role="note">
            <Siren size={18} aria-hidden="true" />
            <span><b>Urgence :</b> appelez le SAMU au <a href="tel:190">190</a>. N'utilisez pas la prise de rendez-vous en ligne.</span>
          </div>
        </div>
      </section>

      <section id="cabinet" className="lp-section" aria-labelledby="lp-practice">
        <div className="lp-wrap">
          <header className="lp-head">
            <span className="lp-eyebrow">Le cabinet</span>
            <h2 id="lp-practice">Qui s'occupe de vous</h2>
            <p className="muted">Chacun n'accède qu'aux informations dont il a besoin pour son rôle.</p>
          </header>
          <div className="lp-team">
            <article className="lp-card lp-team-card">
              <div className="lp-icon" aria-hidden="true"><Stethoscope /></div>
              <h3>Les médecins</h3>
              <p className="muted">Ils assurent vos consultations, tiennent votre dossier médical et rédigent vos ordonnances. Votre dossier leur est réservé.</p>
            </article>
            <article className="lp-card lp-team-card">
              <div className="lp-icon" aria-hidden="true"><UserRoundCog /></div>
              <h3>Le secrétariat</h3>
              <p className="muted">Il gère l'agenda, vos rendez-vous et la facturation, sans accès au contenu médical de votre dossier.</p>
            </article>
            <article className="lp-card lp-team-card">
              <div className="lp-icon" aria-hidden="true"><Eye /></div>
              <h3>Vous</h3>
              <p className="muted">Vous retrouvez vos rendez-vous, documents et factures, et vous voyez qui a consulté votre dossier.</p>
            </article>
          </div>
          <div className="lp-contact">
            <div className="lp-contact-icon" aria-hidden="true"><Phone size={20} /></div>
            <div>
              <h3>Une question ?</h3>
              <p className="muted">Appelez le cabinet<PracticePhone />. Pour toute urgence, appelez le SAMU au 190.</p>
            </div>
            {!user && <Link to="/register" className="btn lp-btn lp-contact-cta">Créer un compte</Link>}
          </div>
        </div>
      </section>
    </div>
  );
}
