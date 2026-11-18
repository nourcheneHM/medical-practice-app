# Backend security design

Audience: Member 3 (security testing), Member 4 (deployment), future maintainers. State: end of Phase 1.
This document states what each mechanism protects against **and what it does not**. It does not claim GDPR compliance.

## 1. Authentication and sessions

* Stateless Bearer JWT (HS256, 60 min, no refresh token, no cookies). Passwords: Argon2id (m=19 MiB, t=2, p=1), 10–128 characters with a letter and a digit.
* On **every** authenticated request the account is reloaded from the database by primary key (no cache), in this order:
  1. signature, expiry and issuer (Spring Security);
  2. the token has a valid user id and a `tv` (token version) claim. Tokens issued before Phase 1 have none and are rejected;
  3. the account exists and is enabled;
  4. the token's `tv` equals `users.token_version`;
  5. the principal gets the role and the `must_change_password` flag **from the database** (the `role` claim is ignored);
  6. forced password change check (§3);
  7. URL rules, `@PreAuthorize`, service-level checks.

  Failures at steps 1–4 all return the same 401 `UNAUTHENTICATED`; the response never says which check failed.

| Event | `token_version` | Effect |
|---|---|---|
| Password reset (e-mailed link) | +1 | All sessions end. Also clears the lockout and the forced-change flag, marks the e-mail verified, consumes every other outstanding link |
| Password change (logged in) | +1 | All other sessions end; the response carries a new token for the current session |
| Account disabled | +1 | All sessions end at once. Re-enabling does **not** revive old tokens |
| Role change | — | Immediate, because the role is read from the database on each request |
| Login lockout | — | Option B: existing sessions are unaffected |
| Logout | — | Client-side only: a copied token stays valid until it expires (≤ 60 min) or one of the events above happens |

The version bump is in the same transaction as the password/status change, so no old token works after commit (a request already past step 4 at that instant can finish).
**Limits:** sessions cannot be ended per device (all devices share one version); logout does not end a session on the server.

## 2. Login and account enumeration

* Unknown e-mail, wrong password, locked account and pending account (no password yet) all give the same **401 `INVALID_CREDENTIALS`** (same body, no `Retry-After`), and each non-matching case runs a dummy Argon2 check so timing does not reveal which one it was.
* 5 consecutive failures (configurable) lock **new logins** for 15 minutes; a locked account rejects even the correct password. The counter is updated with one atomic SQL `UPDATE`, so concurrent attempts are all counted. A success resets it.
* Only after a correct password on an unlocked account: 403 `EMAIL_NOT_VERIFIED` or 403 `ACCOUNT_DISABLED`.
* Registration, resend-verification and forgot-password always answer 202. Registration hashes the password even for an existing e-mail, so timing is similar.
* E-mailed links: 256-bit random tokens, **only the SHA-256 hash is stored**, single use (conditional `UPDATE ... WHERE used_at IS NULL`, so simultaneous redemptions succeed once), verification 24 h, reset 60 min, staff setup 24 h, at most one e-mail per account and type per 60 s.
* **Accepted risk:** a holder of a stolen valid token can try passwords through `PUT /users/me/password`. Argon2's cost and the 60-minute lifetime limit this; these attempts do not count toward the login lockout.

## 3. Bootstrap administrator and forced password change

* Created at startup only if `APP_BOOTSTRAP_ADMIN_EMAIL` and `APP_BOOTSTRAP_ADMIN_PASSWORD` are both set, the password satisfies the policy (otherwise **startup fails**), and **no ADMIN exists at all** (a disabled one counts). A transaction-scoped PostgreSQL advisory lock prevents two instances from creating two admins.
* It never modifies an existing account: if the e-mail already belongs to anyone, it logs a warning and creates nothing (no promotion, no password reset). Only "Bootstrap administrator created" is logged; the password is stored only as an Argon2 hash.
* The account: names "Administrateur Initial" (editable), e-mail verified, `must_change_password = true`.
* **Server-side enforcement:** while the flag is set, every authenticated request returns 403 `PASSWORD_CHANGE_REQUIRED` except `GET /api/v1/users/me` and `PUT /api/v1/users/me/password` (a filter right after Bearer authentication). The change clears the flag, bumps the version and returns a fresh token.
* **Remove both variables after the first start.** If every admin is ever lost, recovery is manual SQL on the owner connection (e.g. `UPDATE users SET role = 'ADMIN' WHERE email = '...'`).

