import type {
  AddendumField, AlertType, AppointmentStatus, DocumentCategory, HistoryCategory, InvoiceStatus, NotificationStatus, NotificationType, PaymentMethod,
  PaymentState, PaymentStatus, Role, SkipReason,
} from "../types/domain";

/** French labels of the backend enumerations (G-37). */
export const ROLE: Record<Role, string> = { PATIENT: "Patient", DOCTOR: "Médecin", SECRETARY: "Secrétaire", ADMIN: "Administrateur" };

export const APPOINTMENT_STATUS: Record<AppointmentStatus, string> = {
  PLANIFIE: "Planifié", CONFIRME: "Confirmé", TERMINE: "Terminé", ANNULE: "Annulé", ABSENT: "Absent",
};

export const HISTORY_CATEGORY: Record<HistoryCategory, string> = {
  ALLERGY: "Allergie", MEDICAL_ANTECEDENT: "Antécédent médical", SURGICAL_ANTECEDENT: "Antécédent chirurgical",
  FAMILY_ANTECEDENT: "Antécédent familial", TREATMENT: "Traitement en cours", OTHER: "Autre",
};

export const ADDENDUM_FIELD: Record<AddendumField, string> = {
  REASON: "Motif", NOTES: "Notes cliniques", DIAGNOSIS: "Diagnostic", PATIENT_SUMMARY: "Résumé pour le patient", GENERAL: "Général",
};

export const DOCUMENT_CATEGORY: Record<DocumentCategory, string> = {
  LAB_RESULT: "Résultat d'analyse", IMAGING: "Imagerie", REPORT: "Compte rendu", PRESCRIPTION_SCAN: "Ordonnance scannée", OTHER: "Autre",
};

export const NOTIFICATION_TYPE: Record<NotificationType, string> = {
  APPOINTMENT_BOOKED: "Confirmation", APPOINTMENT_CANCELLED: "Annulation", APPOINTMENT_RESCHEDULED: "Déplacement", APPOINTMENT_REMINDER: "Rappel (24 h avant)",
};

export const NOTIFICATION_STATUS: Record<NotificationStatus, string> = {
  PENDING: "En attente", SENDING: "Envoi en cours", SENT: "Envoyé", FAILED: "Échec", SKIPPED: "Non envoyé", CANCELLED: "Annulé",
};

export const SKIP_REASON: Record<SkipReason, string> = {
  NO_RECIPIENT: "pas d'adresse", APPOINTMENT_CHANGED: "rendez-vous modifié", TOO_LATE: "trop tard",
};

export const INVOICE_STATUS: Record<InvoiceStatus, string> = { DRAFT: "Brouillon", ISSUED: "Émise", PAID: "Payée", CANCELLED: "Annulée" };

export const PAYMENT_STATE: Record<PaymentState, string> = { UNPAID: "Non payée", PARTIALLY_PAID: "Partiellement payée", PAID: "Payée" };

export const PAYMENT_METHOD: Record<PaymentMethod, string> = {
  CASH: "Espèces", CHEQUE: "Chèque", CARD_TERMINAL: "Carte (terminal du cabinet)", BANK_TRANSFER: "Virement", STRIPE_CHECKOUT: "Paiement en ligne",
};

export const PAYMENT_STATUS: Record<PaymentStatus, string> = { VALID: "Valide", CORRECTED: "Corrigé" };

export const ALERT_TYPE: Record<AlertType, string> = {
  AMOUNT_MISMATCH: "Montant différent", CURRENCY_MISMATCH: "Devise différente", INVOICE_MISMATCH: "Facture différente", LATE_PAYMENT: "Paiement tardif",
  UNKNOWN_SESSION: "Session inconnue", REJECTED_INVALID: "Événement invalide rejeté", REJECTED_LIVE_MODE: "Mode réel rejeté", WEBHOOK_MISSING: "Confirmation Stripe manquante",
};

export const AUDIT_ACTION: Record<string, string> = {
  READ: "Lecture", CREATE: "Création", UPDATE: "Modification", DELETE: "Suppression", DOWNLOAD: "Téléchargement", ASSIGN: "Attribution",
  REVOKE: "Retrait", LINK: "Rattachement", INTEGRITY_FAILURE: "Échec d'intégrité", ISSUE: "Émission", CANCEL: "Annulation",
  RECORD_PAYMENT: "Paiement enregistré", CORRECT_PAYMENT: "Paiement corrigé", RESOLVE_ALERT: "Alerte traitée", EXPORT: "Export", WEBHOOK: "Webhook",
};

export const AUDIT_TARGET: Record<string, string> = {
  MEDICAL_RECORD: "Dossier médical", MEDICAL_HISTORY_LIST: "Antécédents (liste)", MEDICAL_HISTORY_ENTRY: "Antécédent", CONSULTATION: "Consultation",
  CONSULTATION_LIST: "Consultations (liste)", CONSULTATION_ADDENDUM: "Addendum", PRESCRIPTION: "Ordonnance", PRESCRIPTION_LIST: "Ordonnances (liste)",
  MEDICAL_DOCUMENT: "Document", MEDICAL_DOCUMENT_LIST: "Documents (liste)", AUDIT_LOG: "Journal d'audit", PATIENT_ACCESS_LOG: "Journal d'accès patient",
  PATIENT: "Dossier patient", DOCTOR_PATIENT_ASSIGNMENT: "Attribution", INVOICE: "Facture", PAYMENT: "Paiement", PAYMENT_CORRECTION: "Correction de paiement",
  BILLING_ALERT: "Alerte de paiement", BILLING_EXPORT: "Export facturation", REPORTING_EXPORT: "Export statistiques", PRACTICE_STAMP: "Cachet du cabinet", USER_ROLE: "Rôle utilisateur",
};

export const label = (map: Record<string, string>, key: string | null | undefined) => (key ? map[key] ?? key : "-");
