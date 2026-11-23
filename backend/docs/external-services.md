# External services and secrets

Nothing here is committed to Git. Every secret reaches the backend through an environment variable (or a git-ignored file),
and the application refuses to start if a required one is missing. Audience: Member 1 (set-up), Members 2 and 4 (integration).

| Service | Purpose | Contains a secret? | Required to start the app? |
|---|---|---|---|
| Mailpit (dev) / SMTP (deployed) | Verification and password-reset emails (later: appointment emails) | Only for a real SMTP server | Yes (`MAIL_HOST`) |
| Firebase Authentication | Phone-number verification by OTP (not appointment SMS) | **Yes**: service-account key file | No (see 2.5) |
| Encryption key | AES-256-GCM encryption of medical data and documents | **Yes** | Yes |
| Stripe (test mode) | Online payment of invoices (Phase 6), section 5 | **Yes**: `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET` | No: without keys, online payment answers 503 |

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

**Phase 5 notifications** use the same SMTP settings. Appointment e-mails leave a few seconds after the operation; the
reminder 24 h before the appointment. To see a reminder locally without waiting, book an appointment a little more than 24 h
ahead: it is sent about one poll interval (30 s) after its due time. Optional settings (`.env.example`):
`APP_NOTIFICATIONS_ENABLED` (default `true`; `false` sends nothing and lets the queue fill, e.g. for a migration-only
container), `APP_NOTIFICATIONS_POLL_INTERVAL` (default `PT30S`), `APP_NOTIFICATIONS_BATCH_SIZE` (default 20). If several
backend instances run, each may dispatch: rows are claimed with `SKIP LOCKED`, so no row is sent twice by two instances.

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

### 2.4 Dependency (implemented in Phase 1)
`com.google.firebase:firebase-admin` **9.12.0**, with its Cloud Storage and Firestore clients excluded (only ID-token verification is used).
The SDK sits behind a `PhoneVerificationProvider` interface, so tests use a stub and never contact Firebase.

### 2.5 Behaviour when credentials are not configured (implemented)
The application starts normally and logs a warning. `POST /auth/phone/verify` then answers **503 `PHONE_VERIFICATION_UNAVAILABLE`**.
It never accepts a phone as verified without a real verification. A credentials file that is **configured but unreadable stops startup**.

---

## 3. Encryption keyring (medical data at rest)

Full design, rotation procedure and limits: `security.md` section 6.

| Item | Requirement |
|---|---|
| Algorithm | **AES-256-GCM** (`AES/GCM/NoPadding`, standard Java JCA, no extra library) |
| Key length | **256 bits = exactly 32 random bytes** per key |
| Key format | **Standard Base64 of those 32 bytes** (44 characters ending in `=`). No hex, no passphrase |
| IV / nonce | 12 random bytes per encryption (never reused, generated by `SecureRandom`) |
| Auth tag | 128 bits |
| Stored value | `v1:<keyId>:` + Base64(IV ‖ ciphertext ‖ tag), e.g. `v1:k1:…`. Files: the same header followed by raw bytes |
| Authenticated data (AAD) | `<format>\|<keyId>\|<column>` (e.g. `v1\|k1\|consultation.notes`): a value cannot be moved to another column, and its header cannot be edited |
| Encrypted (Phase 4) | Consultation notes and diagnoses, prescription content, antecedents and allergies, uploaded document files |
| Not encrypted | Names, email, phone, appointment times, invoice amounts (protected by role-based access instead) |

Configuration (a **keyring**: one variable per key, plus the id used for new encryptions):
```
APP_ENCRYPTION_ACTIVE_KEY_ID=k1
APP_ENCRYPTION_KEYS_K1=<Base64 of 32 random bytes>
```
In `config/application-local.yml` the same is written as `app.encryption.active-key-id: k1` and `app.encryption.keys.k1: <value>`.
The app **fails at startup** if the keyring is empty, the active id is missing or not in the keyring, a key id is not lowercase
letters/digits/underscores, a key is not Base64 of exactly 32 bytes, or two ids share the same key. There is no default.