## 4. Staff password setup

Admins create staff accounts (`POST /users`) with **no password** (`password_hash` NULL) and `email_verified = false`. A `PASSWORD_RESET` link valid 24 h is e-mailed ("Définissez votre mot de passe"). Redeeming it (`POST /auth/reset-password`) sets the password and `email_verified = true` in one transaction. The database CHECK `password_hash IS NOT NULL OR (role <> 'PATIENT' AND email_verified = FALSE)` guarantees that patients always have a password and that a verified account can never be left without one. A pending account cannot log in by any route. An expired link is replaced through "forgot password".

## 5. Phone numbers

* Stored in E.164 (`^\+[1-9][0-9]{0,14}$`, database CHECK); the API additionally asks libphonenumber whether the number is *possible*.
* `POST /auth/phone/verify` takes a Firebase ID token, verified by the Firebase Admin SDK (signature, expiry, project). The number comes from the token's `phone_number` claim; the sign-in provider must be `phone` and the sign-in must be less than 5 minutes old. The client never sends a "verified" flag.
* A **verified** number belongs to at most one account (partial unique index; races give 409 `PHONE_ALREADY_VERIFIED`). Any change or clearing of a number resets its verification (single entity method; no setter).
* Firebase not configured: the app starts with a warning and the endpoint answers 503. A configured but unreadable credentials file stops startup.

## 5b. Patient data access (Phase 2)

* Patient profiles hold **administrative data only**; medical content (antecedents, allergies, consultations) arrives in Phase 4.
* Each role receives its own response type, so fields cannot leak: secretary = full administrative profile; patient = own profile;
  doctor = identity only (id, file number, names, birth date) of patients they may access; admin = minimal view with a masked e-mail,
  only in the linking and assignment screens. Tests assert the exact field set of every view.
* Doctor access goes through one service (`PatientAccessService`): an active assignment on an active profile (Phase 3 adds
  appointments). Anything else is **404**, so a doctor cannot probe which patients exist.
* Assignments and admin account links are written to `audit_log`; their rows, the profiles and the link requests cannot be deleted by
  `cabinet_app`. Linking an online account to a file is automatic only on a reliable match (`api-phase2.md`), otherwise an admin decides.

## 5c. Appointments (Phase 3)

* **Double booking (AC-05)** is refused by PostgreSQL itself: exclusion constraints forbid two occupying appointments of the
  same doctor, or of the same patient, from overlapping, whatever the timing of the requests.
* **Availability guard**: triggers on `appointment` and `doctor_unavailability` lock the doctor's row (SHARE for bookings,
  UPDATE for unavailability) and re-check under the lock, so a booking can never land in an unavailability saved
  concurrently, and an unavailability can never be saved over an appointment booked concurrently. These protections hold
  against `cabinet_app` and application bugs; like every trigger, the owner or a superuser can disable them (section 7).
* Appointments cannot be deleted and their history (`appointment_change`) cannot be modified by `cabinet_app`.
* Appointment data is administrative (no reason for visit, no health information) and is not written to `audit_log`;
  its own history records who changed what. Admins have no access to appointments.
* Confirmation e-mails contain the date, time and doctor only; delivery failures are logged with the appointment id and the
  error type, never the address or the patient's name.

## 6. Encryption of sensitive data at rest

Infrastructure built in Phase 1, used by the medical entities from Phase 4.

* **AES-256-GCM**, 12-byte random IV per value, 128-bit tag (standard JCA).
* Stored text: `v1:<keyId>:<Base64(IV ‖ ciphertext ‖ tag)>`, e.g. `v1:k1:…`. Files: the ASCII header `v1:<keyId>:` then the raw `IV ‖ ciphertext ‖ tag` bytes.
* **Authenticated data (AAD)** = `<format>|<keyId>|<column>` (e.g. `v1|k1|consultation.notes`), built from the header as read. Format, key id and column name can never contain `|` or `:` (validated), so the AAD is unambiguous.
  * Layer 1: an unsupported format or an unknown key id is rejected with a specific error before decryption.
  * Layer 2: any other header change (e.g. a different existing key id) changes the AAD and GCM authentication fails. Tested even with two key ids sharing identical key bytes.
