import type { Role } from "./types/domain";

/** Runtime configuration from the Vite environment (.env, .env.local). */
export const config = {
  /** mock: synthetic data in the browser; live: the real backend. */
  apiMode: (import.meta.env.VITE_API_MODE ?? "mock") === "live" ? "live" : "mock",
  apiUrl: (import.meta.env.VITE_API_URL ?? "http://localhost:8081").replace(/\/$/, ""),
  /** The help assistant (RAG) calls the real backend even in mock mode. */
  assistantLive: (import.meta.env.VITE_ASSISTANT_LIVE ?? "true") === "true",
  metabaseUrl: import.meta.env.VITE_METABASE_DASHBOARD_URL ?? "",
  /** Firebase Web SDK settings (public client identifiers, not secrets), used for phone verification by OTP. */
  firebase: {
    apiKey: import.meta.env.VITE_FIREBASE_API_KEY ?? "",
    authDomain: import.meta.env.VITE_FIREBASE_AUTH_DOMAIN ?? "",
    projectId: import.meta.env.VITE_FIREBASE_PROJECT_ID ?? "",
    storageBucket: import.meta.env.VITE_FIREBASE_STORAGE_BUCKET ?? "",
    messagingSenderId: import.meta.env.VITE_FIREBASE_MESSAGING_SENDER_ID ?? "",
    appId: import.meta.env.VITE_FIREBASE_APP_ID ?? "",
  },
  practiceName: "CabinetCare",
  timeZone: "Africa/Tunis",
} as const;

export const isMock = config.apiMode === "mock";

/** DEV ONLY: tokens written by the launcher, so the live assistant knows the role played in mock mode. */
export function devToken(role: Role): string | undefined {
  const env = import.meta.env as Record<string, string | undefined>;
  return env[`VITE_DEV_TOKEN_${role}`] || undefined;
}