Generate a key once per environment:
```bash
openssl rand -base64 32
```
PowerShell (works on Windows PowerShell 5.1 and 7; `Get-Random` is not cryptographically secure, so do not use it):
```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

Handling rules:
* Use a **different key** for development, demo and any deployed environment. Tests use fake keys in `application-test.yml` that are never used elsewhere.
* **If an encryption key is lost, everything encrypted with it is permanently unrecoverable.** There is no backdoor, and database backups do not help (they contain only ciphertext).
* Back up every key id separately from database backups, in at least two secure offline places, and keep a **key register**
  (key id, creation date, status active/retired, backup location; never the key itself). Test restoring before relying on it.
* Never log it, commit it, or put it in an image. Rotation: add a new key id, make it active, keep the old one until no data or backup uses it (`security.md` section 6).

---

## 4. Configuration reference for Phase 1

### 4.1 Environment variables added in Phase 1
| Variable | Example (development) | Secret | Notes |
|---|---|---|---|
| `MAIL_HOST` | `localhost` | no | Required, no default (the `dev` profile sets Mailpit values) |
| `MAIL_PORT` | `1025` | no | Default 587 |
| `MAIL_USERNAME`, `MAIL_PASSWORD` | empty for Mailpit | **password: yes** | Only for a real SMTP server |
| `MAIL_SMTP_AUTH` | `false` | no | Default `true` (real SMTP) |
| `MAIL_SMTP_STARTTLS_ENABLE` | `false` | no | Default `true` (real SMTP) |
| `APP_MAIL_FROM` | `no-reply@cabinet.local` | no | Required outside `dev` |
| `APP_FRONTEND_BASE_URL` | `http://localhost:5173` | no | Required outside `dev`; links in e-mails |
| `APP_VERIFICATION_TOKEN_HOURS` | `24` | no | E-mail verification and staff setup links |
| `APP_PASSWORD_RESET_TOKEN_MINUTES` | `60` | no | Self-requested reset links |
| `APP_CONSENT_POLICY_VERSION` | `1.0` | no | Version recorded with each registration consent |
| `APP_FIREBASE_CREDENTIALS_FILE` | `./secrets/firebase-service-account.json` | **points to a secret file** | Optional, see 2.5 |
| `APP_ENCRYPTION_ACTIVE_KEY_ID` | `k1` | no | Required |
| `APP_ENCRYPTION_KEYS_<ID>` | `APP_ENCRYPTION_KEYS_K1=<key>` | **yes** | At least one; see section 3 |
| `APP_BOOTSTRAP_ADMIN_EMAIL`, `APP_BOOTSTRAP_ADMIN_PASSWORD` | your admin e-mail / a strong password | **password: yes** | Optional, no defaults. Creates the first admin only if none exists; remove after the first start (`security.md` section 3) |

Already defined in Phase 0: `DB_*`, `FLYWAY_*`, `APP_JWT_SECRET`, `APP_JWT_EXPIRATION_MINUTES`, `APP_TIMEZONE`, `APP_CORS_ALLOWED_ORIGINS`, `APP_MAX_FAILED_LOGINS`, `APP_LOCKOUT_MINUTES`, and `APP_BILLING_CURRENCY` (empty until Phase 6).
`APP_ENCRYPTION_KEY` (single key) was **replaced** by the keyring variables; the existing key value is kept as `k1`.

Added in Phase 4: `APP_DOCUMENTS_STORAGE_DIR` (not secret; required outside `dev`, where it defaults to
`./storage/documents`, git-ignored): folder of the encrypted medical documents. The upload limit (10 MB) is fixed by the
approved plan (`app.documents.max-size-bytes`, multipart limits 11 MB / 12 MB).

### 4.2 Where each thing lives
| Item | Location | Git |
|---|---|---|
| Variable names and empty placeholders | `.env.example` | committed |
| Your real values (Docker, shell) | `.env` | **ignored** |
| Your real values (running from the IDE/Maven) | `config/application-local.yml` (template: `config/application-local.example.yml`) | **ignored** |
| Firebase key file | `secrets/` | **ignored** |
| Fake values for automated tests | `src/test/resources/application-test.yml` | committed (test-only fakes) |

### 4.3 What was implemented in Phase 1 on top of this preparation
* `EmailSender` interface with an SMTP implementation (Spring Mail). Account e-mails (French, plain text) are sent asynchronously **after the database transaction commits**; a failure is logged and the user can request a new e-mail. They are separate from the Phase 5 notification table.
* E-mail links point to `APP_FRONTEND_BASE_URL`: `/verify-email?token=...` and `/reset-password?token=...` (staff setup adds `&setup=1`). **Member 2 must create these two routes** (`api-phase1.md`).
* `PhoneVerificationProvider`: Firebase implementation plus a test stub. The token must come from a `phone` sign-in less than 5 minutes old.
* `FieldEncryptor`, `Keyring` and a base JPA converter implementing section 3, used by the medical entities in Phase 4. The keyring is validated at startup.
* Login lockout only blocks new login attempts (Option B); existing sessions are unaffected.

---

## 5. Stripe (online payments, Phase 6, TEST MODE ONLY)

Stripe Checkout lets patients pay invoices online. The backend refuses live keys at startup and live events at the
webhook, so this setup can only take test payments. Tunisia is not a Stripe account country: the TND invoice is charged
as the same number in USD (`NOMINAL_1_TO_1`), a **test-mode demonstration** whose production use needs a separate review
(`project-reference/phase-6-approved-plan.md` §20.2).

### 5.1 Account and keys
1. Create a Stripe account at https://dashboard.stripe.com and stay in **Test mode** (toggle at the top).
2. *Developers → API keys*: copy the **secret key** `sk_test_…` (or create a restricted key `rk_test_…` with write access
   to **Checkout Sessions** only).