* **Known limit (accepted, to review in Phase 4): row swap.** The column is bound, the row id is not. Someone with write access to the database could swap two encrypted values *within the same column* and both would still decrypt.

### Keyring

```
APP_ENCRYPTION_ACTIVE_KEY_ID=k1
APP_ENCRYPTION_KEYS_K1=<Base64 of exactly 32 random bytes>
```
Encryption uses the active key; decryption uses the key named in the header. Startup fails if the keyring is empty, the active id is missing or unknown, an id is not lowercase letters/digits/underscores, a key is not Base64 of exactly 32 bytes, or two ids share the same key. Error messages name ids only, never key material.

### Rotation (procedure; the re-encryption job arrives with the encrypted columns in Phase 4)
1. Generate `k2` and **back it up** before deploying.
2. Add `APP_ENCRYPTION_KEYS_K2`, keep `k1`, set `APP_ENCRYPTION_ACTIVE_KEY_ID=k2`. New writes use k2; old data still reads with k1.
3. Re-encrypt existing data in batches (decrypt with the key named in each value, encrypt with k2, skip values already on k2; safe to repeat).
4. Check nothing is left on the old key: count values not starting with `v1:k2:` per encrypted column, and the stored files.
5. Retire k1 only when no live data **and no backup you may restore** uses it; archive it offline while such backups exist.
6. If a key was exposed, rotate immediately; backups encrypted under it remain exposed.

### Key loss warning
**If an encryption key is lost, everything encrypted with it is permanently unrecoverable.** There is no backdoor. Database backups do not help: they contain only ciphertext.
* Back up every key id separately from database backups, in at least two secure offline places.
* Keep a **key register**: key id, creation date, status (active/retired), backup location — never the key itself.
* Test restoring from a backup before relying on it.

## 7. Audit log

`audit_log` records reads and modifications of medical data (from Phase 4): time, actor id and role, action, target type and id, IP. The entry joins the audited transaction. Authentication events are not audited (the cahier requires medical access only).

| Threat | Protected? | By what |
|---|---|---|
| Application bug or SQL injection running as `cabinet_app` | **Yes** | UPDATE, DELETE, TRUNCATE revoked; `cabinet_app` owns nothing, so it cannot disable the triggers or drop the table |
| Accidental UPDATE/DELETE/TRUNCATE by someone connected as `cabinet_owner` | **Yes** | Triggers raise an exception |
| Deliberate action by `cabinet_owner` | **No** | The owner can disable or drop the triggers, re-grant privileges or drop the table |
| A PostgreSQL superuser, or anyone with the server's files or backups | **No** | Superusers bypass triggers and privileges |
| Forged entries inserted by the application | **No** | Append-only is not authenticity (no hash chain or signature; not required by the cahier) |

Consent records (`consent`) are protected the same way at the privilege level (UPDATE/DELETE/TRUNCATE revoked from `cabinet_app`): a new decision is a new row.

## 8. Deployment recommendations (for Member 4)

Flyway currently runs **inside the backend at startup**, so the running backend holds the `cabinet_owner` password. A compromised application could use it, and the protections above that rely on `cabinet_app` would no longer hold. For a deployed environment:

1. Run migrations as a **separate one-shot step** (container) with the owner credentials; give the backend container only `cabinet_app` credentials and set `SPRING_FLYWAY_ENABLED=false` there.
2. Keep owner and superuser credentials out of every running service; keep PostgreSQL's port closed to anything but the backend and Metabase.
3. Optionally log DDL (`log_statement = ddl`) so a dropped trigger leaves a trace.
4. Protect database backups at the same level as the database; store encryption keys separately (§6).
5. HTTPS is terminated by the reverse proxy; the `prod` profile trusts its forwarded headers.
6. Mount the Firebase key read-only (`/run/secrets/...`) and pass secrets as environment variables, never in the image.

On a developer machine both sets of credentials exist locally; that is accepted.
