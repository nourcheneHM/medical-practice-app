import { ApiError } from "./http";
import { fmtDateTime, fmtTnd } from "../utils/format";
import { config } from "../config";
import { t } from "../i18n";

/**
 * One place that turns an API error into a message for the user (G-38). Switches on the stable `code`; the backend's
 * `detail` (English, may change) is only a fallback for CONFLICT. Never shows a stack or an internal message.
 */
const MESSAGES: Record<string, string> = {
  NETWORK_ERROR: "Le serveur ne répond pas. Vérifiez votre connexion et réessayez.",
  UNAUTHENTICATED: "Votre session a expiré. Reconnectez-vous.",
  PASSWORD_CHANGE_REQUIRED: "Vous devez d'abord changer votre mot de passe.",
  ACCESS_DENIED: "Action non autorisée.",
  NOT_FOUND: "Introuvable ou non accessible.",
  VALIDATION_FAILED: "Certains champs sont invalides.",
  MALFORMED_REQUEST: "La demande n'a pas pu être traitée.",
  BAD_REQUEST: "La demande n'a pas pu être traitée.",
  INTERNAL_ERROR: "Erreur technique, réessayez.",
  // account
  INVALID_CREDENTIALS: "Email ou mot de passe incorrect. Après plusieurs échecs, le compte est temporairement bloqué.",
  EMAIL_NOT_VERIFIED: "Votre adresse e-mail n'est pas encore vérifiée.",
  ACCOUNT_DISABLED: "Ce compte est désactivé. Contactez le cabinet.",
  INVALID_TOKEN: "Ce lien est invalide, a expiré ou a déjà été utilisé.",
  INVALID_CURRENT_PASSWORD: "Le mot de passe actuel est incorrect.",
  PHONE_VERIFICATION_FAILED: "La vérification du numéro a échoué. Recommencez.",
  PHONE_ALREADY_VERIFIED: "Ce numéro est déjà vérifié sur un autre compte.",
  PHONE_VERIFICATION_UNAVAILABLE: "La vérification par SMS n'est pas disponible pour le moment.",
  EMAIL_ALREADY_EXISTS: "Un compte utilise déjà cette adresse e-mail.",
  ROLE_CHANGE_NOT_ALLOWED: "Ce changement de rôle n'est pas autorisé.",
  CANNOT_MODIFY_SELF: "Vous ne pouvez pas désactiver votre propre compte ni changer votre propre rôle.",
  // patients
  DUPLICATE_PATIENT: "Un dossier existe déjà avec les mêmes nom, prénom et date de naissance.",
  PATIENT_PROFILE_PENDING: "Votre dossier est en cours de vérification par le cabinet.",
  PATIENT_ALREADY_LINKED: "Ce dossier est déjà rattaché à un autre compte.",
  PATIENT_BIRTH_DATE_MISSING: "Ce compte n'a pas de date de naissance : demandez au secrétariat de créer le dossier, puis rattachez-le.",
  ASSIGNMENT_EXISTS: "Ce médecin est déjà attribué à ce patient.",
  NOT_A_DOCTOR: "Ce compte n'est pas un médecin actif.",
  // scheduling
  SLOT_UNAVAILABLE: "Ce créneau n'est plus disponible.",
  SLOT_CONFLICT: "Ce créneau vient d'être pris. Choisissez-en un autre.",
  PATIENT_OVERLAP: "Le patient a déjà un rendez-vous à cette heure.",
  INVALID_STATUS_TRANSITION: "Ce rendez-vous a déjà été modifié.",
  UNAVAILABILITY_CONFLICT: "Des rendez-vous chevauchent cette indisponibilité.",
  CANCELLATION_TOO_LATE: "L'annulation en ligne n'est plus possible.",
  // medical
  CONSULTATION_FINALIZED: "Cette consultation est finalisée : ajoutez un addendum.",
  NOT_AUTHOR: "Seul l'auteur peut modifier cet élément.",
  MEDICAL_RECORD_READ_ONLY: "Ce dossier est archivé : il est en lecture seule.",
  DOCUMENT_TYPE_NOT_ALLOWED: "Seuls les fichiers PDF, JPEG ou PNG sont acceptés.",
  DOCUMENT_TOO_LARGE: "Le fichier dépasse 10 Mo.",
  STAMP_FILE_INVALID: "Image refusée : PNG ou JPEG lisible, de 50 à 2000 pixels de côté.",
  STAMP_FILE_TOO_LARGE: "L'image du cachet dépasse 512 Ko (aussi après conversion en PNG).",
  STAMP_NOT_SET: "Aucun cachet n'est enregistré.",
  DOCUMENT_INTEGRITY_FAILED: "Ce document ne peut pas être ouvert, le cabinet a été prévenu.",
  // notifications
  NOTIFICATION_NOT_RESENDABLE: "Cet e-mail ne peut plus être renvoyé : il ne correspondrait plus au rendez-vous.",
  // billing
  INVALID_AMOUNT: "Montant invalide (3 décimales au maximum).",
  CARD_NUMBER_NOT_ALLOWED: "La référence ressemble à un numéro de carte : n'en saisissez jamais.",
  INVOICE_NOT_EDITABLE: "Cette facture n'est plus un brouillon.",
  INVOICE_ALREADY_EXISTS: "Ce rendez-vous a déjà une facture.",
  INVALID_INVOICE_STATUS: "Opération impossible dans l'état actuel de la facture.",
  APPOINTMENT_NOT_BILLABLE: "Seul un rendez-vous terminé peut être facturé.",
  AMOUNT_EXCEEDS_BALANCE: "Le montant dépasse le solde de la facture.",
  ONLINE_PAYMENT_NOT_AVAILABLE: "Le paiement en ligne n'est pas possible pour ce solde : à régler au cabinet.",
  ONLINE_PAYMENT_IN_PROGRESS: "Paiement en ligne en cours de vérification.",
  PAYMENT_ALERT_UNRESOLVED: "Alerte de paiement à traiter par l'administrateur.",
  INVOICE_HAS_PAYMENTS: "Une facture qui a reçu un paiement ne peut pas être annulée.",
  PAYMENT_NOT_CORRECTABLE: "Ce paiement ne peut pas être corrigé.",
  ALERT_ALREADY_RESOLVED: "Cette alerte est déjà traitée.",
  BILLING_NOT_CONFIGURED: "La facturation n'est pas configurée sur le serveur.",
  PAYMENT_PROVIDER_UNAVAILABLE: "Paiement en ligne indisponible, réessayez plus tard.",
  // optional AI assistant
  ASSISTANT_DISABLED: "L'assistant n'est pas activé dans ce cabinet.",
  ASSISTANT_UNAVAILABLE: "L'assistant ne répond pas pour le moment. Réessayez dans un instant.",
};

