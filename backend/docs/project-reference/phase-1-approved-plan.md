Phase 1 approved plan: reference
18 nov. 2026 · @nourchene
Part 1: Revised Phase 1 plan
This part reproduces the approved revised plan with the original wording. Where you later corrected a detail, a marked note says so. Nothing in the project was changed and no code was written for this plan.
0. What changed from the previous plan
Area
Change
Sessions
New token_version mechanism: password reset, password change and disabling invalidate sessions (§2)
First admin
New must_change_password flag, enforced on the server at every request (§3)
Encryption
Ciphertext now names the key (v1:k1:…). A keyring replaces the single key. Rotation strategy documented (§4)
Locked accounts
Generic 401 INVALID_CREDENTIALS, same as a wrong password. ACCOUNT_LOCKED is dropped (§5)
Names
first_name and last_name on users
Documentation
A new docs/security.md and an API document for the frontend (§11)
1. Scope and implementation order
In scope: registration with consent, email verification, login with lockout, password reset and change, Firebase phone verification, profile editing, admin user and role management, practice settings, audit and encryption infrastructure, and the first-admin bootstrap. This covers AC-01.
Out of scope: patient profiles and account linking (Phase 2), medical data, appointments, billing, auditing of authentication events (the cahier requires auditing medical access only), and an optional logout endpoint.
Step
Content
Ends with
1. Foundations
Migrations, token_version in JWT and the per-request check, audit, encryption keyring, email sender, configuration. The Phase 0 tests are updated for the new user fields and the version claim
Tests written, you run mvn verify
2. Authentication
Register, verify, login with lockout, forgot and reset, password change, phone verification, forced password change
Same
3. Users and settings
Profile, admin management, bootstrap admin, practice settings, final documentation
Same, then one report
2. Session security with stateless JWT
How it works. The users table gets an integer token_version. Every token carries the user's current version in a tv claim. The security layer already reloads the account from the database on every request (Phase 0), so comparing the two values adds no extra query. A change that bumps the version in the database makes every older token fail on its next use. No token list is stored.
Event
Version change
Effect
Password reset by email link
+1
All sessions end, and the user logs in again. Also clears a forced-change flag, resets the lockout counter, marks the email verified, and consumes all other outstanding reset links
Password change (logged in)
+1
All other sessions end. The current session continues because the response includes a new token with the new version
Account disabled
+1
All sessions end at once. Re-enabling later does not revive old tokens, because they carry an old version
Role change
none
The role comes from the database on every request, so it takes effect immediately
Login lockout
none
Option B: existing sessions are unaffected
Logout
none
Client-side, as approved. A copied token stays valid until it expires (60 minutes) unless one of the events above happens
Checks on every authenticated request, in order:
1.  Signature, expiry and issuer (Spring Security).
2.  The token has a valid user id and a tv claim. Tokens issued before this change have none, so all Phase 0 tokens stop working. That is harmless, because no real users exist.
3.  The account row is loaded by primary key, with no caching. A cache would delay invalidation.
4.  The account must exist and be enabled.
5.  The token's tv must equal the stored token_version.
6.  The principal is built with the role from the database and the must_change_password flag.
7.  If that flag is set and the route is not on the allow-list, the request gets 403 PASSWORD_CHANGE_REQUIRED (§3).
8.  The usual authorization: URL rules, @PreAuthorize, and service checks.
Failures at steps 1 to 5 all return the same 401 UNAUTHENTICATED, so the response never reveals which check failed. The version bump happens in the same database transaction as the password or status change, so after commit no old token works. A request already past step 5 in that instant can finish.
Limits to document: sessions cannot be ended one device at a time (all devices share one version), and logout itself does not end a session on the server.
3. Bootstrap administrator
Creation rules. A startup step creates the first admin only if all of these hold:
1.  app.bootstrap-admin.email and app.bootstrap-admin.password are both set. There are no defaults and nothing is hardcoded. The values come from environment variables, .env or your git-ignored config/application-local.yml.
2.  The password satisfies the password policy, otherwise startup fails.
3.  No user with role ADMIN exists at all. A disabled admin counts, so one is never silently replaced.
4.  A second instance cannot create a duplicate, because of the unique email index and a database lock while checking.
Protection against recreation or takeover:
• The check is based on database state, not on a one-time flag. Once any admin exists, the settings do nothing even if left in the configuration.
• It never modifies an existing account. If the email already belongs to a non-admin user, it logs a warning and creates nothing, so a user can never be promoted this way.
• It cannot reset an admin's password.
• The password is only stored as an Argon2 hash and never logged. Only a message "bootstrap administrator created" appears in the log.
• The only way to trigger it is control of the server configuration on a database that has no admin. That already means control of the deployment.
• I will document that you should remove the two variables after the first start. If every admin is ever lost (a rare race between two admins), the documented recovery is manual SQL on the owner connection.
Forced password change. The account is created with must_change_password = true, fixed names "Administrateur Initial" (editable later), email already verified, and token_version = 0.
• The login response includes user.mustChangePassword.
• The server enforces it: until the password is changed, every endpoint except GET /users/me and PUT /users/me/password returns 403 PASSWORD_CHANGE_REQUIRED. This is checked at step 7 above, not only in the frontend.
• A successful change requires a new password different from the current one, clears the flag, bumps the version, and returns a fresh token.
4. Encryption and key rotation
Format (changed). Every stored value is v1:<keyId>:<Base64(IV ‖ ciphertext ‖ tag)>, for example v1:k1:….
• v1 is the format version: AES-256-GCM, 12-byte random IV, 16-byte tag. A future algorithm would be v2.
• k1 is the key version. Both appear in plain text before the payload.
• Each value is still bound to its column name as authenticated context. If someone edits the header, decryption fails.
• Document files use the same header followed by raw bytes.
Keyring (replaces the single key).
• Configuration: APP_ENCRYPTION_ACTIVE_KEY_ID=k1 plus one variable per key, such as APP_ENCRYPTION_KEYS_K1=<Base64 of 32 bytes>. Key ids look like k1, k2.
• Encrypting always uses the active key. Decrypting reads the key id from the header and uses that key.
• Your existing key stays valid. Put the value you generated in APP_ENCRYPTION_KEYS_K1, rename the variable, and set the active id to k1. No data is encrypted yet, so nothing needs migrating. The key's value is unchanged.
• Startup fails if the active id is missing from the keyring, any key is not Base64 of exactly 32 bytes, two ids share the same key, or no key exists.
• An unknown key id in stored data is reported with its own clear error, which signals that an old key is missing from the keyring.
Rotation procedure (documented now, performed later):
1.  Generate a new key (k2) and back it up before deploying.
2.  Add k2 to the keyring and keep k1, then set active to k2. New writes use k2, and old data still reads with k1. This is how old keys stay available during rotation.
3.  Re-encrypt existing data in batches: decrypt with the key named in each value, encrypt with k2, skipping rows already on k2. The job is safe to repeat. Phase 1 builds the format and keyring but not this job. It arrives with the medical entities (Phase 4), when the encrypted columns exist.
4.  Check that nothing is left on the old key. Since the key id is in plain text, a simple count of values not starting with v1:k2: per encrypted column, plus the stored files, does it.
5.  Retire k1 only when no live data uses it and no database backup you still want to restore does. Archive the retired key offline for as long as such backups exist.
6.  If a key was exposed, rotate immediately, and remember that old backups encrypted under it stay exposed.
Key loss warning, to appear in docs/security.md and docs/external-services.md:
• If an encryption key is lost, everything encrypted with it is permanently unrecoverable. There is no backdoor and no recovery. Database backups do not help, because they contain only ciphertext.
• Back up every key id separately from database backups, in at least two secure offline places.
• Keep a key register (key id, creation date, status active or retired, backup location, never the key itself).
• Test restoring from a backup before relying on it.
5. Other security decisions
• Login.
    ◦ Unknown email, wrong password and a locked account all return the same 401 INVALID_CREDENTIALS, with no Retry-After and no lock message.
    ◦ A dummy password check runs in every non-matching case, so response time does not reveal which case it was.
    ◦ The lock counter updates atomically. Five consecutive failures lock the account for 15 minutes (configurable). A locked account rejects even the correct password. Success resets the counter. Option B stays.
    ◦ Only after a correct password and no lock: an unverified email gives 403 EMAIL_NOT_VERIFIED, and a disabled account gives 403 ACCOUNT_DISABLED.
    ◦ Frontend note: the login form should always show a general hint such as "Invalid email or password. After several failed attempts the account is temporarily locked."