3. Put it in `STRIPE_SECRET_KEY` (`.env`), or in `app.billing.stripe.secret-key` (`config/application-local.yml`).
   Never commit it, never paste it in an issue or chat.
4. Set `APP_BILLING_CURRENCY=TND` (`app.billing.currency`). Empty means billing is off (endpoints answer 503); any other
   value stops startup.

### 5.2 Webhook signing secret
The backend credits a payment only from a **signed** webhook (`POST /api/v1/payments/stripe/webhook`).
* **Local development: the Stripe CLI** (https://docs.stripe.com/stripe-cli).
  1. Run `stripe login`, then `stripe listen --events checkout.session.completed,checkout.session.expired --forward-to localhost:8080/api/v1/payments/stripe/webhook`.
  2. The CLI prints a signing secret `whsec_…`: put it in `STRIPE_WEBHOOK_SECRET` (`app.billing.stripe.webhook-secret`).
     It is **different** from the Dashboard endpoint's secret and changes with each `stripe login`.
* **Deployed backend**: Dashboard → *Developers → Webhooks → Add endpoint*.
  1. URL: `https://<host>/api/v1/payments/stripe/webhook`.
  2. Events: `checkout.session.completed` and `checkout.session.expired`.
  3. Put that endpoint's signing secret in `STRIPE_WEBHOOK_SECRET`.
* **Redelivering an event** (e.g. after the backend was down): `stripe events resend <evt_id>`, or *Resend* in the
  Dashboard. Delivering the same event twice is harmless (idempotent).

### 5.3 Test cards
On Stripe's page use `4242 4242 4242 4242`, any future expiry date, any CVC. Other scenarios (declines, 3-D Secure):
https://docs.stripe.com/testing. Never use a real card, and never type card numbers into the application.

### 5.4 Return URLs and clock
* After payment Stripe redirects to `APP_FRONTEND_BASE_URL/patient/invoices/<invoiceId>?checkout=success` (or
  `?checkout=cancel`). **Member 2 must create this route** (`api-phase6.md`).
* **Keep the backend host's clock NTP-synchronised** (Docker hosts usually are). The correctness of closing unfinished
  online payments relies on Stripe's own time, read from its `Date` response header, not on the server clock. A skewed
  server clock only makes "retry after" estimates less accurate, and can make Stripe refuse new sessions (more than about
  5 minutes of skew).
* A read-only reconciliation job runs every 5 minutes (`APP_BILLING_SWEEP_ENABLED`, default `true`).

---

## 5b. Metabase (reporting dashboards, Phase 7)

* **Development service**: `docker compose -f docker-compose.dev.yml --env-file .env --profile metabase up -d`, then
  http://127.0.0.1:3000. Image `metabase/metabase:v0.65.3` (open-source edition, pinned: the configuration check and
  its test are written for this version). Its own H2 application database lives in the `metabase-data` volume.
  Production deployment belongs to Member 4, with the same settings.
* **Database passwords**: the admin connection uses `metabase_ro` (`METABASE_RO_PASSWORD`, already in `.env`). Each
  personal connection uses the password printed **once** by `add-metabase-user.sh`; type it into the connection form
  and keep it nowhere else. A lost password: revoke and provision again.
* **Configuration-check API key** (`METABASE_CHECK_API_KEY`): created in Metabase (Admin > Settings > Authentication >
  API keys), name `configuration-check`, group **Administrators**. An environment variable of the machine that runs
  the check only: never in `.env` committed files, `application-local.yml`, the repository, a command line or a log.
  Rotate every 6 months and when an admin leaves. Procedure: `reporting.md` §5.
* **Upgrades**: change the pinned tag in `docker-compose.dev.yml` and `MetabaseConfigCheck.METABASE_VERSION`, then run
  `mvn -B verify -Pmetabase-it` before using the new version.

## 6. Your preparation checklist
- [ ] Mailpit running; http://localhost:8025 opens.
- [ ] Firebase project created, Phone sign-in enabled, at least one fictional test number with a code defined.
- [ ] Service-account JSON saved in `secrets/` (git-ignored); web-app config handed to Member 2.
- [ ] Encryption key generated, saved as `APP_ENCRYPTION_KEYS_K1` (`.env`) / `app.encryption.keys.k1` (`application-local.yml`), recorded in the key register and **backed up outside the repository**.
- [ ] `.gitignore` entries in place; run `git status` and confirm none of these files is listed.
- [ ] Phase 7: group roles created once on the existing database (`reporting.md` §2); Metabase dev service started;
  settings and "Don't cache results" set; `configuration-check` key kept only in `METABASE_CHECK_API_KEY`.
- [ ] Phase 6: `APP_BILLING_CURRENCY=TND`; Stripe account in test mode; `STRIPE_SECRET_KEY` (`sk_test_…`) and `STRIPE_WEBHOOK_SECRET` (from `stripe listen`) set locally; Stripe CLI forwarding to `localhost:8080/api/v1/payments/stripe/webhook`.