export function messageFor(error: unknown): string {
  if (!(error instanceof ApiError)) return t(MESSAGES.INTERNAL_ERROR);
  const e = error;
  switch (e.code) {
    case "CANCELLATION_TOO_LATE": {
      const until = typeof e.extra.cancellableUntil === "string" ? e.extra.cancellableUntil : null;
      const limit = until ? t("L'annulation en ligne n'est plus possible (limite : {until}).", { until: fmtDateTime(until) }) : t("L'annulation en ligne n'est plus possible.");
      const call = config.practicePhone ? t("Appelez le cabinet au {phone}.", { phone: config.practicePhone }) : t("Appelez le cabinet.");
      return `${limit} ${call}`;
    }
    case "AMOUNT_EXCEEDS_BALANCE":
      return typeof e.extra.balance === "string" ? t("Le montant dépasse le solde ({balance}).", { balance: fmtTnd(e.extra.balance) }) : t(MESSAGES.AMOUNT_EXCEEDS_BALANCE);
    case "ONLINE_PAYMENT_IN_PROGRESS":
      return e.retryAfter ? t("Paiement en ligne en cours de vérification, réessayez dans {n} min.", { n: Math.max(1, Math.ceil(e.retryAfter / 60)) }) : t(MESSAGES.ONLINE_PAYMENT_IN_PROGRESS);
    case "DUPLICATE_PATIENT": {
      const nums = Array.isArray(e.extra.duplicateFileNumbers) ? (e.extra.duplicateFileNumbers as string[]).join(", ") : "";
      return nums ? `${t(MESSAGES.DUPLICATE_PATIENT)} (${nums})` : t(MESSAGES.DUPLICATE_PATIENT);
    }
    case "CONFLICT":
      return e.message || t("Conflit avec les données actuelles.");
  }
  if (MESSAGES[e.code]) return t(MESSAGES[e.code]);
  if (e.status >= 500) return t(MESSAGES.INTERNAL_ERROR);
  return t(e.status === 404 ? MESSAGES.NOT_FOUND : e.status === 403 ? MESSAGES.ACCESS_DENIED : MESSAGES.BAD_REQUEST);
}