• Registration: 202 always, so the response does not reveal existing accounts. PATIENT only. Consent is required, and is stored with timestamp and policy version 1.0.
• Passwords: 10 to 128 characters with a letter and a digit, hashed with Argon2id.
• Email and reset tokens: random, single use, stored only as a SHA-256 hash. Verification lasts 24 hours and reset 60 minutes. A 60-second cooldown per account and type limits mail flooding. Emails are plain-text French.
• Phone verification: the Firebase token must have a phone number, the phone sign-in provider and a sign-in within the last 5 minutes. With no credentials configured, the app starts with a warning and this endpoint returns 503. A configured but unreadable file stops startup.
• Accepted risk: someone holding a stolen valid token could try to guess the current password through the change-password endpoint. Argon2's cost and the 60-minute lifetime limit this, and it does not count toward the login lockout.
6. Database migrations (Flyway V2 to about V6)
Executed by cabinet_owner. I will validate them on a real PostgreSQL here first, as in Phase 0. Final file split is decided when writing.
Migration
Content
users
Add first_name, last_name (NOT NULL), reg_birth_date (nullable, patients), token_version (integer, default 0, never negative), must_change_password (boolean, default false). If your dev database holds test users, they get empty names
verification_token
user_id (FK), type (EMAIL_VERIFY or PASSWORD_RESET), token_hash (unique), created_at, expires_at, used_at, index on user, type and creation time
consent
user_id (FK), patient_id (nullable, FK added in Phase 2), type, policy_version, granted_at, recorded_by, with a check that one of the two ids is set
audit_log
occurred_at, actor_id, actor_role, action, target_type, target_id, ip, indexes on time, actor and target. UPDATE, DELETE and TRUNCATE are revoked from cabinet_app, and triggers block them even for the owner
system_setting
key and value for practice_name, practice_address, practice_phone, plus updated_at and updated_by
Superseded wording. The users row's "they get empty names" and the audit row's "triggers block them even for the owner" were replaced by the amended plan: placeholder names (section 5 of Part 2) and the stated limits of triggers (section 2 of Part 2).
7. API and authorization
Base path /api/v1. Errors are problem+json with a code (§8). The Bearer token is sent in the Authorization header. Sessions end with 401. 403 PASSWORD_CHANGE_REQUIRED means "send the user to the change-password screen".
Authentication
Endpoint
Access
Request
Success response
POST /auth/register
Public
email, password, firstName, lastName, birthDate, phone?, consent (must be true)
202, empty
POST /auth/verify-email
Public
token
204
POST /auth/resend-verification
Public
email
202 (always)
POST /auth/login
Public
email, password
200: accessToken, tokenType, expiresAt, user
POST /auth/forgot-password
Public
email
202 (always)
POST /auth/reset-password
Public
token, newPassword
204
POST /auth/phone/verify
Authenticated
idToken
200: phone, phoneVerified
Users and settings
Endpoint
Access
Request
Success response
GET /users/me
Authenticated (allowed during forced change)
none
User
PUT /users/me
Authenticated
firstName, lastName, phone? (changing the phone resets its verified status. Email cannot be changed in this version)
User
PUT /users/me/password
Authenticated (allowed during forced change)
currentPassword, newPassword
200: accessToken, tokenType, expiresAt. The frontend must replace the stored token with this one
GET /users
Admin
role, enabled, q, page, size (default sort newest first, size max 100)
Page of User
POST /users
Admin
email, firstName, lastName, role (DOCTOR, SECRETARY or ADMIN)
201 User. The new user gets a "set your password" email (24 hours)
GET /users/{id}, PATCH /users/{id}
Admin
firstName?, lastName?, phone?
User
PATCH /users/{id}/role
Admin
role (only among staff roles)
User
PATCH /users/{id}/enabled
Admin
enabled
User
GET/PUT /settings
Admin
practiceName, practiceAddress, practicePhone
Settings
• User object: id, email, firstName, lastName, role, phone, phoneVerified, emailVerified, enabled, mustChangePassword, createdAt.
• Page object: content, page, size, totalElements, totalPages.
• Rules: administrators cannot disable or demote themselves. Patients cannot be created by an admin, and their role cannot be changed.
8. Error codes
Code
HTTP
When
INVALID_CREDENTIALS
401
Wrong credentials, unknown email, or locked account
UNAUTHENTICATED
401
Missing, invalid, expired or revoked token, or disabled account
EMAIL_NOT_VERIFIED
403
Correct password, email not verified
ACCOUNT_DISABLED
403
Correct password, account disabled
PASSWORD_CHANGE_REQUIRED
403
Forced change pending
ACCESS_DENIED
403
Role not allowed
INVALID_TOKEN
400
Email or reset link unknown, expired or already used
INVALID_CURRENT_PASSWORD
400
Wrong current password (400, so the frontend does not log the user out)
VALIDATION_FAILED
400
Invalid fields, weak password, missing consent
PHONE_VERIFICATION_FAILED
400
Firebase token invalid, stale, or without phone
PHONE_VERIFICATION_UNAVAILABLE
503
Firebase not configured
EMAIL_ALREADY_EXISTS
409
Admin creates a user with an existing email
ROLE_CHANGE_NOT_ALLOWED, CANNOT_MODIFY_SELF
409
Role and self-protection rules
ACCOUNT_LOCKED is removed from the reserved list.
Added later (Part 2): PHONE_ALREADY_VERIFIED (409).
9. Configuration, dependencies and risks
New settings (placeholders in application.yml, real values only in your local config or .env):
• spring.mail.*, app.mail.from, app.frontend-base-url
• app.tokens.verification-hours, app.tokens.password-reset-minutes
• app.firebase.credentials-file
• app.encryption.active-key-id and app.encryption.keys.<id>
• app.consent.policy-version (1.0)
• app.bootstrap-admin.email and .password (no defaults)
Fake values for all of these go only in application-test.yml. .env.example gets the new names with empty values.
New dependencies: spring-boot-starter-mail and firebase-admin (9.x).
Compatibility risks with Spring Boot 4.1.1:
1.  The mail starter's name and the spring.mail property names should be unchanged, but I haven't verified them against Boot 4. If one fails, I'll check the migration guide.
2.  firebase-admin brings many Google libraries. A version conflict with the Boot bill of materials is possible and would show up when you build.
3.  Binding keyring variables like APP_ENCRYPTION_KEYS_K1 to a map relies on Spring's relaxed binding. I expect it to work, but you'd see it at startup. I'll cover it with a test.
4.  Atomic counter updates and the forced-change filter rely on Hibernate 7 and Spring Security 7 behaviors that I can't compile here. The tests will reveal any mismatch.
Other risks:
• Async email can lose a message if the server stops mid-send.
• Argon2 cost on logins.
• The frontend must handle the new token returned by the password change.
10. Tests
All are written with the code, and you run them.
• Sessions: reset, password change and disabling end old sessions, and the current session survives a password change via the new token. Re-enabling does not revive old tokens. A role change takes effect at once. A token without tv is rejected. A lock leaves existing sessions valid.
• Bootstrap: creation on an empty database. No recreation when any admin exists, even a disabled one or one with a different email. An existing non-admin account is never touched. A weak password stops startup. The forced change is enforced on every other endpoint and cleared after the change.
• Login: the response for a wrong password, unknown email and locked account is identical in status and body. The lock sequence is tested with a controllable clock.
• Registration and tokens: consent required, same 202 for existing emails, only hashes in the database, single use, expiry, cooldown.
• Phone: the stub covers success, no phone, wrong provider, stale token and unavailable provider.
• Admin: a role-by-endpoint matrix, the self-protection and staff-role rules, and the user-creation email.
• Audit: the app can insert and read but not update, delete or truncate, and the owner is blocked by the triggers.
• Encryption: round trip, header contains format and key id, tampering and wrong column detected, key rotation (old data still decrypts and new data uses the new key), unknown key id, every startup validation failure, and the environment-variable binding.
• Existing tests: the Phase 0 tests are updated for the new fields and the version claim.
11. Documentation deliverables
• docs/security.md (new): sessions and token versioning, bootstrap, encryption format, keyring, rotation and key loss.
• docs/api-phase1.md (new): every endpoint with request and response fields, authentication and error codes, written for Member 2. It includes the email-link routes, the Firebase flow, the forced-change rule and the "replace the token" rule. OpenAPI annotations back it up.
• Updated: docs/auth.md, docs/api-conventions.md, docs/external-services.md (keyring variables, key register), docs/decisions.md, README.md, .env.example.
12. Points to confirm
1.  Phase 0 tokens stop working after step 1 (no tv claim). OK?
2.  Rename your encryption variable to APP_ENCRYPTION_KEYS_K1, with the same value you already generated, and add APP_ENCRYPTION_ACTIVE_KEY_ID=k1. OK?
3.  Password reset also unlocks the account and marks the email verified. OK?
4.  Logout stays client-side. The version mechanism makes an optional logout endpoint easy later. It is not included unless you want it.
5.  The password change returns a new token. Member 2 must store it.
6.  Bootstrap admin names are fixed ("Administrateur Initial") and the recovery if all admins are lost is manual SQL.
7.  Admin-readable settings only: GET /settings is admin-only in Phase 1, to be opened to other roles when billing needs it.
Part 2: Amended Phase 1 plan, the five technical points
Everything not listed here stays as approved in Part 1. Each section below replaces or extends the section of Part 1 with the same topic.
1. Encryption header authentication (replaces §4 "Format")
Stored format (unchanged): v1:<keyId>:<Base64(IV ‖ ciphertext ‖ tag)>.
What the GCM authenticated data now covers. The AAD is the UTF-8 text format|keyId|columnName, for example v1|k1|consultation.notes, built from the header as read from the stored value. So the format version, key id and column name are all authenticated, and decryption fails if any of them has been changed.
• Unambiguous encoding: format, key id and column name are restricted to lowercase letters, digits, underscores and a single dot in the column name. The characters | and : can never appear in any of them. This is checked at startup for key ids and in code for column names, so two different headers can never produce the same AAD.
• Two layers reject a modified header.
    ◦ Layer 1 checks the header: an unsupported format version or an unknown key id is rejected with a specific error before any decryption.
    ◦ Layer 2 is the cipher itself. A header that is valid but not the original (for example a different, existing key id) makes the AAD differ, so GCM authentication fails.
