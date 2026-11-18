# External services and secrets (prepared before Phase 1)

Nothing here is committed to Git. Every secret reaches the backend through an environment variable (or a git-ignored file),
and the application refuses to start if a required one is missing. Audience: Member 1 (set-up), Members 2 and 4 (integration).

| Service | Purpose | Contains a secret? | Required to start the app? |
|---|---|---|---|
| Mailpit (dev) / SMTP (deployed) | Verification and password-reset emails (later: appointment emails) | Only for a real SMTP server | Yes (`MAIL_HOST`) |
| Firebase Authentication | Phone-number verification by OTP (not appointment SMS) | **Yes**: service-account key file | No (see 2.5) |
| Encryption key | AES-256-GCM encryption of medical data and documents | **Yes** | Yes |

---

## 1. Mailpit (local SMTP testing)

Mailpit is a local mail catcher: it accepts any email and shows it in a web page. Nothing is ever delivered outside your machine.

| Item | Value |
|---|---|
| Image | `axllent/mailpit` (pin a specific version tag from Docker Hub; do not use `latest`) |
| SMTP port | 1025, no authentication, no TLS |
| Web UI | http://localhost:8025 |
| Storage | In memory by default, so emails disappear when the container restarts |

Compose service (add it to your own compose file; bind to localhost only):
```yaml
  mailpit:
    image: axllent/mailpit:<pinned-version>
    ports:
      - "127.0.0.1:1025:1025"
      - "127.0.0.1:8025:8025"
```
Backend settings for Mailpit: `MAIL_HOST=localhost`, `MAIL_PORT=1025`, empty username and password, `MAIL_SMTP_AUTH=false`, `MAIL_SMTP_STARTTLS_ENABLE=false`.
For a real SMTP server later: use its host/port, set `MAIL_SMTP_AUTH=true` and `MAIL_SMTP_STARTTLS_ENABLE=true`, and keep the password out of Git.
Automated tests will **not** depend on Mailpit (they use a fake mail sender), so tests run without it.

---

## 2. Firebase Authentication (phone OTP)

