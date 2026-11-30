import { http } from "../http";
import type { AccessTokenResponse, LoginResponse, Page, PracticeStamp, Role, Settings, User } from "../../types/domain";

/** Registration body (api-phase1.md): `consent` must be true; password 10–128 characters with a letter and a digit. */
export interface RegisterInput {
  email: string;
  password: string;
  firstName: string;
  lastName: string;
  birthDate: string;
  phone?: string;
  consent: boolean;
}

/** Public authentication endpoints and phone verification (`/auth`). */
export const authApi = {
  login: (email: string, password: string) => http<LoginResponse>("/auth/login", { body: { email, password }, auth: false }),
  register: (input: RegisterInput) => http<void>("/auth/register", { body: input, auth: false }),
  verifyEmail: (token: string) => http<void>("/auth/verify-email", { body: { token }, auth: false }),
  resendVerification: (email: string) => http<void>("/auth/resend-verification", { body: { email }, auth: false }),
  forgotPassword: (email: string) => http<void>("/auth/forgot-password", { body: { email }, auth: false }),
  resetPassword: (token: string, newPassword: string) => http<void>("/auth/reset-password", { body: { token, newPassword }, auth: false }),
  /** OBS-09/18: 204 if the link would be accepted now, 400 INVALID_TOKEN otherwise; the link is not consumed. */
  checkResetLink: (token: string) => http<void>("/auth/reset-password/check", { body: { token }, auth: false }),
  /** Firebase ID token of the account phone, sent within 5 minutes with the user's Bearer token. */
  verifyPhone: (idToken: string) => http<{ phone: string; phoneVerified: boolean }>("/auth/phone/verify", { body: { idToken } }),
};

/** The logged-in account (`/users/me`), any role. */
export const meApi = {
  get: () => http<User>("/users/me"),
  /** `phone: null` clears it; a changed or cleared phone becomes unverified. */
  update: (input: { firstName: string; lastName: string; phone: string | null }) => http<User>("/users/me", { method: "PUT", body: input }),
  /** Answers a NEW token: the caller must store it. */
  changePassword: (currentPassword: string, newPassword: string) => http<AccessTokenResponse>("/users/me/password", { method: "PUT", body: { currentPassword, newPassword } }),
};

/** Staff accounts (ADMIN). */
export const usersApi = {
  list: (q: { role?: Role; enabled?: boolean; q?: string; page?: number; size?: number }) => http<Page<User>>("/users", { query: q }),
  create: (input: { email: string; firstName: string; lastName: string; role: Exclude<Role, "PATIENT"> }) => http<User>("/users", { body: input }),
  get: (id: string) => http<User>(`/users/${id}`),
  update: (id: string, patch: { firstName?: string; lastName?: string; phone?: string | null }) => http<User>(`/users/${id}`, { method: "PATCH", body: patch }),
  setRole: (id: string, role: Exclude<Role, "PATIENT">) => http<User>(`/users/${id}/role`, { method: "PATCH", body: { role } }),
  setEnabled: (id: string, enabled: boolean) => http<User>(`/users/${id}/enabled`, { method: "PATCH", body: { enabled } }),
};

/** Practice settings (ADMIN only; PUT replaces all five fields). Patients never call it (403). */
/** OBS-30, ADMIN only: the practice stamp printed on issued invoices and receipts (image: GET /settings/stamp/image). */
export const stampApi = {
  get: () => http<PracticeStamp>("/settings/stamp"),
  upload: (file: File) => {
    const form = new FormData();
    form.append("file", file);
    return http<PracticeStamp>("/settings/stamp", { method: "PUT", body: form });
  },
  retire: () => http<void>("/settings/stamp", { method: "DELETE" }),
};

export const settingsApi = {
  get: () => http<Settings>("/settings"),
  save: (s: Settings) => http<Settings>("/settings", { method: "PUT", body: s }),
};
