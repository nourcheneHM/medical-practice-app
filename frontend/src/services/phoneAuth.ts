import { t } from "../i18n";
import { config } from "../config";
import { ApiError } from "./http";
import { isValidE164, toE164 } from "../utils/format";

/**
 * Verification of the ACCOUNT phone by one-time code (api-phase1.md, decision B-02): the Firebase JS SDK sends the SMS
 * and checks the code, then gives an ID token that the backend verifies (same Firebase project) within 5 minutes.
 * The patient-file phone is never verified.
 */
export const firebaseConfigured = Boolean(config.firebase.apiKey && config.firebase.projectId && config.firebase.appId && config.firebase.authDomain);

export interface PendingVerification {
  /** Checks the code and returns the Firebase ID token to send to POST /auth/phone/verify. */
  confirm(code: string): Promise<string>;
  /** Releases the reCAPTCHA. Safe to call several times, and after confirm(). */
  cancel(): void;
}

const FIREBASE_ERRORS: Record<string, string> = {
  "auth/invalid-phone-number": "Numéro invalide. Utilisez le format international, par exemple +216 20 123 456.",
  "auth/missing-phone-number": "Indiquez d'abord un numéro.",
  "auth/too-many-requests": "Trop de tentatives. Patientez quelques minutes.",
  "auth/quota-exceeded": "Le quota de SMS est atteint. Réessayez plus tard.",
  "auth/invalid-verification-code": "Le code est incorrect.",
  "auth/code-expired": "Le code a expiré. Demandez-en un nouveau.",
  "auth/captcha-check-failed": "La vérification de sécurité a échoué. Rechargez la page.",
  "auth/unauthorized-domain": "Cette adresse n'est pas autorisée dans le projet Firebase.",
  "auth/operation-not-allowed": "La connexion par téléphone n'est pas activée dans le projet Firebase.",
  "auth/network-request-failed": "Firebase est injoignable. Vérifiez la connexion.",
};

function firebaseError(e: unknown): ApiError {
  const code = (e as { code?: string })?.code ?? "";
  return new ApiError(400, code || "FIREBASE_ERROR", (FIREBASE_ERRORS[code] ? t(FIREBASE_ERRORS[code]) : null) ?? t("La vérification a échoué. Recommencez."));
}

export function firebaseMessage(e: unknown): string | null {
  return e instanceof ApiError && (e.code.startsWith("auth/") || e.code === "FIREBASE_ERROR" || e.code === "FIREBASE_NOT_CONFIGURED") ? e.message : null;
}

/** Sends the code (nothing is sent for a Firebase test number) and returns a handle to confirm it. */
export async function startPhoneVerification(phone: string, recaptchaHost: HTMLElement): Promise<PendingVerification> {
  const e164 = toE164(phone);
  if (!isValidE164(e164)) throw new ApiError(400, "auth/invalid-phone-number", t(FIREBASE_ERRORS["auth/invalid-phone-number"]));
  if (!firebaseConfigured) throw new ApiError(501, "FIREBASE_NOT_CONFIGURED", t("La vérification par SMS n'est pas configurée (VITE_FIREBASE_* dans .env.local)."));

  // Loaded on demand: the SDK only weighs on the account screen.
  const [{ getApps, initializeApp }, { getAuth, RecaptchaVerifier, signInWithPhoneNumber, signOut }] = await Promise.all([import("firebase/app"), import("firebase/auth")]);
  const app = getApps()[0] ?? initializeApp(config.firebase);
  const auth = getAuth(app);
  auth.languageCode = "fr";
  // Each attempt renders in its own element: reCAPTCHA refuses to render twice in the same one ("Renvoyer un code").
  const container = document.createElement("div");
  recaptchaHost.appendChild(container);
  let verifier: InstanceType<typeof RecaptchaVerifier> | undefined;
  let released = false;
  // RecaptchaVerifier.clear() throws when called twice, so every path (confirm, resend, unmount) goes through here.
  const release = () => {
    if (released) return;
    released = true;
    try {
      verifier?.clear();
    } finally {
      container.remove();
    }
  };
  try {
    verifier = new RecaptchaVerifier(auth, container, { size: "invisible" });
    const confirmation = await signInWithPhoneNumber(auth, e164, verifier);
    return {
      async confirm(code) {
        try {
          const credential = await confirmation.confirm(code.trim());
          const token = await credential.user.getIdToken();
          // The application session is the backend JWT only: leave Firebase right away.
          await signOut(auth);
          release();
          return token;
        } catch (e) {
          throw firebaseError(e);
        }
      },
      cancel: release,
    };
  } catch (e) {
    release();
    throw firebaseError(e);
  }
}