### 2.1 How it works
1. The frontend (Member 2, Firebase JS SDK) asks Firebase to send an SMS code to the phone number and confirms the code the user types.
2. Firebase gives the frontend an **ID token**. The frontend sends it to `POST /api/v1/auth/phone/verify` (with the user's normal Bearer token).
3. The backend verifies the ID token with the Firebase Admin SDK (signature, expiry, audience = your project), reads the verified `phone_number` claim,
   and stores it as the user's phone with `phone_verified = true`. The backend never trusts a "verified" flag sent by the client.

### 2.2 Console set-up (you)
1. Create a Firebase project (Analytics is not needed).
2. **Authentication → Sign-in method → Phone → Enable.**
3. **Cost/plan:** according to Firebase's quota page, sending verification SMS messages is available on the **Blaze (pay-as-you-go) plan only**.
   For development and demos, use **fictional test numbers** instead (Authentication → Sign-in method → Phone → "Phone numbers for testing"):
   you define a number and a fixed code, no SMS is sent, nothing is billed, and it matches the rule that demos use fictional data.
   If you do enable Blaze for real SMS, set a budget alert first. Check the current rules in your console before relying on this.
4. Authentication → Settings → **Authorized domains**: `localhost` is there by default; add the deployed domain later.
5. If your console offers an SMS region policy, allow only the countries you need (for example Tunisia) to reduce abuse.
6. Register a **Web app** (Project settings → General). Give Member 2 the web config values (apiKey, authDomain, projectId, appId).
   These are public identifiers, not secrets, and belong in the frontend's own `.env` (`VITE_...`).

### 2.3 Backend credentials: the service-account key
The Admin SDK needs a **service account** to verify ID tokens (Firebase documentation). Project settings → **Service accounts → Generate new private key** downloads a JSON file.
The project id is read from that file.

How to provide it securely:
* Store it **outside the source tree or in the git-ignored `secrets/` folder**, for example `backend/secrets/firebase-service-account.json`.
* Point the backend at it with **`APP_FIREBASE_CREDENTIALS_FILE=<path>`**. A file path is used on purpose: the JSON never goes into an environment variable, a properties file, or the image.
* Docker: Member 4 mounts it read-only and sets the variable to the in-container path, for example
  `./secrets/firebase-service-account.json:/run/secrets/firebase-service-account.json:ro` with `APP_FIREBASE_CREDENTIALS_FILE=/run/secrets/firebase-service-account.json`.
* Never commit it, put it in an image, paste it in chat, email or screenshots. It gives administrative access to the Firebase project.
* If it is ever exposed: delete that key in Google Cloud Console (IAM → Service accounts → Keys), then generate a new one. Deleting the file from Git history is not enough.
* The backend and the frontend must use the **same Firebase project**; a mismatch makes every verification fail.

### 2.4 Dependency
The backend will add `com.google.firebase:firebase-admin` (a recent 9.x release; I will pin the newest stable one in the Phase 1 plan).
The SDK sits behind a `PhoneVerificationProvider` interface, so tests use a stub and never contact Firebase.

### 2.5 Behaviour when credentials are not configured (proposal)
The application starts normally and logs a warning. `POST /auth/phone/verify` then answers **503 `PHONE_VERIFICATION_UNAVAILABLE`**.
It never accepts a phone as verified without a real verification. This lets Members 2-4 work before Firebase is ready.

---

## 3. Encryption key (medical data at rest)

| Item | Requirement |
|---|---|
| Algorithm | **AES-256-GCM** (`AES/GCM/NoPadding`, standard Java JCA, no extra library) |
| Key length | **256 bits = exactly 32 random bytes** |
| Key format | **Standard Base64 of those 32 bytes** (44 characters ending in `=`). No hex, no passphrase |
| IV / nonce | 12 random bytes per encryption (never reused, generated by `SecureRandom`) |
| Auth tag | 128 bits |
| Stored value | `v1:` + Base64(IV ‖ ciphertext ‖ tag) in a `TEXT` column. The `v1` prefix reserves room for a later key rotation without redesign |
| Bound context (AAD) | The column name (for example `consultation.notes`), so an encrypted value cannot be copied into another field and still decrypt |
| Encrypted | Consultation notes and diagnoses, prescription content, antecedents and allergies, uploaded document files |
| Not encrypted | Names, email, phone, appointment times, invoice amounts (protected by role-based access instead, as in the plan) |

Generate it once per environment:
```bash
openssl rand -base64 32
```
PowerShell (works on Windows PowerShell 5.1 and 7; `Get-Random` is not cryptographically secure, so do not use it):
```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```
Provide it as **`APP_ENCRYPTION_KEY`**. The app **fails at startup** if it is missing, not valid Base64, or not exactly 32 bytes. There is no default.

Handling rules:
* Use a **different key** for development, demo and any deployed environment. Tests use a fake key in `application-test.yml` that is never used elsewhere.
* Keep a backup copy in a password manager or other offline storage. **If the key is lost, the encrypted data cannot be recovered. If it is changed, existing encrypted data can no longer be read.**
* Never log it, commit it, or put it in an image. Key rotation is not implemented in this version.
* Database dumps contain only ciphertext, so back up the key separately from any database backup.

---

## 4. Configuration reference for Phase 1

### 4.1 New environment variables
| Variable | Example (development) | Secret | Notes |
|---|---|---|---|
| `MAIL_HOST` | `localhost` | no | Required, no default |
| `MAIL_PORT` | `1025` | no | |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | empty for Mailpit | **password: yes** | Only for a real SMTP server |
| `MAIL_SMTP_AUTH` | `false` | no | `true` with real SMTP |
| `MAIL_SMTP_STARTTLS_ENABLE` | `false` | no | `true` with real SMTP |
| `APP_MAIL_FROM` | `no-reply@cabinet.local` | no | Sender address |
| `APP_FRONTEND_BASE_URL` | `http://localhost:5173` | no | Used to build links in emails |
| `APP_VERIFICATION_TOKEN_HOURS` | `24` | no | Email-verification link lifetime |
| `APP_PASSWORD_RESET_TOKEN_MINUTES` | `60` | no | Reset link lifetime |
| `APP_FIREBASE_CREDENTIALS_FILE` | `./secrets/firebase-service-account.json` | **points to a secret file** | Optional, see 2.5 |
| `APP_ENCRYPTION_KEY` | output of the command in section 3 | **yes** | Required, no default |

Already defined in Phase 0: `DB_*`, `FLYWAY_*`, `APP_JWT_SECRET`, `APP_JWT_EXPIRATION_MINUTES`, `APP_TIMEZONE`, `APP_CORS_ALLOWED_ORIGINS`, `APP_MAX_FAILED_LOGINS`, `APP_LOCKOUT_MINUTES`, and `APP_BILLING_CURRENCY` (empty until Phase 6).

### 4.2 Where each thing lives
| Item | Location | Git |
|---|---|---|
| Variable names and empty placeholders | `.env.example` | committed |
| Your real values (Docker, shell) | `.env` | **ignored** |
| Your real values (running from the IDE/Maven) | `config/application-local.yml` (template: `config/application-local.example.yml`) | **ignored** |
| Firebase key file | `secrets/` | **ignored** |
| Fake values for automated tests | `src/test/resources/application-test.yml` | committed (test-only fakes) |

Add to `.gitignore` if not already present:
```
/config/application-local.yml
/secrets/
*-firebase-adminsdk-*.json
```
(`.env`, `*.pem` and `*.key` are already ignored.)

### 4.3 What the Phase 1 design will assume because of this preparation
* `EmailSender` interface with an SMTP implementation (Spring Mail). Verification and password-reset emails are sent after the database transaction commits; a failure is logged and the user can request a new email.
  These account emails are separate from the appointment-notification table of Phase 5.
* Email links point to `APP_FRONTEND_BASE_URL`, for example `/verify-email?token=...` and `/reset-password?token=...`. **Member 2 must create these two routes** (paths to be confirmed in the Phase 1 plan).
* `PhoneVerificationProvider` interface: Firebase implementation plus a test stub. The backend also checks that the Firebase ID token is recent (the sign-in just happened), not an old token being replayed.
* `FieldEncryptor` service and a JPA attribute converter implementing section 3; used by the medical entities in Phase 4. The key is validated at startup from Phase 1 onward.
* Login lockout only blocks new login attempts (Option B); existing sessions are unaffected.

---

## 5. Your preparation checklist
- [ ] Mailpit running; http://localhost:8025 opens.
- [ ] Firebase project created, Phone sign-in enabled, at least one fictional test number with a code defined.
- [ ] Service-account JSON saved in `secrets/` (git-ignored); web-app config handed to Member 2.
- [ ] Encryption key generated, saved in `.env` / `application-local.yml`, and **backed up outside the repository**.
- [ ] `.gitignore` entries added; run `git status` and confirm none of these files is listed.
