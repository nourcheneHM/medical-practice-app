/** Build-time configuration (Vite: .env, .env.local). Every VITE_* value ends up in the JavaScript bundle: never a secret. */
const env = import.meta.env;

const apiUrl = (env.VITE_API_URL ?? "http://localhost:8080").replace(/\/$/, "");

export const config = {
  /** Backend origin; every endpoint is under /api/v1. */
  apiUrl,
  apiBase: `${apiUrl}/api/v1`,
  /** Metabase: optional back-office of the administrator only, « Ouvrir Metabase » on the admin statistics page (OBS-25). */
  metabaseUrl: (env.VITE_METABASE_URL ?? "").trim(),
  /** Practice phone shown to patients (decision B-03): public value, set per environment, never committed. */
  practicePhone: (env.VITE_PRACTICE_PHONE ?? "").trim(),
  /** Firebase Web SDK settings (public identifiers), used only for the account phone verification by OTP. */
  firebase: {
    apiKey: env.VITE_FIREBASE_API_KEY ?? "",
    authDomain: env.VITE_FIREBASE_AUTH_DOMAIN ?? "",
    projectId: env.VITE_FIREBASE_PROJECT_ID ?? "",
    storageBucket: env.VITE_FIREBASE_STORAGE_BUCKET ?? "",
    messagingSenderId: env.VITE_FIREBASE_MESSAGING_SENDER_ID ?? "",
    appId: env.VITE_FIREBASE_APP_ID ?? "",
  },
  /** Optional AI assistant (G-33): shows the help button and the statistics assistant. The backend must enable it too. */
  assistantEnabled: (env.VITE_ASSISTANT_ENABLED ?? "false").trim() === "true",
  practiceName: "CabinetCare",
  /** The practice's time zone: every date and time is shown in it, whatever the computer's zone. */
  timeZone: "Africa/Tunis",
} as const;