• Documented limit: the column name is bound, but the row id is not. A person with write access to the database could swap two encrypted values within the same column, and they would still decrypt. Binding the row id is not possible from a JPA converter and would add complexity. I propose to document this as a known limit and revisit it in Phase 4 if you want.
Tests for this point:
• Change the key id to another existing key id whose key bytes are identical (a test-only keyring built directly, bypassing the startup rule against duplicate keys). Decryption must fail with an authentication error, not an "unknown key" error. This proves the key id is inside the AAD, separately from the key choice.
• Change the key id to a different key: decryption fails.
• Change the key id to an unknown one: a specific "unknown key" error.
• Change the format version to v2 or v0: a specific "unsupported format" error.
• A package-private test seam calls the cipher step directly with a forged format value. It must fail authentication, proving the format version is inside the AAD and not only checked by the header parser.
• Also: wrong column name, flipping one byte in the IV, ciphertext or tag, truncated payload, missing header parts, key ids with illegal characters.
2. Audit log protection and its limits (replaces the audit paragraphs of §4 and §5)
PostgreSQL protections work at different levels, and I will not claim more than each can give.
Threat
Protected?
By what
Application bug, or SQL injection running as cabinet_app
Yes
Table privileges: UPDATE, DELETE and TRUNCATE are revoked from cabinet_app. It has no ownership, so it also cannot disable triggers or drop the table, and it has no superuser rights
Accidental UPDATE or DELETE by someone connected as cabinet_owner
Yes
Triggers raise an exception for UPDATE, DELETE and TRUNCATE
A deliberate action by cabinet_owner
No
The owner can disable or drop the triggers, re-grant privileges, or drop the table
A PostgreSQL superuser, or anyone with access to the server's files or backups
No
A superuser can bypass triggers and privileges, and can edit data directly
Forged entries inserted by the application
No
Append-only does not mean authentic: cabinet_app needs INSERT to work. There is no hash chain or signature (not required by the cahier)
Important consequence for deployment. Flyway currently runs inside the backend at startup, so the running backend process holds the cabinet_owner password in its configuration. A compromised application could then use it, and the privilege protection above would no longer hold against that attacker. Measures that require restricting privileged access, to be documented in docs/security.md and coordinated with Member 4 (not Phase 1 code):
1.  Run migrations as a separate step (a one-shot container) with the owner credentials, and give the backend container only cabinet_app credentials with Flyway disabled in that deployment.
2.  Keep the owner and superuser credentials out of every running service, and keep PostgreSQL's port closed to anything but the backend and Metabase.
3.  Optionally log DDL statements (log_statement = ddl) so a trigger being dropped leaves a trace.
4.  Protect database backups at the same level as the database.
On a developer machine both sets of credentials exist locally, which is accepted.
This matches the cahier, which asks for audit logs kept without ordinary modification or deletion. Deliberate action by privileged database administrators is outside what any measure inside the database can stop.
Tests: cabinet_app can insert and read but cannot update, delete or truncate. The owner's UPDATE, DELETE and TRUNCATE are blocked by the triggers. I will not write a test asserting that the owner can bypass them, but the limit stays documented.
3. Staff password-setting flow (new subsection, replaces "admin-created accounts" wording)
Decision: no new token type. The existing PASSWORD_RESET type is reused. A dedicated type isn't needed because a token already stores its own expires_at, so a setup link simply gets the 24-hour lifetime (app.tokens.verification-hours) while self-requested resets keep 60 minutes. What differs between the two cases is only the email text, chosen by the code that sends it. The link can carry a cosmetic &setup=1 so the frontend can adapt its wording. The backend ignores it.
Account state before the password is set.
• users.password_hash becomes nullable. A NULL hash means "no password set yet".
• A database check allows a NULL hash only for non-PATIENT roles. Patients always register with a password.
• The account is created with enabled = true, email_verified = false, must_change_password = false, a NULL hash, and token_version = 0.
Approved adjustment (supersedes the NULL-hash check above). The database constraint allows a NULL password hash only for pending non-PATIENT accounts that have not completed password setup: password_hash IS NOT NULL OR (role <> 'PATIENT' AND email_verified = FALSE). A verified staff account must never be left without a password. Redeeming the setup link sets the password and email_verified = true in the same transaction, so the constraint holds at every moment.
Why it cannot log in. Login has no password to verify: it runs the same dummy check as for an unknown email and returns the generic 401 INVALID_CREDENTIALS. No token can be issued by any other route. Password reset returns 204 and does not log the user in.
Flow:
1.  Admin calls POST /users. The user row, the token hash and the French "définir votre mot de passe" email are created. The email is sent after the transaction commits.
2.  The staff member opens the link and sends POST /auth/reset-password with the token and a new password.
3.  In one transaction: the token is consumed with a conditional update, so a double click or two simultaneous requests succeed only once. The password is stored, the version is bumped, the lockout counter is reset, email_verified becomes true, and any other outstanding reset or setup tokens of that account are consumed.
4.  The user then logs in normally.
When is email verification complete? At the moment the emailed token is successfully redeemed, since the link was delivered to that mailbox. The same rule applies to a patient who resets a password before verifying.
Edge cases:
• If the link expires, the user uses "forgot password" on the login page, which works for pending accounts. No extra "resend" endpoint is added.
• A reset never re-enables a disabled account. Login still returns 403 ACCOUNT_DISABLED after a correct password.
• A wrong email entered by the admin cannot be edited, because email is immutable in this version. The fix is to disable that account and create a new one.
• Admin responses show a new passwordSet boolean, so the admin can see pending invitations.
Tests: a pending account cannot log in with any password, with the emailed token, or with an empty password. The setup email contains the 24-hour link. Redeeming sets the password and email_verified and allows login. A second redeem fails with INVALID_TOKEN. Two simultaneous redeems yield exactly one success. A disabled account stays disabled after a reset. The database refuses a NULL hash for a PATIENT.
Approved addition to the tests: the database also refuses a NULL hash for a verified staff account, and refuses removing the password from a verified account later.
4. Phone-number uniqueness (new subsection)
Rule: a verified phone number belongs to at most one account. Unverified numbers carry no uniqueness, because nobody has proven ownership of them.
Database level (the authority):
• A partial unique index on users.phone restricted to rows where phone_verified is true.
• A check that phone_verified is true only when phone is set.
• A check that any stored phone is in E.164 format (+ followed by 8 to 15 digits, not starting with 0), so the same number cannot appear in two spellings.
Approved adjustment (supersedes "8 to 15 digits"). Use the general E.164 syntax: +, followed by a non-zero first digit, at most 15 digits in total, with no arbitrary minimum length. Regular expression: ^\+[1-9][0-9]{0,14}$. Use proper application-level phone validation where possible (parsing and "possible number" checks arrive with the endpoints in Step 2). The database CHECK is the syntax gate only.
Service level:
1.  POST /auth/phone/verify: after the Firebase checks, the phone is taken from the token's phone_number claim (already E.164).
2.  A friendly pre-check looks for another account with that verified number.
3.  The update is flushed inside the service method, so a violation of the unique index is caught there rather than at commit. Two simultaneous verifications of the same number cannot both succeed: the loser gets 409 PHONE_ALREADY_VERIFIED.
4.  Submitting the same number again for the same account is idempotent and returns 200.
Resetting verification. Phone changes go through a single entity method that sets phone_verified = false whenever the number actually changes or is cleared. The public setters do not exist, so no other code path can change a number without that reset.
• PUT /users/me and PATCH /users/{id} by an admin both reset the status when the number changes. The same number leaves it unchanged.
• The old number becomes free for another account once it is no longer the verified number of this account.
API consequence: phone fields (in registration, profile and admin edits) must be E.164, for example +21612345678. Member 2 needs an international phone input. The 409 response says the number is already verified on another account. That reveals little, since the caller just proved ownership of the number through Firebase.
Tests:
• Two threads verifying the same number on two accounts: exactly one 200, one 409, and exactly one verified row in the database.
• A sequential duplicate returns 409.
• Re-verifying the same number on the same account returns 200.
• Changing the number resets verification, as does clearing it, and so does an admin edit. An unchanged number keeps its status.
• A new account can verify the number after its previous owner changed numbers.
• Directly in SQL: two verified rows with the same phone fail, a non-E.164 phone fails, and phone_verified without a phone fails.
5. Existing-user migration and name validation (replaces the "users" row of §6)
Expected situation: Phase 0 has no endpoint that creates users, so a normal database has zero rows. The migration is written to be safe if there are some, for example a manual insert.
Steps, in one transactional migration (PostgreSQL rolls everything back if any step fails):
1.  Add first_name and last_name as nullable columns.
2.  Backfill existing rows with fixed, readable placeholders that pass the application's name rules: Prénom à renseigner and Nom à renseigner. I do not derive names from email addresses, which would invent data. The migration reports how many rows were filled.
3.  Add the constraints and set both columns NOT NULL, with no default, so nothing can be inserted without names.
4.  Defensive cleanup before the phone constraints: non-E.164 phones are set to NULL and un-verified, and duplicate verified numbers keep only the earliest one. This affects zero rows on a normal Phase 0 database.
Anyone who ends up with a placeholder name corrects it through PUT /users/me or an admin edit.
Validation, applied to every way a user is created or edited:
• First and last name: trimmed, 1 to 100 characters, at least one letter, allowed characters are letters (including accents), spaces, hyphens, apostrophes and periods.
• Database level: a check that neither name is empty after trimming, plus a maximum length.
• Where it applies: registration, admin POST /users, PUT /users/me, admin PATCH /users/{id} (when a name is provided), and the bootstrap admin (the fixed name passes).
• UserAccount.create takes the names as required parameters. I update the Phase 0 tests accordingly.
Tests: a migration test runs the old V1 on a separate schema, inserts a Phase 0-style user with no names, then migrates to the latest version. It asserts the placeholders pass the same validation as normal input, the columns are NOT NULL, and a new insert without names fails. Further tests: missing, blank, whitespace-only, 101-character and digit-only names are rejected with 400 VALIDATION_FAILED on registration, admin creation and profile edit, and empty names are rejected directly in SQL.
6. Amended migration table (replaces the §6 table)
Migration
Content
users
Add first_name, last_name (steps in section 5), reg_birth_date (nullable), token_version, must_change_password. Make password_hash nullable with the PATIENT check. Add the phone checks and the partial unique index for verified phones. Name checks
verification_token
Unchanged
consent
Unchanged
audit_log
Unchanged: revoke UPDATE, DELETE and TRUNCATE from cabinet_app, plus the three triggers (protections and limits in section 2)
system_setting
Unchanged
Approved adjustments to this table: the users row uses the general E.164 syntax (see section 4) and the NULL-password constraint password_hash IS NOT NULL OR (role <> 'PATIENT' AND email_verified = FALSE) (see section 3). btree_gist is not created in Phase 0 or Phase 1: it moves to the scheduling migration.
7. API and error-code amendments
• User object gains passwordSet (boolean). The other fields are unchanged.
• POST /users: creates a pending account (NULL password) and sends the setup email. The response is 201.
• PUT /users/me and PATCH /users/{id}: phone must be E.164 or null. A changed or cleared phone resets phoneVerified.
• POST /auth/phone/verify: adds 409 PHONE_ALREADY_VERIFIED.
• POST /auth/reset-password: also serves staff setup links. It returns 204 and never logs the user in.
• New error code: PHONE_ALREADY_VERIFIED (409). All other codes are unchanged.
8. Documentation updates
• docs/security.md: the authenticated header, the row-swap limit, audit protections and limits, the deployment recommendations, the staff flow, phone uniqueness.
• docs/api-phase1.md: the E.164 rule, passwordSet, PHONE_ALREADY_VERIFIED, and the staff setup link behaviour.
• A short note for Member 4: run Flyway as a separate step with owner credentials, and give the backend only cabinet_app credentials.
9. Points to confirm
1.  Staff setup reuses the existing PASSWORD_RESET token type, with password_hash nullable for pending accounts. Agreed?
2.  E.164 is mandatory for every phone input, which requires Member 2 to use an international phone field. Agreed?
3.  Placeholder names (Prénom à renseigner, Nom à renseigner) are used for any pre-existing user rows. Agreed?
4.  Row-swap limit accepted: the AAD includes the column but not the row id. Revisit in Phase 4. Agreed?
5.  Flyway separation is a deployment recommendation for Member 4, not Phase 1 code. Agreed?
Part 3: Approval record and final adjustments
This part records your decisions from the conversation. It is not part of either plan above.
A. Decisions on the eight questions of the first Phase 1 plan
1.  Approved adding first and last names to the users table.
2.  Approved automatic first-admin creation with the safeguards. The initial administrator must be forced to change the bootstrap password at first login.
3.  Phone verification is optional.
4.  Emails in French, API error messages in English.
5.  Generic 401 INVALID_CREDENTIALS also for locked accounts, to avoid revealing whether an account exists or is locked. Five failures, 15-minute lockout and Option B kept.
6.  Administrators cannot disable or demote themselves.
7.  Practice settings stay in Phase 1.
8.  Consent policy version 1.0 initially, configurable.
B. Decisions on the seven points of Part 1, section 12
1.  Phase 0 tokens may become invalid with the token_version mechanism.
2.  Rename the encryption variable to APP_ENCRYPTION_KEYS_K1, add APP_ENCRYPTION_ACTIVE_KEY_ID=k1, keep the exact same key value.
3.  Password reset may unlock the account and mark the email verified.
4.  Logout remains client-side, with the documented limitation about copied tokens.
5.  Password change returns a new token, which the frontend must store immediately.
6.  Bootstrap administrator has the fixed name "Administrateur Initial", editable later.
7.  GET /settings and PUT /settings remain admin-only in Phase 1.
C. Decisions on the five points of Part 2
1.  Reuse PASSWORD_RESET for staff password setup, with a 24-hour expiry for setup links and 60 minutes for ordinary resets.
2.  Require E.164 phone numbers, using the general syntax: +, a non-zero first digit, at most 15 digits, no arbitrary minimum of 8 digits. Use proper application-level phone validation where possible.
3.  Use the proposed placeholder names for existing users.
4.  Accept the encrypted-value row-swap limitation and document it for review in Phase 4.
5.  Document Flyway separation for Member 4 without adding it to Phase 1 implementation.
Additional safeguard: the database constraint allows a NULL password hash only for pending non-PATIENT accounts that have not completed password setup. A verified staff account must not be left without a password.
D. Earlier decisions that stay in force
• Lock behaviour (Option B): a locked account cannot make new login attempts, but existing sessions stay valid until expiry. Disabling an account invalidates sessions.
• Moving btree_gist from Phase 0 to the scheduling migration.
• Default privileges so cabinet_app can never create tables or modify or delete audit logs.
• Stack, JWT Bearer (no cookies, no CSRF), sessionStorage and Spring Security Resource Server as approved.
E. Gaps
Nothing from the two plans was missing. These items were referenced but never produced as text, so no source exists:
• docs/api-phase1.md, the endpoint reference for Member 2, which is a Step 2/3 deliverable.
• The app.bootstrap-admin.*, app.firebase.credentials-file and app.consent.policy-version settings. They belong to Steps 2 and 3, so they are not in Step 1's application.yml.