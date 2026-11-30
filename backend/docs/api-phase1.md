# API reference: Phase 1 (authentication, users, settings)

Audience: Member 2 (frontend), Member 3 (API review). Live, always-current contract: Swagger UI at
`http://localhost:8080/swagger-ui.html` (backend started with the `dev` profile). Conventions and the error format: `api-conventions.md`.

* Base path `/api/v1`. JSON. Dates `YYYY-MM-DD`, instants ISO-8601 UTC.
* Authenticated endpoints: header `Authorization: Bearer <accessToken>`. Store the token in `sessionStorage`.
* Every error is problem+json with a stable `code`. **Switch on `code`, not on the message.**

## Rules the frontend must implement

1. **401 on any authenticated call** (`UNAUTHENTICATED`) = the session is over (expired, password changed elsewhere, account disabled). Drop the token and go to the login page.
2. **403 `PASSWORD_CHANGE_REQUIRED`** = send the user to the change-password screen. Until the change, only `GET /users/me` and `PUT /users/me/password` work. Also check `user.mustChangePassword` in the login response.
3. **Replace the token** after `PUT /users/me/password`: the response contains a new `accessToken`; the old one no longer works.
4. **Logout** = delete the stored token (there is no logout endpoint).
5. **Login form**: always show a general hint such as *"Email ou mot de passe incorrect. Après plusieurs échecs, le compte est temporairement bloqué."* The API deliberately gives the same answer for a wrong password, an unknown e-mail and a locked account.
6. **Phone inputs** use an international phone field and send **E.164**: `+` then digits, e.g. `+21612345678` (no spaces).
7. **Two routes for e-mailed links** (French e-mails):
   * `/verify-email?token=…` → call `POST /auth/verify-email` with the token.
   * `/reset-password?token=…` → `POST /auth/reset-password/check` on opening (OBS-09/18): 204 shows the form, 400 `INVALID_TOKEN` shows « Lien non valide » with a way to request a new link → form with a new password → `POST /auth/reset-password`. If the URL also has `&setup=1`, it is a new staff member choosing a first password: adapt the wording ("Définissez votre mot de passe"). The backend ignores `setup`.

## Objects

**User**
```json
{
  "id": "6f1c…", "email": "amira@example.tn", "firstName": "Amira", "lastName": "Ben Salah",
  "role": "PATIENT", "phone": "+21612345678", "phoneVerified": false, "emailVerified": true,
  "enabled": true, "mustChangePassword": false, "passwordSet": true, "createdAt": "2026-11-18T09:30:00Z"
}
```
`role`: `PATIENT`, `DOCTOR`, `SECRETARY`, `ADMIN`. `phone` may be `null`. `passwordSet: false` = staff account whose setup link was not used yet.

**Page**: `{ "content": [User…], "page": 0, "size": 20, "totalElements": 42, "totalPages": 3 }`

**Validation error** (400 `VALIDATION_FAILED`): `errors` lists `{ "field": "...", "message": "..." }`.

## Field rules

| Field | Rule |
|---|---|
| `password`, `newPassword` | 10–128 characters, at least one letter and one digit |
| `firstName`, `lastName` | 1–100 characters after trimming; letters (accents allowed), spaces, `-`, `'`, `’`, `.`; at least one letter |
| `phone` | E.164, e.g. `+21612345678`; optional where marked |
| `birthDate` | past date, from 1900-01-01 |
| `email` | valid address, ≤ 254 characters; case-insensitive; **cannot be changed** in this version |

## Authentication (`/api/v1/auth`, public unless noted)

| Endpoint | Body | Success | Errors |
|---|---|---|---|
| `POST /auth/register` | `email, password, firstName, lastName, birthDate, phone?, consent` (`consent` must be `true`) | **202**, empty. A verification e-mail is sent (24 h). Same answer if the e-mail already exists | 400 `VALIDATION_FAILED` |
| `POST /auth/verify-email` | `token` | **204** | 400 `INVALID_TOKEN` (unknown, expired, already used) |
| `POST /auth/resend-verification` | `email` | **202** always (at most one e-mail per minute) | 400 `VALIDATION_FAILED` |
| `POST /auth/login` | `email, password` | **200** `{ accessToken, tokenType: "Bearer", expiresAt, user: User }` | 401 `INVALID_CREDENTIALS`; 403 `EMAIL_NOT_VERIFIED`; 403 `ACCOUNT_DISABLED` |
| `POST /auth/forgot-password` | `email` | **202** always. Reset e-mail, link valid 60 min | 400 `VALIDATION_FAILED` |
| `POST /auth/reset-password/check` | `token` | **204** if the link would be accepted now. Public; the link is **not** consumed and nothing about the account is returned (added for OBS-09/18) | 400 `INVALID_TOKEN` (unknown, expired or used: one answer), 400 `VALIDATION_FAILED` |
| `POST /auth/reset-password` | `token, newPassword` | **204**. Ends all sessions, does **not** log in (go to the login page). Also used by staff setup links | 400 `INVALID_TOKEN`, 400 `VALIDATION_FAILED` |
| `POST /auth/phone/verify` *(authenticated)* | `idToken` (Firebase) | **200** `{ phone, phoneVerified: true }`. Calling it again for the same number is fine | 400 `PHONE_VERIFICATION_FAILED`; 409 `PHONE_ALREADY_VERIFIED`; 503 `PHONE_VERIFICATION_UNAVAILABLE` |

