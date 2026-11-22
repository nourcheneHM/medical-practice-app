import { config, isMock } from "../config";
import { ApiError } from "./http";

/**
 * Phone number verification by one-time code (CDC 3.1), done by Firebase Authentication:
 * the Firebase JS SDK sends the SMS and checks the code, then gives a Firebase ID token that our backend
 * verifies with the Firebase Admin SDK (same project id) before marking the number as verified.
 *
 * Without the VITE_FIREBASE_* settings, mock mode falls back to a local demo code (123456) so the screens stay testable.
 */
export const firebaseConfigured = Boolean(config.firebase.apiKey && config.firebase.projectId && config.firebase.appId && config.firebase.authDomain);

/** "+216 93 939 393", "0021693939393" or "93939393" -> "+21693939393" (E.164, Tunisia by default). */
export function toE164(phone: string, defaultCountry = "216"): string {
  let s = phone.trim().replace(/[\s.\-()]/g, "");
  if (s.startsWith("00")) s = `+${s.slice(2)}`;
  if (!s.startsWith("+")) s = `+${defaultCountry}${s.replace(/^0+/, "")}`;
  return s;
}

export function isValidE164(phone: string) {
  return /^\+[1-9]\d{7,14}$/.test(phone);
}

export interface PendingVerification {
  /** Checks the code and returns the token to send to the backend. */
  confirm(code: string): Promise<string>;
  /** Shown under the code field (demo fallback only). */
  hint?: string;
  cancel(): void;
}

const FIREBASE_ERRORS: Record<string, string> = {
  "auth/invalid-phone-number": "This phone number is not valid. Use the international format, for example +216 20 123 456.",
  "auth/missing-phone-number": "Enter a phone number first.",
  "auth/too-many-requests": "Too many attempts. Wait a few minutes and try again.",
  "auth/quota-exceeded": "The SMS quota is reached for today. Try again later.",
  "auth/invalid-verification-code": "The code is incorrect.",
  "auth/code-expired": "The code has expired. Ask for a new one.",
  "auth/captcha-check-failed": "The security check failed. Reload the page and try again.",
  "auth/unauthorized-domain": "This address is not authorised in the Firebase project.",
  "auth/operation-not-allowed": "Phone sign-in is not enabled in the Firebase project.",
  "auth/network-request-failed": "Firebase could not be reached. Check the connection.",
};

function firebaseError(e: unknown): ApiError {
  const code = (e as { code?: string })?.code ?? "";
  return new ApiError(400, code || "FIREBASE_ERROR", FIREBASE_ERRORS[code] ?? "The verification failed. Try again.");
}

/**
 * Starts a verification: sends the SMS (or, for a Firebase test number, nothing) and returns a handle to confirm the code.
 * `recaptchaHost` is an empty element where Firebase mounts its invisible reCAPTCHA.
 */
export async function startPhoneVerification(phone: string, recaptchaHost: HTMLElement): Promise<PendingVerification> {
  const e164 = toE164(phone);
  if (!isValidE164(e164)) throw new ApiError(400, "auth/invalid-phone-number", FIREBASE_ERRORS["auth/invalid-phone-number"]);

  if (!firebaseConfigured) {
    if (!isMock) throw new ApiError(501, "FIREBASE_NOT_CONFIGURED", "Phone verification needs the Firebase project settings (VITE_FIREBASE_* in .env.local).");
    return {
      hint: `Demo mode without Firebase: no SMS is sent to ${e164}. The code is 123456.`,
      async confirm(code) {
        if (code.trim() !== "123456") throw new ApiError(400, "auth/invalid-verification-code", FIREBASE_ERRORS["auth/invalid-verification-code"]);
        return `demo:${e164}`;
      },
      cancel() {},
    };
  }

  // Loaded on demand: the SDK only weighs on the pages that verify a phone number.
  const [{ getApps, initializeApp }, { getAuth, RecaptchaVerifier, signInWithPhoneNumber, signOut }] = await Promise.all([import("firebase/app"), import("firebase/auth")]);
  const app = getApps()[0] ?? initializeApp(config.firebase);
  const auth = getAuth(app);
  auth.useDeviceLanguage();
  const verifier = new RecaptchaVerifier(auth, recaptchaHost, { size: "invisible" });
  try {
    const confirmation = await signInWithPhoneNumber(auth, e164, verifier);
    return {
      async confirm(code) {
        try {
          const credential = await confirmation.confirm(code.trim());
          const token = await credential.user.getIdToken();
          // The Firebase session is not used by the application: our own JWT stays the only session.
          await signOut(auth);
          verifier.clear();
          return token;
        } catch (e) {
          throw firebaseError(e);
        }
      },
      cancel: () => verifier.clear(),
    };
  } catch (e) {
    verifier.clear();
    throw firebaseError(e);
  }
}

/** Reads the (unverified) claims of a JWT. Used by the mock only; the real backend verifies the signature. */
export function decodeJwtClaims(token: string): Record<string, unknown> | null {
  try {
    const part = token.split(".")[1];
    const json = atob(part.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(part.length / 4) * 4, "="));
    return JSON.parse(json);
  } catch {
    return null;
  }
}
