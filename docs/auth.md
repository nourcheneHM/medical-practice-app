# Authentication (backend contract)

Audience: Member 2 (frontend), Members 3 and 4 (testing/integration). State: Phase 0 foundation; login and the other auth endpoints arrive in Phase 1.

## Tokens
* Every protected request sends `Authorization: Bearer <access token>`. No cookies, so no CSRF token.
* Access token: JWT signed with HS256, lifetime 60 minutes (`APP_JWT_EXPIRATION_MINUTES`), **no refresh token**. When it expires the user logs in again.
* Claims: `sub` (user id, UUID), `iss`, `iat`, `exp`, `role`. The `role` claim is only a hint for the UI (menus, routing).
  **The backend ignores it**: on every request it reloads the account from the database and uses the stored role.
* Store the token in `sessionStorage` (cleared when the tab closes). Do not put it in `localStorage` or in a URL.

## Logout
Client-side: delete the token. A copied token stays valid until it expires or is invalidated server-side (Phase 1 `token_version`: password reset/change, account disabled).

## Account state checked on every request
| Situation | Result |
|---|---|
| Missing, malformed, tampered or expired token | 401 `UNAUTHENTICATED` |
| Token for an account that no longer exists | 401 `UNAUTHENTICATED` |
| Account disabled by an admin | 401 `UNAUTHENTICATED`, immediately |
| Role changed by an admin | Takes effect on the next request (role read from the database) |
| Login lockout (5 failed logins, 15 min) | **Option B:** blocks new logins only; tokens already issued keep working until they expire |
| Authenticated but wrong role | 403 `ACCESS_DENIED` |

The 401 detail never says *why* a token was rejected. The response includes `WWW-Authenticate: Bearer`.
An unknown URL without a token gives 401 (not 404), so unauthenticated callers cannot discover routes.

## Public endpoints
`GET /actuator/health`; Swagger UI (`/swagger-ui.html`) and `/v3/api-docs` in the `dev` profile only. Phase 1 adds the public auth endpoints (register, login, email verification, password reset).