`403 EMAIL_NOT_VERIFIED` is only returned after a correct password: offer "resend the verification e-mail".

### Phone verification flow (optional for the user)
1. Firebase JS SDK: `signInWithPhoneNumber(auth, "+216…", recaptchaVerifier)`, then `confirmationResult.confirm(code)`.
2. `const idToken = await userCredential.user.getIdToken()`.
3. `POST /api/v1/auth/phone/verify` with `{ "idToken": idToken }` **within 5 minutes**, with the user's normal Bearer token.
4. Sign out of Firebase afterwards; the application session is the backend JWT only.

The frontend and the backend must use the **same Firebase project**. For development use Firebase's fictional test numbers (no SMS sent).

### Two phone numbers for a patient (decision of 23 nov. 2026)
A patient has two **independent** phone numbers:

| | Account phone | Patient-file phone |
|---|---|---|
| Field | `User.phone` (`GET/PUT /users/me`; admin `PATCH /users/{id}`) | `phone` of the patient file (`api-phase2.md`) |
| Purpose | The person's account; the only number verified by Firebase OTP (`phoneVerified`) | Used by the practice to contact the patient |
| Edited by | The account holder (`PUT /users/me`) and an admin (`PATCH /users/{id}`) | The secretary (`PUT /patients/{id}`); the patient for their own contact details (`PUT /patients/me`) |
| Verified | Yes, `POST /auth/phone/verify`; a change or a clear resets `phoneVerified` | Never (no verification flag) |

* Changing one **never** changes the other, in either direction. There is no synchronisation.
* Only once, when the e-mail verification of a new patient account **creates** a new patient file (no matching file
  existed), the file's phone is initialised with the account phone given at registration. From then on they are
  independent. Linking an account to an existing file never copies anything.
* Frontend: show and edit the account phone (with its verification status and the OTP flow) on the **account** screen;
  show and edit the patient-file phone in the **patient file** (secretary) and in the patient's **contact details**
  (`/patients/me`), without any verification badge.

## My account (`/api/v1/users/me`, any authenticated role)

| Endpoint | Body | Success | Errors |
|---|---|---|---|
| `GET /users/me` | – | **200** User (allowed during a forced change) | |
| `PUT /users/me` | `firstName, lastName, phone` (`phone: null` clears it) | **200** User. A changed or cleared phone gets `phoneVerified: false` | 400 `VALIDATION_FAILED`; 403 `PASSWORD_CHANGE_REQUIRED` |
| `PUT /users/me/password` | `currentPassword, newPassword` | **200** `{ accessToken, tokenType, expiresAt }`: **store this new token** (allowed during a forced change) | 400 `INVALID_CURRENT_PASSWORD` (do not log out); 400 `VALIDATION_FAILED` (weak, or same as current) |

## User management (`/api/v1/users`, ADMIN only; other roles get 403 `ACCESS_DENIED`)

| Endpoint | Body / query | Success | Errors |
|---|---|---|---|
| `GET /users` | query `role?`, `enabled?`, `q?` (searches e-mail, first, last name), `page` (0…), `size` (1–100, default 20) | **200** Page of User, newest first | 400 `VALIDATION_FAILED` |
| `POST /users` | `email, firstName, lastName, role` (`DOCTOR`, `SECRETARY` or `ADMIN`) | **201** User (`passwordSet: false`) + `Location` header. The person receives a "set your password" e-mail (24 h) | 400 `VALIDATION_FAILED` (incl. role `PATIENT`); 409 `EMAIL_ALREADY_EXISTS` |
| `GET /users/{id}` | – | **200** User | 404 `NOT_FOUND` |
| `PATCH /users/{id}` | any of `firstName`, `lastName`, `phone`. Absent = unchanged; `"phone": null` clears | **200** User | 400, 404 |
| `PATCH /users/{id}/role` | `role` (staff roles) | **200** User. Effective on the user's next request | 409 `ROLE_CHANGE_NOT_ALLOWED` (patients, or to `PATIENT`); 409 `CANNOT_MODIFY_SELF` |
| `PATCH /users/{id}/enabled` | `enabled` | **200** User. Disabling ends the user's sessions at once | 409 `CANNOT_MODIFY_SELF` (disabling yourself) |

If a staff member's setup link expired, they use "forgot password" on the login page. A wrongly typed staff e-mail cannot be edited: disable that account and create a new one.

## Practice settings (`/api/v1/settings`, ADMIN only in Phase 1)

| Endpoint | Body | Success |
|---|---|---|
| `GET /settings` | – | **200** `{ practiceName, practiceAddress, practicePhone }` (each may be `null`) |
| `PUT /settings` | the same three fields (≤ 200 / 500 / 30 characters; phone: digits, spaces, `+ ( ) . -`). Empty or `null` clears | **200** the saved settings |
