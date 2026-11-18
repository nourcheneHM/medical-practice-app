# Authentication (backend contract)

Audience: Member 2 (frontend), Members 3 and 4 (testing/integration). State: Phase 1.
Endpoints and fields: `api-phase1.md`. Design and limits: `security.md`.

## Tokens
* Every protected request sends `Authorization: Bearer <access token>`. No cookies, so no CSRF token.
* Access token: JWT signed with HS256, lifetime 60 minutes (`APP_JWT_EXPIRATION_MINUTES`), **no refresh token**. When it expires the user logs in again.
* Claims: `sub` (user id), `iss`, `iat`, `exp`, `role`, `tv` (token version). The `role` claim is only a hint for the UI;
  **the backend ignores it** and reloads the account from the database on every request.
* Store the token in `sessionStorage` (cleared when the tab closes). Never in `localStorage` or in a URL.
* After `PUT /users/me/password`, **replace the stored token** with the one in the response.

## Logout
Client-side: delete the token. There is no logout endpoint; a copied token stays valid until it expires or is invalidated
server-side (password reset, password change, account disabled).

## What ends or blocks a session
| Situation | Result |
|---|---|
| Missing, malformed, tampered or expired token | 401 `UNAUTHENTICATED` |
| Token from before Phase 1 (no `tv` claim) | 401 `UNAUTHENTICATED` |
| Password reset by e-mail link | All sessions end (401) |
| Password changed by the user | All *other* sessions end; the current one continues with the new token |
| Account disabled by an admin | 401 immediately; re-enabling does not revive old tokens |
| Account deleted / unknown | 401 |
| Role changed by an admin | Takes effect on the next request (no logout) |
| Login lockout (5 failed logins, 15 min) | **Option B:** blocks new logins only; tokens already issued keep working |
| Forced password change pending (bootstrap admin) | 403 `PASSWORD_CHANGE_REQUIRED` on everything except `GET /users/me` and `PUT /users/me/password` |
| Authenticated but wrong role | 403 `ACCESS_DENIED` |

The 401 detail never says *why* a token was rejected. The response includes `WWW-Authenticate: Bearer`.
An unknown URL without a token gives 401 (not 404), so unauthenticated callers cannot discover routes.

## Login answers
| Case | Answer |
|---|---|
| Unknown e-mail, wrong password, locked account, staff account without a password yet | 401 `INVALID_CREDENTIALS` (identical) |
| Correct password, e-mail not verified | 403 `EMAIL_NOT_VERIFIED` |
| Correct password, account disabled | 403 `ACCOUNT_DISABLED` |
| Success | 200 with `accessToken`, `tokenType`, `expiresAt`, `user` |

## Public endpoints
`GET /actuator/health`; Swagger UI (`/swagger-ui.html`) and `/v3/api-docs` in the `dev` profile only; and `POST` on
`/api/v1/auth/register`, `/verify-email`, `/resend-verification`, `/login`, `/forgot-password`, `/reset-password`.
Everything else requires a token (`/api/v1/auth/phone/verify` included).
