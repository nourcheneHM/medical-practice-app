# Codebase guide

This guide explains how the application really works, from the code on branch `phase-7-reporting` (commit `0fdee5c`).
It does not replace the API documents or the decisions log; it tells you which file does what, why, and how the files
work together.

## How to read the paths

Every file name is a link to the exact file. To keep the tables readable, the link text is shortened:

| Link text looks like | Full path starts with |
|---|---|
| `auth/service/LoginService.java` (Java, in backend sections) | `backend/src/main/java/com/cabinet/` |
| `billing/CheckoutIT.java` (Java, in §7 Testing) | `backend/src/test/java/com/cabinet/` |
| `pages/public/Login.tsx` (TypeScript) | `frontend/src/` |
| `V12__appointment.sql` | `backend/src/main/resources/db/migration/` |
| anything else | the repository root |

## Contents

1. [Project structure](#1-project-structure)
2. [Backend architecture](#2-backend-architecture)
3. [Authentication and authorization](#3-authentication-and-authorization)
4. [API](#4-api)
5. [Database](#5-database)
6. [Business features](#6-business-features)
7. [Testing](#7-testing)
8. [Frontend](#8-frontend)
9. [External integrations](#9-external-integrations)
10. [Configuration](#10-configuration)
11. [Execution flows, step by step](#11-execution-flows-step-by-step)
12. [Implemented, incomplete, deferred, unavailable](#12-implemented-incomplete-deferred-unavailable)
13. [Where do I look when…](#13-where-do-i-look-when)
14. [Architecture summary](#14-architecture-summary)
15. [Recommended reading order](#15-recommended-reading-order)
16. [Small glossary](#16-small-glossary)

> **The most important fact before you start.** The backend is complete through Phase 7 and tested. The frontend
> runs today in *mock mode*: it talks to a fake backend inside the browser. Its *live* client was written for a different,
> proposed API, so **the frontend and this backend are not connected yet**. Details: [§8.6](#86-mock-mode-versus-live-mode)
> and [docs/integration/frontend-backend-gap-analysis.md](integration/frontend-backend-gap-analysis.md).

---

## 1. Project structure

| Folder / file | Purpose |
|---|---|
| `backend/` | The Spring Boot application (Java 25, Spring Boot 4.1.1). |
| `backend/src/main/java/com/cabinet/` | Application code, one package per business area. |
| `backend/src/main/resources/` | Configuration (`application*.yml`) and database migrations (`db/migration/`). |
| `backend/src/test/java/com/cabinet/` | Automated tests, in packages that mirror the main code, plus `support/`. |
| `backend/config/` | Template of the local settings. Your real `application-local.yml` goes here and is git-ignored. |
| `backend/docker/postgres/init/` | Shell scripts run once by PostgreSQL on an empty data volume: they create the database roles. |
| `backend/docker/postgres/reporting/` | Operator scripts that give or remove a person's reporting access. |
| `backend/docker/demo/` | Synthetic demonstration data for the dashboards (development database only). |
| `backend/docs/` | Backend documents: API by phase, security, decisions, reporting, approved plans (`project-reference/`). |
| `docs/` | Team documents: setup guide, frontend–backend integration handoffs, this guide. |
| `frontend/` | React 19 + TypeScript + Vite application. |
| `frontend/src/` | Frontend code (see [§8](#8-frontend)). |
| [mvnw](../mvnw), [mvnw.cmd](../mvnw.cmd), `.mvn/` | Maven wrapper: runs the right Maven version without installing it. |

Folders that exist only on your machine and are never committed: `backend/target/` (build output), `backend/storage/`
(encrypted documents), `backend/secrets/`, `backend/backups/`, `backend/.env`.

### Package map of the backend

Each package owns a feature. Arrows mean "calls or reads".

```
                    common (security, crypto, errors, validation, mail, config)
                         ▲ used by everybody
user ◄── auth ──(event)──► patient ◄── doctor
  ▲                          ▲   ▲
  │                          │   └── scheduling ──► notification ──► settings, common.mail
  │                          │          ▲
  └── doctor                 └─ medical ┘ ──► audit
                             billing ──► patient (own patient), appointment rows, settings rows, audit, Stripe
                             reporting ──► database views, audit
```

Most packages share the same inner layout:

| Sub-package | Contains |
|---|---|
| `api` | Controllers (HTTP endpoints) and DTOs (request/response records) |
| `service` | Business rules and transactions |
| `domain` | Entities (database rows as objects), repositories, enums |

---

## 2. Backend architecture

### 2.1 The layers

```
HTTP request
  → Spring Security filters     who are you? (JWT → account in database)
  → Controller  (…/api)         parse JSON, validate the format, check the role, choose the status code
  → Service     (…/service)     business rules, ownership checks, transaction, audit
  → Repository / JdbcTemplate   SQL
  → PostgreSQL                  constraints and triggers: the last line of defence
  ← View record                 only the fields this role may see
  ← GlobalExceptionHandler      (if something failed) problem+json with a stable code
```

| Component | What it is here | Example |
|---|---|---|
| Controller | Thin class with `@RestController`. No business rule. Role check with `@PreAuthorize`. | [scheduling/api/AppointmentController.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentController.java) |
| Service | `@Service`. Rules, ownership, transactions (`@Transactional` or `TransactionTemplate`). | [scheduling/service/AppointmentService.java](../backend/src/main/java/com/cabinet/scheduling/service/AppointmentService.java) |
| DTO | Java `record`. Request records carry validation annotations; response records are called *views*. | [auth/api/AuthDtos.java](../backend/src/main/java/com/cabinet/auth/api/AuthDtos.java), [patient/api/PatientViews.java](../backend/src/main/java/com/cabinet/patient/api/PatientViews.java) |
| Entity | JPA class mapped to a table. State changes go through named methods, not public setters. | [user/domain/UserAccount.java](../backend/src/main/java/com/cabinet/user/domain/UserAccount.java) |
| Repository | Spring Data interface; Spring writes the implementation. | [patient/domain/PatientRepository.java](../backend/src/main/java/com/cabinet/patient/domain/PatientRepository.java) |
| SQL store | Billing and reporting use SQL through `JdbcTemplate` instead of entities, because locking order and exact statements matter. | [billing/service/BillingStore.java](../backend/src/main/java/com/cabinet/billing/service/BillingStore.java) |
| Mapper | There is no mapping library. Mapping is a static `of(...)` on a view, or one component per feature. | [medical/service/MedicalMapper.java](../backend/src/main/java/com/cabinet/medical/service/MedicalMapper.java), [scheduling/api/AppointmentViews.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentViews.java), [billing/service/BillingViews.java](../backend/src/main/java/com/cabinet/billing/service/BillingViews.java) |
| Configuration | `@Configuration` classes and `@ConfigurationProperties` records. | [common/config/AppProperties.java](../backend/src/main/java/com/cabinet/common/config/AppProperties.java) |
| Validator | Custom Bean Validation annotations plus plain rule classes. | [common/validation/StrongPassword.java](../backend/src/main/java/com/cabinet/common/validation/StrongPassword.java), [common/validation/PasswordPolicy.java](../backend/src/main/java/com/cabinet/common/validation/PasswordPolicy.java) |

**Dependency injection.** Beans use `@Autowired` on fields. Values computed once from configuration are prepared in a
`@PostConstruct init()` method (for example [auth/service/LoginService.java](../backend/src/main/java/com/cabinet/auth/service/LoginService.java)).

**Entities refer to each other by id**, not by object: `Appointment` has `UUID doctorId`, not `Doctor doctor`. The only
JPA relation is a read-only lazy `@OneToOne` from [doctor/domain/Doctor.java](../backend/src/main/java/com/cabinet/doctor/domain/Doctor.java) to its user account. Consequence: loading one
row never silently loads a graph of others; the service asks explicitly for what it needs.

**Events** decouple modules:

| Event | Published by | Handled by | When |
|---|---|---|---|
| [auth/service/AccountEmailEvent.java](../backend/src/main/java/com/cabinet/auth/service/AccountEmailEvent.java) | registration, resend, reset, staff creation | [auth/service/AccountEmailListener.java](../backend/src/main/java/com/cabinet/auth/service/AccountEmailListener.java) | after commit, on another thread |
| [auth/service/EmailVerifiedEvent.java](../backend/src/main/java/com/cabinet/auth/service/EmailVerifiedEvent.java) | e-mail verification, password reset | [patient/service/PatientLinkingListener.java](../backend/src/main/java/com/cabinet/patient/service/PatientLinkingListener.java) | after commit, same thread |
| [user/service/UserRoleAssignedEvent.java](../backend/src/main/java/com/cabinet/user/service/UserRoleAssignedEvent.java) | staff creation, role change | [doctor/service/DoctorService.java](../backend/src/main/java/com/cabinet/doctor/service/DoctorService.java) (`onRoleAssigned`) | inside the same transaction |
| [notification/service/NotificationsEnqueuedEvent.java](../backend/src/main/java/com/cabinet/notification/service/NotificationsEnqueuedEvent.java) | any enqueue | `WakeUp` in [notification/service/NotificationScheduling.java](../backend/src/main/java/com/cabinet/notification/service/NotificationScheduling.java) | after commit, scheduler thread |

"After commit" matters: if the database transaction is cancelled, no e-mail leaves.

### 2.2 Entry point and shared code (`common`)

[CabinetApplication.java](../backend/src/main/java/com/cabinet/CabinetApplication.java) starts everything (`main`). It also scans `@ConfigurationProperties` records.

**Configuration**

| File | Responsibility | Interacts with / where to debug |
|---|---|---|
| [common/config/AppProperties.java](../backend/src/main/java/com/cabinet/common/config/AppProperties.java) | Typed, validated `app.*` settings (JWT, CORS, security, mail, tokens, consent). | If startup fails with a binding error, start here and at `application.yml`. |
| [common/config/ClockConfig.java](../backend/src/main/java/com/cabinet/common/config/ClockConfig.java) | Beans `Clock` (UTC) and `ZoneId practiceZone`. | All time logic injects `Clock`; tests replace it. |
| [common/config/AsyncConfig.java](../backend/src/main/java/com/cabinet/common/config/AsyncConfig.java) | Enables `@Async` (account e-mails). | `AccountEmailListener`. |
| [common/config/SchedulingConfig.java](../backend/src/main/java/com/cabinet/common/config/SchedulingConfig.java) | Enables `@Scheduled`. | Notification poller, checkout sweep. |
| [common/config/OpenApiConfig.java](../backend/src/main/java/com/cabinet/common/config/OpenApiConfig.java) | Title, description and Bearer scheme of Swagger. | [§4.1](#41-swagger--openapi). |

**Security** — explained in [§3](#3-authentication-and-authorization).

**Errors**

| File | Responsibility |
|---|---|
| [common/exception/ApiException.java](../backend/src/main/java/com/cabinet/common/exception/ApiException.java) | The exception services throw on purpose: status, `ErrorCode`, message, optional properties and headers. Helpers `notFound`, `conflict`, `fieldError`. |
| [common/exception/ErrorCode.java](../backend/src/main/java/com/cabinet/common/exception/ErrorCode.java) | All stable codes the frontend may test. Add a code here first. |
| [common/exception/GlobalExceptionHandler.java](../backend/src/main/java/com/cabinet/common/exception/GlobalExceptionHandler.java) | Turns every exception into problem+json. `CONSTRAINT_CODES` maps a database constraint name to an error code. |
| [common/exception/ConstraintNames.java](../backend/src/main/java/com/cabinet/common/exception/ConstraintNames.java) | Finds the violated constraint name inside a database exception. |
| [common/persistence/DeadlockRetry.java](../backend/src/main/java/com/cabinet/common/persistence/DeadlockRetry.java) | Runs an action again once when PostgreSQL reports a deadlock (SQLState `40P01`). Used by `AppointmentController`. |

**Validation** (annotation → rule)

| Annotation | Rule class | Rule |
|---|---|---|
| [common/validation/StrongPassword.java](../backend/src/main/java/com/cabinet/common/validation/StrongPassword.java) | [common/validation/PasswordPolicy.java](../backend/src/main/java/com/cabinet/common/validation/PasswordPolicy.java) | 10–128 characters, one letter, one digit |
| [common/validation/E164Phone.java](../backend/src/main/java/com/cabinet/common/validation/E164Phone.java) | [common/validation/PhoneNumbers.java](../backend/src/main/java/com/cabinet/common/validation/PhoneNumbers.java) | `+` and up to 15 digits, possible number for its country |
| [common/validation/PersonName.java](../backend/src/main/java/com/cabinet/common/validation/PersonName.java) | [common/validation/PersonNames.java](../backend/src/main/java/com/cabinet/common/validation/PersonNames.java) | letters, spaces, hyphens, apostrophes, periods; 1–100 |
| — | [common/validation/NameMatching.java](../backend/src/main/java/com/cabinet/common/validation/NameMatching.java) | compares names ignoring accents and case (duplicates, linking) |
| — | [common/validation/EmailMasking.java](../backend/src/main/java/com/cabinet/common/validation/EmailMasking.java) | `a***@gmail.com` for admin views |

**Encryption** — [common/crypto/FieldEncryptor.java](../backend/src/main/java/com/cabinet/common/crypto/FieldEncryptor.java), [common/crypto/Keyring.java](../backend/src/main/java/com/cabinet/common/crypto/Keyring.java), [common/crypto/EncryptionConfig.java](../backend/src/main/java/com/cabinet/common/crypto/EncryptionConfig.java),
[common/crypto/EncryptionProperties.java](../backend/src/main/java/com/cabinet/common/crypto/EncryptionProperties.java), [common/crypto/EncryptionException.java](../backend/src/main/java/com/cabinet/common/crypto/EncryptionException.java); see [§5.5](#55-encryption).

**Mail** — [common/mail/EmailSender.java](../backend/src/main/java/com/cabinet/common/mail/EmailSender.java) (interface), [common/mail/SmtpEmailSender.java](../backend/src/main/java/com/cabinet/common/mail/SmtpEmailSender.java) (real SMTP),
[common/mail/EmailMessage.java](../backend/src/main/java/com/cabinet/common/mail/EmailMessage.java) (to, subject, body).

### 2.3 Small modules

| Module | Files | What it does |
|---|---|---|
| `settings` | [settings/api/SettingsController.java](../backend/src/main/java/com/cabinet/settings/api/SettingsController.java), [settings/api/SettingsDto.java](../backend/src/main/java/com/cabinet/settings/api/SettingsDto.java), [settings/service/SettingsService.java](../backend/src/main/java/com/cabinet/settings/service/SettingsService.java), [settings/domain/SystemSetting.java](../backend/src/main/java/com/cabinet/settings/domain/SystemSetting.java), [settings/domain/SystemSettingRepository.java](../backend/src/main/java/com/cabinet/settings/domain/SystemSettingRepository.java) | Practice name, address, phone, tax id, invoice footer. ADMIN only. Read by e-mails and copied into invoices when issued. |
| `consent` | [consent/service/ConsentService.java](../backend/src/main/java/com/cabinet/consent/service/ConsentService.java), [consent/domain/Consent.java](../backend/src/main/java/com/cabinet/consent/domain/Consent.java), [consent/domain/ConsentType.java](../backend/src/main/java/com/cabinet/consent/domain/ConsentType.java), [consent/domain/ConsentRepository.java](../backend/src/main/java/com/cabinet/consent/domain/ConsentRepository.java) | Insert-only proof of consent with policy version. Called by registration and by patient creation. It has no HTTP endpoint. |
| `audit` | [audit/AuditService.java](../backend/src/main/java/com/cabinet/audit/AuditService.java), [audit/AuditQueryService.java](../backend/src/main/java/com/cabinet/audit/AuditQueryService.java), [audit/AuditController.java](../backend/src/main/java/com/cabinet/audit/AuditController.java), [audit/AuditAction.java](../backend/src/main/java/com/cabinet/audit/AuditAction.java) | Writes and reads the audit log; see [§5.6](#56-audit-logging). |

---

## 3. Authentication and authorization

### 3.1 The idea in plain words

The server keeps no session. After login the client holds a **JWT**: a signed text that says "I am user X". The server can
check that it signed it, but the client cannot change it. On **every** request the backend also re-reads the account from
the database, so a disabled account or a changed role takes effect immediately, whatever the token says.

### 3.2 Files

| File | Responsibility and key members | Debug here when… |
|---|---|---|
| [common/security/SecurityConfig.java](../backend/src/main/java/com/cabinet/common/security/SecurityConfig.java) | The filter chain: stateless, CSRF off, CORS, list of public URLs, everything else authenticated, `@EnableMethodSecurity`. | a URL returns 401 unexpectedly, or CORS fails |
| [common/security/JwtConfig.java](../backend/src/main/java/com/cabinet/common/security/JwtConfig.java) | Builds the JWT encoder and decoder (HS256, secret at least 32 bytes, issuer check). | tokens are all rejected |
| [common/security/JwtTokenService.java](../backend/src/main/java/com/cabinet/common/security/JwtTokenService.java) | `issue(userId, role, tokenVersion)` creates the token. Claims: `iss`, `sub` (user id), `iat`, `exp`, `role` (information only), `tv`. | token content or lifetime |
| [common/security/AccountJwtAuthenticationConverter.java](../backend/src/main/java/com/cabinet/common/security/AccountJwtAuthenticationConverter.java) | Valid token → loads account → checks enabled and `tv == token_version` → principal and `ROLE_…` authority. | token valid but still 401 |
| [common/security/AccountDirectory.java](../backend/src/main/java/com/cabinet/common/security/AccountDirectory.java), [common/security/AccountSnapshot.java](../backend/src/main/java/com/cabinet/common/security/AccountSnapshot.java) | Interface used by the converter, so `common` does not depend on `user`. | — |
| [user/service/UserAccountDirectory.java](../backend/src/main/java/com/cabinet/user/service/UserAccountDirectory.java) | Implementation reading the `users` table, no cache. | — |
| [common/security/AuthenticatedUser.java](../backend/src/main/java/com/cabinet/common/security/AuthenticatedUser.java), [common/security/CurrentUser.java](../backend/src/main/java/com/cabinet/common/security/CurrentUser.java) | Who is calling: `CurrentUser.require()` gives id and role anywhere in a service. | — |
| [common/security/PasswordChangeRequiredFilter.java](../backend/src/main/java/com/cabinet/common/security/PasswordChangeRequiredFilter.java) | Blocks everything except `GET /users/me` and `PUT /users/me/password` while the password must be changed. | 403 `PASSWORD_CHANGE_REQUIRED` |
| [common/security/ProblemDetailsSecurityHandlers.java](../backend/src/main/java/com/cabinet/common/security/ProblemDetailsSecurityHandlers.java) | 401/403 responses in problem+json when refused inside the filters. | shape of a 401/403 |
| [common/security/PasswordEncoders.java](../backend/src/main/java/com/cabinet/common/security/PasswordEncoders.java) | Argon2id encoder (16-byte salt, 32-byte hash, 19456 KiB memory, 2 iterations, 1 lane). | — |
| [common/security/Role.java](../backend/src/main/java/com/cabinet/common/security/Role.java) | `PATIENT`, `DOCTOR`, `SECRETARY`, `ADMIN`. | — |
| [auth/api/AuthController.java](../backend/src/main/java/com/cabinet/auth/api/AuthController.java), [auth/api/AuthDtos.java](../backend/src/main/java/com/cabinet/auth/api/AuthDtos.java) | `/api/v1/auth/*` endpoints and their bodies. | request format |
| [auth/service/RegistrationService.java](../backend/src/main/java/com/cabinet/auth/service/RegistrationService.java) | Patient registration. | no account or no e-mail after registering |
| [auth/service/EmailVerificationService.java](../backend/src/main/java/com/cabinet/auth/service/EmailVerificationService.java) | `verify`, `resend`. | link problems |
| [auth/service/VerificationTokenService.java](../backend/src/main/java/com/cabinet/auth/service/VerificationTokenService.java), [auth/service/TokenCodec.java](../backend/src/main/java/com/cabinet/auth/service/TokenCodec.java) | One-time links: random 256-bit token; only its SHA-256 hash is stored; `redeem` works once. | 400 `INVALID_TOKEN` |
| [auth/domain/VerificationToken.java](../backend/src/main/java/com/cabinet/auth/domain/VerificationToken.java), [auth/domain/VerificationTokenRepository.java](../backend/src/main/java/com/cabinet/auth/domain/VerificationTokenRepository.java), [auth/domain/TokenType.java](../backend/src/main/java/com/cabinet/auth/domain/TokenType.java) | Table `verification_token`; `consume` is an update that succeeds for exactly one caller. | — |
| [auth/service/LoginService.java](../backend/src/main/java/com/cabinet/auth/service/LoginService.java) | Password check and lockout. | 401 / 403 at login |
| [auth/service/PasswordResetService.java](../backend/src/main/java/com/cabinet/auth/service/PasswordResetService.java) | Forgot and reset; also used for staff setup links. | — |
| [auth/service/PhoneVerificationService.java](../backend/src/main/java/com/cabinet/auth/service/PhoneVerificationService.java) | Firebase phone proof. | 400/409/503 on phone verification |
| [auth/phone/PhoneVerificationProvider.java](../backend/src/main/java/com/cabinet/auth/phone/PhoneVerificationProvider.java), [auth/phone/FirebasePhoneVerificationProvider.java](../backend/src/main/java/com/cabinet/auth/phone/FirebasePhoneVerificationProvider.java), [auth/phone/PhoneVerificationConfig.java](../backend/src/main/java/com/cabinet/auth/phone/PhoneVerificationConfig.java), [auth/phone/FirebaseProperties.java](../backend/src/main/java/com/cabinet/auth/phone/FirebaseProperties.java), [auth/phone/PhoneTokenClaims.java](../backend/src/main/java/com/cabinet/auth/phone/PhoneTokenClaims.java), [auth/phone/PhoneVerificationException.java](../backend/src/main/java/com/cabinet/auth/phone/PhoneVerificationException.java) | Interface, real Firebase implementation, choice at startup, setting, result, failures. | see [§9.2](#92-firebase) |
| [auth/service/AccountEmailComposer.java](../backend/src/main/java/com/cabinet/auth/service/AccountEmailComposer.java), [auth/service/AccountEmailEvent.java](../backend/src/main/java/com/cabinet/auth/service/AccountEmailEvent.java), [auth/service/AccountEmailListener.java](../backend/src/main/java/com/cabinet/auth/service/AccountEmailListener.java) | Text of account e-mails, the event, the sender after commit. | e-mail not received |
| [user/domain/UserAccount.java](../backend/src/main/java/com/cabinet/user/domain/UserAccount.java), [user/domain/UserAccountRepository.java](../backend/src/main/java/com/cabinet/user/domain/UserAccountRepository.java) | Account row; the rules on password, phone, enabled and `tokenVersion` live in its methods. `registerFailedLogin` counts failures atomically. | — |
| [user/api/MeController.java](../backend/src/main/java/com/cabinet/user/api/MeController.java), [user/service/AccountService.java](../backend/src/main/java/com/cabinet/user/service/AccountService.java) | My account, edit names and phone, change password. | — |
| [user/api/AdminUserController.java](../backend/src/main/java/com/cabinet/user/api/AdminUserController.java), [user/service/UserAdminService.java](../backend/src/main/java/com/cabinet/user/service/UserAdminService.java), [user/api/UserDtos.java](../backend/src/main/java/com/cabinet/user/api/UserDtos.java), [user/api/UserResponse.java](../backend/src/main/java/com/cabinet/user/api/UserResponse.java) | Admin management of accounts. | — |
| [user/service/BootstrapAdminInitializer.java](../backend/src/main/java/com/cabinet/user/service/BootstrapAdminInitializer.java), [user/service/BootstrapAdminService.java](../backend/src/main/java/com/cabinet/user/service/BootstrapAdminService.java), [user/service/BootstrapAdminProperties.java](../backend/src/main/java/com/cabinet/user/service/BootstrapAdminProperties.java) | Create the first administrator at startup, only if no ADMIN exists. | first admin not created |

### 3.3 Registration and account verification

1. `POST /api/v1/auth/register` → `AuthController.register` → `RegistrationService.register`.
2. The password is hashed in every case, so response time does not reveal whether the e-mail exists.
3. If the e-mail is new, one transaction writes the `users` row, the `consent` row and a token hash, then publishes
   `AccountEmailEvent`. The answer is always **202**.
4. After commit, `AccountEmailListener` sends the link `<frontend>/verify-email?token=…`.
5. `POST /auth/verify-email` consumes the token and marks the e-mail verified, then `PatientLinkingListener` tries to
   attach the account to a patient file ([§6.1](#61-patients)).

Staff do not register. An admin creates the account without password; the person receives a setup link (24 h) which uses
the reset-password endpoint.

### 3.4 Login

`LoginService.login`:

| Situation | Answer |
|---|---|
| unknown e-mail, no password set, locked, wrong password | 401 `INVALID_CREDENTIALS` (identical; a dummy Argon2 check keeps the timing similar) |
| right password, e-mail not verified | 403 `EMAIL_NOT_VERIFIED` |
| right password, account disabled | 403 `ACCOUNT_DISABLED` |
| everything fine | 200 with `accessToken`, `tokenType`, `expiresAt`, `user` |

Five consecutive failures lock new logins for 15 minutes (`app.security.*`). Existing sessions are not cut.

### 3.5 JWT validation on each request

```
Authorization: Bearer <token>
 → BearerTokenAuthenticationFilter (Spring): signature, expiry, issuer
 → AccountJwtAuthenticationConverter: account exists? enabled? tv == users.token_version?
 → PasswordChangeRequiredFilter
 → @PreAuthorize("hasRole('…')") on the controller
 → ownership checks in the service
```

Sessions end early by increasing `users.token_version` (in `UserAccount`): password reset, password change, account
disabled. A role change needs no increase because the role is read from the database.

There is **no refresh token and no logout endpoint**: logout means the client forgets the token, which stays valid until
it expires (60 minutes by default) or its version changes.

### 3.6 OTP (phone verification)

The backend never sends an SMS and never sees the code. Firebase does both in the browser and gives the browser an *ID
token*. `POST /auth/phone/verify` sends that token; `PhoneVerificationService` checks it with Firebase and requires: sign-in
provider `phone`, sign-in less than 5 minutes old, a phone number in the token. The number comes from the token, never from
the request. A verified number belongs to one account only (unique index `users_verified_phone_uq`).

### 3.7 Roles and permissions

| Layer | Where | Question answered |
|---|---|---|
| URL | `SecurityConfig` | public or authenticated? |
| Role | `@PreAuthorize` on controllers | may this role use this endpoint? |
| Ownership | services | is this row yours? Usually answers **404**, so existence is not revealed |
| Fields | one view record per role | which fields may you see? |
| Database | privileges, constraints, triggers | is the change allowed at all? |

| Role | Can | Cannot |
|---|---|---|
| PATIENT | own profile, own appointments (book; cancel up to 24 h before), own finalized consultations, prescriptions, documents, access log, own invoices and online payment | reschedule; any other patient's data; clinical notes |
| DOCTOR | own agenda, patients they are authorized for, medical record | other doctors' patients; invoices |
| SECRETARY | patients (administrative), all appointments and schedules, notifications, invoices, desk payments | any medical content; price changes; payment corrections |
| ADMIN | users, settings, doctors, assignments, patient linking, audit metadata, price list, payment ledger, corrections, alerts, exports | appointments, medical content, invoice details, full patient profiles |

The single rule "may this doctor see this patient?" is [patient/service/PatientAccessService.java](../backend/src/main/java/com/cabinet/patient/service/PatientAccessService.java): the patient file is active
**and** (an active assignment, **or** an appointment PLANIFIE, CONFIRME or TERMINE with that doctor).

---

## 4. API

### 4.1 Swagger / OpenAPI

* Library springdoc, declared in [backend/pom.xml](../backend/pom.xml); metadata in [common/config/OpenApiConfig.java](../backend/src/main/java/com/cabinet/common/config/OpenApiConfig.java).
* Disabled by default and in production; enabled by [backend/src/main/resources/application-dev.yml](../backend/src/main/resources/application-dev.yml).
* With profile `dev`: `http://localhost:8080/swagger-ui/index.html` and `http://localhost:8080/v3/api-docs`.
* Descriptions come from `@Tag`, `@Operation`, `@Schema`, `@ApiResponse` on the controllers and DTOs.

### 4.2 Where endpoints are implemented

All paths start with `/api/v1`.

| Path | Controller | Roles |
|---|---|---|
| `/auth/register`, `/verify-email`, `/resend-verification`, `/login`, `/forgot-password`, `/reset-password` | [auth/api/AuthController.java](../backend/src/main/java/com/cabinet/auth/api/AuthController.java) | public |
| `/auth/phone/verify` | same | any authenticated |
| `/users/me`, `/users/me/password` | [user/api/MeController.java](../backend/src/main/java/com/cabinet/user/api/MeController.java) | any authenticated |
| `/users`, `/users/{id}`, `/users/{id}/role`, `/users/{id}/enabled` | [user/api/AdminUserController.java](../backend/src/main/java/com/cabinet/user/api/AdminUserController.java) | ADMIN |
| `/settings` | [settings/api/SettingsController.java](../backend/src/main/java/com/cabinet/settings/api/SettingsController.java) | ADMIN |
| `/audit` | [audit/AuditController.java](../backend/src/main/java/com/cabinet/audit/AuditController.java) | ADMIN |
| `/patients`, `/patients/{id}`, `/patients/{id}/active` | [patient/api/PatientController.java](../backend/src/main/java/com/cabinet/patient/api/PatientController.java) | SECRETARY; reading one also DOCTOR, PATIENT |
| `/patients/me` | [patient/api/PatientMeController.java](../backend/src/main/java/com/cabinet/patient/api/PatientMeController.java) | PATIENT |
| `/admin/patients`, `/patient-links…` | [patient/api/AdminPatientController.java](../backend/src/main/java/com/cabinet/patient/api/AdminPatientController.java) | ADMIN |
| `/doctors`, `/doctors/{id}` | [doctor/api/DoctorController.java](../backend/src/main/java/com/cabinet/doctor/api/DoctorController.java) | read: authenticated; write: ADMIN |
| `/doctors/me`, `/doctors/me/patients` | same | DOCTOR |
| `/assignments` | [doctor/api/AssignmentController.java](../backend/src/main/java/com/cabinet/doctor/api/AssignmentController.java) | ADMIN |
| `/doctors/{doctor}/working-hours`, `/unavailabilities`, `/unavailabilities/preview` | [scheduling/api/AvailabilityController.java](../backend/src/main/java/com/cabinet/scheduling/api/AvailabilityController.java) | DOCTOR, SECRETARY |
| `/doctors/{doctor}/slots` | same | PATIENT, DOCTOR, SECRETARY |
| `/appointments`, `/{id}` | [scheduling/api/AppointmentController.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentController.java) | PATIENT, DOCTOR, SECRETARY |
| `/appointments/{id}/status` | same | same (patients: cancel only) |
| `/appointments/{id}/reschedule`, `/history` | same | DOCTOR, SECRETARY |
| `/patients/{id}/medical-record`, `/history-entries`, `/consultations`, `/prescriptions`, `/documents` and their items | [medical/api/MedicalDoctorController.java](../backend/src/main/java/com/cabinet/medical/api/MedicalDoctorController.java) | DOCTOR |
| `/patients/me/medical-record`, `/consultations`, `/documents`, `/access-log`… | [medical/api/MedicalPatientController.java](../backend/src/main/java/com/cabinet/medical/api/MedicalPatientController.java) | PATIENT |
| `/appointments/{id}/notifications` | [notification/api/NotificationController.java](../backend/src/main/java/com/cabinet/notification/api/NotificationController.java) | SECRETARY, DOCTOR |
| `/notifications`, `/notifications/{id}/resend` | same | SECRETARY |
| `/invoices…`, `/payments/{id}/receipt` | [billing/api/InvoiceController.java](../backend/src/main/java/com/cabinet/billing/api/InvoiceController.java) | SECRETARY |
| `/patients/me/invoices…`, `/patients/me/payments/{id}/receipt` | [billing/api/PatientInvoiceController.java](../backend/src/main/java/com/cabinet/billing/api/PatientInvoiceController.java) | PATIENT |
| `/billing/…`, `/payments/{id}/corrections` | [billing/api/BillingAdminController.java](../backend/src/main/java/com/cabinet/billing/api/BillingAdminController.java) | ADMIN; reading items, alerts and the export also SECRETARY |
| `/payments/stripe/webhook` | [billing/api/StripeWebhookController.java](../backend/src/main/java/com/cabinet/billing/api/StripeWebhookController.java) | Stripe signature |
| `/reporting/datasets`, `/reporting/export` | [reporting/ReportingController.java](../backend/src/main/java/com/cabinet/reporting/ReportingController.java) | ADMIN |

Full contracts: [backend/docs/api-phase1.md](../backend/docs/api-phase1.md) to [backend/docs/api-phase7.md](../backend/docs/api-phase7.md); general rules:
[backend/docs/api-conventions.md](../backend/docs/api-conventions.md).

### 4.3 Requests and responses

* JSON bodies; documents use `multipart/form-data`.
* Instants travel with an offset (`2026-11-25T09:00:00+01:00`) and come back in UTC. Working hours are local times.
* Billing amounts are **text** (`"120.000"`), never JSON floating-point numbers.
* Long lists are paged (`content, page, size, totalElements, totalPages`); some lists are plain arrays. The two audit
  pages have no `totalPages`.
* 201 + `Location` on creation, 204 without body, 202 for "maybe an e-mail was sent".
* Errors always look like this:

```json
{ "title": "Conflict", "status": 409, "detail": "This time is not an available slot…",
  "code": "SLOT_UNAVAILABLE", "errors": [ { "field": "to", "message": "must be after from" } ] }
```

`errors` appears only for field errors. Some codes add properties (`cancellableUntil`, `conflictingAppointments`,
`duplicateFileNumbers`).

### 4.4 Where validation happens

| Step | Where | Failure |
|---|---|---|
| JSON readable, types correct | Spring | 400 `MALFORMED_REQUEST` |
| Format (`@NotNull`, `@Size`, `@StrongPassword`…) | DTO records, with `@Valid` in the controller | 400 `VALIDATION_FAILED` |
| Query parameters (`@Min`, `@Max`) | controller method | 400 `VALIDATION_FAILED` |
| Cross-field and business rules | services (`ApiException.fieldError`, `conflict`) | 400 / 409 |
| Races and integrity | database constraints → `GlobalExceptionHandler` | 409 with a specific code |

---

## 5. Database

### 5.1 Who connects

| PostgreSQL role | Used by | Rights |
|---|---|---|
| `cabinet_owner` | Flyway only | creates and changes tables |
| `cabinet_app` | the running backend | reads and writes rows; cannot create tables; some tables have UPDATE/DELETE removed |
| `metabase_ro` | the admin Metabase connection | SELECT on the `reporting` views only |
| `reporting_doctor`, `reporting_secretary` | groups without login | SELECT on their own view schema |
| `mb_doc_…`, `mb_sec_…` | one per provisioned person | member of one group above |

Created by [backend/docker/postgres/init/01-roles.sh](../backend/docker/postgres/init/01-roles.sh) and [backend/docker/postgres/init/02-reporting-roles.sh](../backend/docker/postgres/init/02-reporting-roles.sh) on the
first start of an empty volume.

### 5.2 Tables and relationships

```
users ─1:1─ doctor ─1:n─ doctor_working_hours, doctor_unavailability
  │           │
  │           ├─ doctor_patient_assignment ─ patient
  │           └─ appointment ─ patient          appointment ─1:n─ appointment_change, notification
  ├─0..1:1─ patient (patient.user_id, may be empty: a file can exist without an account)
  ├─1:n─ verification_token, consent, patient_link_request
patient ─1:n─ medical_history_entry ─1:n─ medical_history_revision
        ─1:n─ consultation ─1:n─ consultation_revision, consultation_addendum, prescription
        ─1:n─ medical_document (row) + one encrypted file on disk
appointment ─0..1─ invoice (not counting cancelled ones) ─1:n─ invoice_line, invoice_event, payment,
                                                               stripe_checkout_session, billing_alert
payment ─0..1─ payment_correction        billing_item ─ referenced by invoice_line
audit_log, system_setting, stripe_webhook_event, billing_export_log, reporting_export_log
```

`users` is the **login**; `patient` is the **medical-practice file**. They are separate on purpose: a secretary can
create a file for someone without an account, and the two phone numbers are independent.

### 5.3 Entities and repositories

| Table | Entity | Repository |
|---|---|---|
| `users` | [user/domain/UserAccount.java](../backend/src/main/java/com/cabinet/user/domain/UserAccount.java) | [user/domain/UserAccountRepository.java](../backend/src/main/java/com/cabinet/user/domain/UserAccountRepository.java) |
| `verification_token` | [auth/domain/VerificationToken.java](../backend/src/main/java/com/cabinet/auth/domain/VerificationToken.java) | [auth/domain/VerificationTokenRepository.java](../backend/src/main/java/com/cabinet/auth/domain/VerificationTokenRepository.java) |
| `consent` | [consent/domain/Consent.java](../backend/src/main/java/com/cabinet/consent/domain/Consent.java) | [consent/domain/ConsentRepository.java](../backend/src/main/java/com/cabinet/consent/domain/ConsentRepository.java) |
| `system_setting` | [settings/domain/SystemSetting.java](../backend/src/main/java/com/cabinet/settings/domain/SystemSetting.java) | [settings/domain/SystemSettingRepository.java](../backend/src/main/java/com/cabinet/settings/domain/SystemSettingRepository.java) |
| `patient` | [patient/domain/Patient.java](../backend/src/main/java/com/cabinet/patient/domain/Patient.java) | [patient/domain/PatientRepository.java](../backend/src/main/java/com/cabinet/patient/domain/PatientRepository.java) |
| `patient_link_request` | [patient/domain/PatientLinkRequest.java](../backend/src/main/java/com/cabinet/patient/domain/PatientLinkRequest.java) | [patient/domain/PatientLinkRequestRepository.java](../backend/src/main/java/com/cabinet/patient/domain/PatientLinkRequestRepository.java) |
| `doctor` | [doctor/domain/Doctor.java](../backend/src/main/java/com/cabinet/doctor/domain/Doctor.java) | [doctor/domain/DoctorRepository.java](../backend/src/main/java/com/cabinet/doctor/domain/DoctorRepository.java) |
| `doctor_patient_assignment` | [doctor/domain/DoctorPatientAssignment.java](../backend/src/main/java/com/cabinet/doctor/domain/DoctorPatientAssignment.java) | [doctor/domain/DoctorPatientAssignmentRepository.java](../backend/src/main/java/com/cabinet/doctor/domain/DoctorPatientAssignmentRepository.java) |
| `doctor_working_hours` | [scheduling/domain/WorkingHours.java](../backend/src/main/java/com/cabinet/scheduling/domain/WorkingHours.java) | [scheduling/domain/WorkingHoursRepository.java](../backend/src/main/java/com/cabinet/scheduling/domain/WorkingHoursRepository.java) |
| `doctor_unavailability` | [scheduling/domain/Unavailability.java](../backend/src/main/java/com/cabinet/scheduling/domain/Unavailability.java) | [scheduling/domain/UnavailabilityRepository.java](../backend/src/main/java/com/cabinet/scheduling/domain/UnavailabilityRepository.java) |
| `appointment` | [scheduling/domain/Appointment.java](../backend/src/main/java/com/cabinet/scheduling/domain/Appointment.java) | [scheduling/domain/AppointmentRepository.java](../backend/src/main/java/com/cabinet/scheduling/domain/AppointmentRepository.java) |
| `appointment_change` | [scheduling/domain/AppointmentChange.java](../backend/src/main/java/com/cabinet/scheduling/domain/AppointmentChange.java) | [scheduling/domain/AppointmentChangeRepository.java](../backend/src/main/java/com/cabinet/scheduling/domain/AppointmentChangeRepository.java) |
| `medical_history_entry` | [medical/domain/MedicalHistoryEntry.java](../backend/src/main/java/com/cabinet/medical/domain/MedicalHistoryEntry.java) | [medical/domain/HistoryEntryRepository.java](../backend/src/main/java/com/cabinet/medical/domain/HistoryEntryRepository.java) |
| `medical_history_revision` | [medical/domain/MedicalHistoryRevision.java](../backend/src/main/java/com/cabinet/medical/domain/MedicalHistoryRevision.java) | [medical/domain/HistoryRevisionRepository.java](../backend/src/main/java/com/cabinet/medical/domain/HistoryRevisionRepository.java) |
| `consultation` | [medical/domain/Consultation.java](../backend/src/main/java/com/cabinet/medical/domain/Consultation.java) | [medical/domain/ConsultationRepository.java](../backend/src/main/java/com/cabinet/medical/domain/ConsultationRepository.java) |
| `consultation_revision` | [medical/domain/ConsultationRevision.java](../backend/src/main/java/com/cabinet/medical/domain/ConsultationRevision.java) | [medical/domain/ConsultationRevisionRepository.java](../backend/src/main/java/com/cabinet/medical/domain/ConsultationRevisionRepository.java) |
| `consultation_addendum` | [medical/domain/ConsultationAddendum.java](../backend/src/main/java/com/cabinet/medical/domain/ConsultationAddendum.java) | [medical/domain/AddendumRepository.java](../backend/src/main/java/com/cabinet/medical/domain/AddendumRepository.java) |
| `prescription` | [medical/domain/Prescription.java](../backend/src/main/java/com/cabinet/medical/domain/Prescription.java) | [medical/domain/PrescriptionRepository.java](../backend/src/main/java/com/cabinet/medical/domain/PrescriptionRepository.java) |
| `medical_document` | [medical/domain/MedicalDocument.java](../backend/src/main/java/com/cabinet/medical/domain/MedicalDocument.java) | [medical/domain/DocumentRepository.java](../backend/src/main/java/com/cabinet/medical/domain/DocumentRepository.java) |
| `notification` | [notification/domain/Notification.java](../backend/src/main/java/com/cabinet/notification/domain/Notification.java) | [notification/domain/NotificationRepository.java](../backend/src/main/java/com/cabinet/notification/domain/NotificationRepository.java) |
| all billing tables | no entity: records in [billing/domain/BillingRows.java](../backend/src/main/java/com/cabinet/billing/domain/BillingRows.java) | SQL, mainly [billing/service/BillingStore.java](../backend/src/main/java/com/cabinet/billing/service/BillingStore.java) |
| `audit_log` | no entity | SQL in [audit/AuditService.java](../backend/src/main/java/com/cabinet/audit/AuditService.java) and [audit/AuditQueryService.java](../backend/src/main/java/com/cabinet/audit/AuditQueryService.java) |

Two words to know: methods named `findByIdForUpdate` take a **row lock** (others wait); entities with `@Version`
(appointment, consultation, prescription, document, history entry) use **optimistic locking** (a stale write gets 409).

### 5.4 Flyway migrations

Flyway runs missing files in order at startup, as `cabinet_owner`. Hibernate only *checks* the schema
(`ddl-auto: validate`). **Never edit an applied migration; add a new one.**

| Migration | Creates |
|---|---|
| [V1__create_users.sql](../backend/src/main/resources/db/migration/V1__create_users.sql), [V2__users_phase1.sql](../backend/src/main/resources/db/migration/V2__users_phase1.sql) | `users`, then names, phone, lockout, `token_version` |
| [V3__verification_token.sql](../backend/src/main/resources/db/migration/V3__verification_token.sql) | one-time links |
| [V4__consent.sql](../backend/src/main/resources/db/migration/V4__consent.sql) | `consent`, insert-only |
| [V5__audit_log.sql](../backend/src/main/resources/db/migration/V5__audit_log.sql), [V18__audit_log_patient.sql](../backend/src/main/resources/db/migration/V18__audit_log_patient.sql) | `audit_log` with append-only triggers; then the patient concerned |
| [V6__system_setting.sql](../backend/src/main/resources/db/migration/V6__system_setting.sql) | practice settings |
| [V7__patient.sql](../backend/src/main/resources/db/migration/V7__patient.sql) | `patient`, file-number sequence and triggers |
| [V8__doctor.sql](../backend/src/main/resources/db/migration/V8__doctor.sql) | `doctor` |
| [V9__doctor_patient_assignment.sql](../backend/src/main/resources/db/migration/V9__doctor_patient_assignment.sql) | assignments, one active per pair |
| [V10__patient_link_request.sql](../backend/src/main/resources/db/migration/V10__patient_link_request.sql) | manual-linking queue |
| [V11__doctor_availability.sql](../backend/src/main/resources/db/migration/V11__doctor_availability.sql) | working hours, unavailability |
| [V12__appointment.sql](../backend/src/main/resources/db/migration/V12__appointment.sql) | `appointment` with **exclusion constraints** against overlaps |
| [V13__appointment_history_and_availability_guard.sql](../backend/src/main/resources/db/migration/V13__appointment_history_and_availability_guard.sql) | history; triggers between appointments and unavailability |
| [V14__medical_history.sql](../backend/src/main/resources/db/migration/V14__medical_history.sql) to [V17__medical_document.sql](../backend/src/main/resources/db/migration/V17__medical_document.sql) | medical tables ([V15__consultation.sql](../backend/src/main/resources/db/migration/V15__consultation.sql) locks finalized consultations; [V16__prescription.sql](../backend/src/main/resources/db/migration/V16__prescription.sql)) |
| [V19__notification.sql](../backend/src/main/resources/db/migration/V19__notification.sql), [V20__notification_doctor.sql](../backend/src/main/resources/db/migration/V20__notification_doctor.sql) | e-mail outbox |
| [V21__billing_item.sql](../backend/src/main/resources/db/migration/V21__billing_item.sql) | price list, extra settings |
| [V22__invoice.sql](../backend/src/main/resources/db/migration/V22__invoice.sql) | invoices, lines, yearly counter, events, immutability triggers |
| [V23__payment.sql](../backend/src/main/resources/db/migration/V23__payment.sql) | payments and corrections, append-only |
| [V24__stripe.sql](../backend/src/main/resources/db/migration/V24__stripe.sql) | checkout attempts, webhook events, alerts, billing export log |
| [V25__reporting.sql](../backend/src/main/resources/db/migration/V25__reporting.sql) | reporting schemas and views |
| [V26__reporting_export_log.sql](../backend/src/main/resources/db/migration/V26__reporting_export_log.sql) | log of reporting exports |

### 5.5 Encryption

Medical texts and files are encrypted **by the application** before reaching the database or disk, so a database dump alone
shows unreadable text.

* Algorithm AES-256-GCM: encrypts *and* detects any change. A new random IV is drawn each time.
* Stored text: `v2:<keyId>:<Base64>`. The header tells which key to use.
* Format v2 also binds column and row id (`v2|keyId|column|rowId`): a value copied to another row or column no longer
  decrypts. Methods: `encryptBound`/`decryptBound` (text), `encryptBytesBound`/`decryptBytesBound` (files).
* [common/crypto/Keyring.java](../backend/src/main/java/com/cabinet/common/crypto/Keyring.java) validates the keys at startup and can hold several: the active key encrypts, old keys still
  decrypt. There is no automatic re-encryption job in the code.
* [medical/service/MedicalMapper.java](../backend/src/main/java/com/cabinet/medical/service/MedicalMapper.java) (`seal`/`open`) is the place where medical text is encrypted and decrypted;
  [medical/service/DocumentService.java](../backend/src/main/java/com/cabinet/medical/service/DocumentService.java) handles file bytes.
* [common/crypto/EncryptedStringConverter.java](../backend/src/main/java/com/cabinet/common/crypto/EncryptedStringConverter.java) and the v1 methods exist and are tested, but no entity uses them.

Encrypted: history contents, consultation reason/notes/diagnosis/summary (and revisions), addenda, prescription items,
document titles, original filenames and file contents. **Not** encrypted: identity data, appointments, invoices, statuses
and dates, because they must be searched.

### 5.6 Audit logging

[audit/AuditService.java](../backend/src/main/java/com/cabinet/audit/AuditService.java) inserts a row (who, role, action, target, patient, IP, time) in the **same transaction** as the
operation: no operation without its trace. `recordIndependently` uses a separate transaction, so a failed integrity check
is still recorded although the request fails.

Protection: `cabinet_app` lost UPDATE, DELETE and TRUNCATE on `audit_log`, and triggers block them. Limit: the database
owner or superuser can still bypass this; see [backend/docs/security.md](../backend/docs/security.md).

Reading: admins see metadata only (`GET /audit`); patients see who accessed their record (`GET /patients/me/access-log`).
Reading the log is itself logged. Audited: medical reads and changes, assignments, manual linking, sensitive billing
actions, exports, Stripe events.

---

## 6. Business features

### 6.1 Patients

| File | Responsibility | Where to modify / debug |
|---|---|---|
| [patient/api/PatientController.java](../backend/src/main/java/com/cabinet/patient/api/PatientController.java) | Secretary CRUD (no delete); doctor and patient read. | which view a role gets |
| [patient/api/PatientMeController.java](../backend/src/main/java/com/cabinet/patient/api/PatientMeController.java) | Own profile; phone and address can be edited. | — |
| [patient/api/AdminPatientController.java](../backend/src/main/java/com/cabinet/patient/api/AdminPatientController.java) | Admin minimal search and linking queue. | — |
| [patient/api/PatientRequests.java](../backend/src/main/java/com/cabinet/patient/api/PatientRequests.java), [patient/api/PatientViews.java](../backend/src/main/java/com/cabinet/patient/api/PatientViews.java) | Request records; four views: `SecretaryView`, `OwnView`, `DoctorView`, `AdminView`. | adding a field |
| [patient/service/PatientService.java](../backend/src/main/java/com/cabinet/patient/service/PatientService.java) | Create, update, archive, duplicate detection. | 409 `DUPLICATE_PATIENT` |
| [patient/service/PatientLinkingService.java](../backend/src/main/java/com/cabinet/patient/service/PatientLinkingService.java) | Account ↔ file. Links only on one exact match (e-mail, birth date, names); no candidate → new file; otherwise admin queue. | 409 `PATIENT_PROFILE_PENDING` |
| [patient/service/PatientLinkingListener.java](../backend/src/main/java/com/cabinet/patient/service/PatientLinkingListener.java) | Calls it after e-mail verification; failure never breaks verification. | — |
| [patient/service/PatientSelfService.java](../backend/src/main/java/com/cabinet/patient/service/PatientSelfService.java) | `requireOwnPatient()`: every patient feature passes here. | — |
| [patient/service/PatientAccessService.java](../backend/src/main/java/com/cabinet/patient/service/PatientAccessService.java) | Doctor access rule. | 404 for a doctor |

### 6.2 Doctors and assignments

| File | Responsibility |
|---|---|
| [doctor/api/DoctorController.java](../backend/src/main/java/com/cabinet/doctor/api/DoctorController.java) | Directory, own profile, own patients, admin settings |
| [doctor/service/DoctorService.java](../backend/src/main/java/com/cabinet/doctor/service/DoctorService.java) | Creates the doctor profile when an account becomes DOCTOR; specialty; appointment duration (admin only) |
| [doctor/api/AssignmentController.java](../backend/src/main/java/com/cabinet/doctor/api/AssignmentController.java), [doctor/service/AssignmentService.java](../backend/src/main/java/com/cabinet/doctor/service/AssignmentService.java) | Admin assigns or revokes; never deleted; audited |

### 6.3 Appointments and scheduling

| File | Responsibility | Where to modify / debug |
|---|---|---|
| [scheduling/api/AppointmentController.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentController.java) | Endpoints; wraps booking in `DeadlockRetry`. | — |
| [scheduling/api/AvailabilityController.java](../backend/src/main/java/com/cabinet/scheduling/api/AvailabilityController.java) | Working hours, unavailability, free slots. | — |
| [scheduling/api/AppointmentViews.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentViews.java) | One view per role. | fields on the calendar |
| [scheduling/service/AppointmentService.java](../backend/src/main/java/com/cabinet/scheduling/service/AppointmentService.java) | `book`, `search`, `changeStatus`, `reschedule`, `history`. | all appointment rules |
| [scheduling/service/SlotService.java](../backend/src/main/java/com/cabinet/scheduling/service/SlotService.java) | Builds the slot grid from working hours minus unavailability and busy appointments. | a slot is missing or extra |
| [scheduling/service/BookingWindow.java](../backend/src/main/java/com/cabinet/scheduling/service/BookingWindow.java) | Patients: 2 h to 90 days ahead. Staff: now to 365 days. | booking limits |
| [scheduling/service/PatientCancellationPolicy.java](../backend/src/main/java/com/cabinet/scheduling/service/PatientCancellationPolicy.java) | Patient cancellation until 24 h before, inclusive. | 409 `CANCELLATION_TOO_LATE` |
| [scheduling/service/SlotWriteLocks.java](../backend/src/main/java/com/cabinet/scheduling/service/SlotWriteLocks.java) | Advisory locks per doctor and patient: competing writers queue. | deadlocks, concurrency |
| [scheduling/service/AvailabilityService.java](../backend/src/main/java/com/cabinet/scheduling/service/AvailabilityService.java) | Schedules; refuses an unavailability over existing appointments. | 409 `UNAVAILABILITY_CONFLICT` |
| [scheduling/domain/AppointmentStatus.java](../backend/src/main/java/com/cabinet/scheduling/domain/AppointmentStatus.java) | Statuses and sets `OCCUPYING`, `GRANTING_ACCESS`, `SCHEDULED`. | — |

Status life: new → `CONFIRME` → `TERMINE` or `ABSENT` (after the start) or `ANNULE` (before). `PLANIFIE` is kept for
compatibility; no flow creates it. Terminal statuses never change.

**Why can two people never take one slot?** Three layers: `SlotService.isBookable` (friendly check), `SlotWriteLocks`
(queue), exclusion constraints in V12 (guarantee).

### 6.4 Consultations, history, prescriptions, documents

| File | Responsibility | Where to modify / debug |
|---|---|---|
| [medical/api/MedicalDoctorController.java](../backend/src/main/java/com/cabinet/medical/api/MedicalDoctorController.java), [medical/api/MedicalPatientController.java](../backend/src/main/java/com/cabinet/medical/api/MedicalPatientController.java) | Separate endpoints for doctors and patients. | — |
| [medical/api/MedicalRequests.java](../backend/src/main/java/com/cabinet/medical/api/MedicalRequests.java), [medical/api/MedicalViews.java](../backend/src/main/java/com/cabinet/medical/api/MedicalViews.java) | Requests and views. Patient views have no clinical notes. | fields |
| [medical/api/DocumentResponses.java](../backend/src/main/java/com/cabinet/medical/api/DocumentResponses.java) | Download headers. | — |
| [medical/service/MedicalAccessGuard.java](../backend/src/main/java/com/cabinet/medical/service/MedicalAccessGuard.java) | `doctorPatient`, `ownPatient`, `requireWritable`, `requireAuthor`. | 403/404 in medical |
| [medical/service/MedicalRecordService.java](../backend/src/main/java/com/cabinet/medical/service/MedicalRecordService.java) | Record summary. | — |
| [medical/service/ConsultationService.java](../backend/src/main/java/com/cabinet/medical/service/ConsultationService.java) | Draft → finalize → addenda; a revision per edit. | 409 `CONSULTATION_FINALIZED`, 403 `NOT_AUTHOR` |
| [medical/service/MedicalHistoryService.java](../backend/src/main/java/com/cabinet/medical/service/MedicalHistoryService.java) | Allergies and antecedents, with revisions. | — |
| [medical/service/PrescriptionService.java](../backend/src/main/java/com/cabinet/medical/service/PrescriptionService.java) | Issued once, never edited, can be cancelled. | — |
| [medical/service/DocumentService.java](../backend/src/main/java/com/cabinet/medical/service/DocumentService.java) | Upload, download, withdraw; encryption and integrity. | 400/413/500 on documents |
| [medical/service/DocumentTypes.java](../backend/src/main/java/com/cabinet/medical/service/DocumentTypes.java) | Detects PDF, PNG, JPEG from the first bytes. | adding a type |
| [medical/service/DocumentStorage.java](../backend/src/main/java/com/cabinet/medical/service/DocumentStorage.java), [medical/service/DocumentProperties.java](../backend/src/main/java/com/cabinet/medical/service/DocumentProperties.java) | Files `<random key>.enc`, atomic write; folder and size setting. | disk problems |
| [medical/domain/MedicalEnums.java](../backend/src/main/java/com/cabinet/medical/domain/MedicalEnums.java) | Categories and statuses. | — |

A draft consultation is visible to its author only. Finalizing makes it visible to authorized colleagues and the patient.
Completing an appointment and finalizing a consultation are independent actions.

### 6.5 Notifications

Uses the **outbox pattern**: the appointment transaction writes "an e-mail must be sent" as a row; a dispatcher sends it
afterwards. A crash cannot lose an e-mail, and a slow mail server cannot block a booking.

| File | Responsibility |
|---|---|
| [notification/service/NotificationService.java](../backend/src/main/java/com/cabinet/notification/service/NotificationService.java) | `enqueueBooked`, `enqueueCancelled`, `enqueueRescheduled` (require an open transaction), staff lists, `resend` |
| [notification/service/NotificationScheduling.java](../backend/src/main/java/com/cabinet/notification/service/NotificationScheduling.java) | `WakeUp` right after commit, `Poller` every 30 s |
| [notification/service/NotificationDispatcher.java](../backend/src/main/java/com/cabinet/notification/service/NotificationDispatcher.java) | Claims due rows (`FOR UPDATE SKIP LOCKED`), sends, records the result |
| [notification/service/AppointmentEmailComposer.java](../backend/src/main/java/com/cabinet/notification/service/AppointmentEmailComposer.java) | French texts, no medical content |
| [notification/service/NotificationProperties.java](../backend/src/main/java/com/cabinet/notification/service/NotificationProperties.java) | 3 attempts, retries after 5 and 30 min, reminder 24 h before |
| [notification/domain/Notification.java](../backend/src/main/java/com/cabinet/notification/domain/Notification.java), [notification/domain/NotificationEnums.java](../backend/src/main/java/com/cabinet/notification/domain/NotificationEnums.java) | Row, types, statuses |
| [notification/api/NotificationController.java](../backend/src/main/java/com/cabinet/notification/api/NotificationController.java), [notification/api/NotificationViews.java](../backend/src/main/java/com/cabinet/notification/api/NotificationViews.java) | Staff endpoints |

Statuses: `PENDING → SENDING → SENT`, or `FAILED`, `SKIPPED` (no recipient, changed, too late), `CANCELLED`. The recipient
address is read at send time and never stored. Account e-mails ([§3.3](#33-registration-and-account-verification)) do not
use this outbox and have no automatic retry.

### 6.6 Billing

Amounts are whole **millimes** (`long`; 1 TND = 1000 millimes), so nothing is ever rounded.

| File | Responsibility | Where to modify / debug |
|---|---|---|
| [billing/domain/Money.java](../backend/src/main/java/com/cabinet/billing/domain/Money.java) | Parse, format, TND → USD cents. | amount errors |
| [billing/domain/BillingEnums.java](../backend/src/main/java/com/cabinet/billing/domain/BillingEnums.java), [billing/domain/BillingRows.java](../backend/src/main/java/com/cabinet/billing/domain/BillingRows.java) | Statuses and row records. | — |
| [billing/api/BillingDtos.java](../backend/src/main/java/com/cabinet/billing/api/BillingDtos.java), [billing/api/BillingFiles.java](../backend/src/main/java/com/cabinet/billing/api/BillingFiles.java) | JSON records; PDF and CSV responses. | — |
| [billing/config/BillingProperties.java](../backend/src/main/java/com/cabinet/billing/config/BillingProperties.java), [billing/config/BillingWebConfig.java](../backend/src/main/java/com/cabinet/billing/config/BillingWebConfig.java) | Settings (TND only, test keys only); 503 when billing is off. | startup failure, 503 |
| [billing/service/BillingAccess.java](../backend/src/main/java/com/cabinet/billing/service/BillingAccess.java) | Role check in services. | 403 |
| [billing/service/BillingItemService.java](../backend/src/main/java/com/cabinet/billing/service/BillingItemService.java) | Price list. | — |
| [billing/service/InvoiceService.java](../backend/src/main/java/com/cabinet/billing/service/InvoiceService.java) | Draft from a TERMINE appointment, lines, `issue` (number `F-2026-000001`, snapshot of names), cancel. | 409 on invoices |
| [billing/service/InvoiceQueryService.java](../backend/src/main/java/com/cabinet/billing/service/InvoiceQueryService.java) | Lists, details, PDFs, patient views. | — |
| [billing/pdf/BillingPdfService.java](../backend/src/main/java/com/cabinet/billing/pdf/BillingPdfService.java) | Invoice and receipt PDFs (PDFBox). | layout |
| [billing/service/BillingExportService.java](../backend/src/main/java/com/cabinet/billing/service/BillingExportService.java) | Accountant CSV. | — |
| [billing/service/BillingAdminService.java](../backend/src/main/java/com/cabinet/billing/service/BillingAdminService.java) | Ledger, corrections, alerts. | — |
| [billing/service/BillingStore.java](../backend/src/main/java/com/cabinet/billing/service/BillingStore.java), [billing/service/BillingViews.java](../backend/src/main/java/com/cabinet/billing/service/BillingViews.java) | SQL with locking; rows → views. | — |

Invoice life: `DRAFT → ISSUED → PAID`, or `CANCELLED` (only if nothing was paid). Issued content is frozen by triggers.
"Partially paid" is computed from the totals, not a status.

### 6.7 Payments

* **At the desk**: [billing/service/DeskPaymentService.java](../backend/src/main/java/com/cabinet/billing/service/DeskPaymentService.java). Cash, cheque, card terminal, transfer. The header
  `Idempotency-Key` makes a double click harmless. Text that looks like a card number is refused.
* **Online**: [billing/service/CheckoutService.java](../backend/src/main/java/com/cabinet/billing/service/CheckoutService.java) opens a Stripe Checkout page; [billing/service/StripeWebhookService.java](../backend/src/main/java/com/cabinet/billing/service/StripeWebhookService.java)
  credits the invoice when Stripe confirms; [billing/service/CheckoutSweepJob.java](../backend/src/main/java/com/cabinet/billing/service/CheckoutSweepJob.java) checks forgotten attempts every 5 minutes.
* **Correction**: an admin can cancel a desk payment entered by mistake; the original row stays. No refunds.
* **Alerts**: a doubtful online payment is never credited; it raises a `billing_alert` that blocks the invoice until an
  admin resolves it.

### 6.8 Reporting

| File | Responsibility |
|---|---|
| [V25__reporting.sql](../backend/src/main/resources/db/migration/V25__reporting.sql) | All statistics are SQL **views** of aggregates: `reporting` (admin), `reporting_doctor`, `reporting_secretary`; helpers in `reporting_private` |
| [reporting/ReportingController.java](../backend/src/main/java/com/cabinet/reporting/ReportingController.java), [reporting/ReportingExportService.java](../backend/src/main/java/com/cabinet/reporting/ReportingExportService.java) | Admin CSV export, logged and audited |
| [reporting/ReportingDataset.java](../backend/src/main/java/com/cabinet/reporting/ReportingDataset.java) | The 14 allowed datasets: only these names reach SQL |
| [reporting/ReportingCsv.java](../backend/src/main/java/com/cabinet/reporting/ReportingCsv.java) | CSV format, protection against spreadsheet formulas |
| [reporting/check/MetabaseConfigCheck.java](../backend/src/main/java/com/cabinet/reporting/check/MetabaseConfigCheck.java), [reporting/check/MetabaseApi.java](../backend/src/main/java/com/cabinet/reporting/check/MetabaseApi.java), [reporting/check/Provisioning.java](../backend/src/main/java/com/cabinet/reporting/check/Provisioning.java) | Command-line verification of the Metabase configuration (C1–C10). Not part of the running web application |

Dashboards are in Metabase, not in the React application ([§9.4](#94-metabase)).

---

## 7. Testing

### 7.1 Structure

| Folder (under `backend/src/test/java/com/cabinet/`) | Content |
|---|---|
| `support/` | Base classes and test doubles (below) |
| `foundation/`, `security/` | Migrations, database rights, JWT, hashing |
| `auth/`, `user/`, `audit/`, `patient/`, `doctor/`, `scheduling/`, `medical/`, `notification/`, `billing/`, `reporting/` | Tests of the same-named module |
| `common/` | Pure unit tests (crypto, validation, deadlock retry) |

Naming decides who runs a test: `*Test` = **unit test** (Surefire, no database, fast); `*IT` = **integration test**
(Failsafe, real PostgreSQL in Docker).

### 7.2 Support classes

```
PostgresContainerSupport          starts ONE postgres:18.6 container, runs the real role scripts
 └─ IntegrationTest               whole Spring application + MockMvc + fixtures (activeUser, doctor, bearer…)
     └─ SchedulingTestSupport     working hours, bookings
         ├─ MedicalTestSupport
         ├─ NotificationTestSupport
         └─ BillingTestSupport
             └─ ReportingTestSupport
```

| File | Role |
|---|---|
| [support/PostgresContainerSupport.java](../backend/src/test/java/com/cabinet/support/PostgresContainerSupport.java) | **Testcontainers**: a throw-away database, never your development one |
| [support/IntegrationTest.java](../backend/src/test/java/com/cabinet/support/IntegrationTest.java) | Base of API tests |
| [support/TestBeans.java](../backend/src/test/java/com/cabinet/support/TestBeans.java) | Replaces real services by the doubles below |
| [support/MutableClock.java](../backend/src/test/java/com/cabinet/support/MutableClock.java) | Move or freeze time (`advance`, `freezeAt`) |
| [support/RecordingEmailSender.java](../backend/src/test/java/com/cabinet/support/RecordingEmailSender.java) | Records e-mails instead of sending |
| [support/StubPhoneVerificationProvider.java](../backend/src/test/java/com/cabinet/support/StubPhoneVerificationProvider.java) | Fake Firebase |
| [support/FakeStripe.java](../backend/src/test/java/com/cabinet/support/FakeStripe.java) | Models Stripe's rules, with injectable faults |
| [support/SchedulingTestSupport.java](../backend/src/test/java/com/cabinet/support/SchedulingTestSupport.java), [support/MedicalTestSupport.java](../backend/src/test/java/com/cabinet/support/MedicalTestSupport.java), [support/NotificationTestSupport.java](../backend/src/test/java/com/cabinet/support/NotificationTestSupport.java), [support/BillingTestSupport.java](../backend/src/test/java/com/cabinet/support/BillingTestSupport.java), [support/ReportingTestSupport.java](../backend/src/test/java/com/cabinet/support/ReportingTestSupport.java) | Fixtures per domain |
| [support/Json.java](../backend/src/test/java/com/cabinet/support/Json.java) | Small JSON helper |
| [backend/src/test/resources/application-test.yml](../backend/src/test/resources/application-test.yml) | Fake settings for tests |

### 7.3 Which test covers what

| Area | Files |
|---|---|
| Foundation | [foundation/FoundationIT.java](../backend/src/test/java/com/cabinet/foundation/FoundationIT.java), [foundation/MigrationIT.java](../backend/src/test/java/com/cabinet/foundation/MigrationIT.java), [foundation/DatabasePermissionsIT.java](../backend/src/test/java/com/cabinet/foundation/DatabasePermissionsIT.java), [foundation/UserSchemaConstraintsIT.java](../backend/src/test/java/com/cabinet/foundation/UserSchemaConstraintsIT.java) |
| JWT, hashing | [security/JwtSecurityIT.java](../backend/src/test/java/com/cabinet/security/JwtSecurityIT.java), [security/JwtTokenServiceTest.java](../backend/src/test/java/com/cabinet/security/JwtTokenServiceTest.java), [security/PasswordHashingTest.java](../backend/src/test/java/com/cabinet/security/PasswordHashingTest.java) |
| Accounts | [auth/RegistrationIT.java](../backend/src/test/java/com/cabinet/auth/RegistrationIT.java), [auth/LoginIT.java](../backend/src/test/java/com/cabinet/auth/LoginIT.java), [auth/PasswordResetIT.java](../backend/src/test/java/com/cabinet/auth/PasswordResetIT.java), [auth/PhoneVerificationIT.java](../backend/src/test/java/com/cabinet/auth/PhoneVerificationIT.java), [auth/SessionInvalidationIT.java](../backend/src/test/java/com/cabinet/auth/SessionInvalidationIT.java), [user/AdminUsersIT.java](../backend/src/test/java/com/cabinet/user/AdminUsersIT.java), [user/BootstrapAdminIT.java](../backend/src/test/java/com/cabinet/user/BootstrapAdminIT.java) |
| Account units | [auth/phone/PhoneVerificationConfigTest.java](../backend/src/test/java/com/cabinet/auth/phone/PhoneVerificationConfigTest.java), [auth/service/AccountEmailComposerTest.java](../backend/src/test/java/com/cabinet/auth/service/AccountEmailComposerTest.java), [user/service/BootstrapAdminValidationTest.java](../backend/src/test/java/com/cabinet/user/service/BootstrapAdminValidationTest.java) |
| Audit | [audit/AuditLogIT.java](../backend/src/test/java/com/cabinet/audit/AuditLogIT.java), [medical/MedicalAuditIT.java](../backend/src/test/java/com/cabinet/medical/MedicalAuditIT.java) |
| Crypto, rules | [common/crypto/FieldEncryptorTest.java](../backend/src/test/java/com/cabinet/common/crypto/FieldEncryptorTest.java), [common/crypto/FieldEncryptorV2Test.java](../backend/src/test/java/com/cabinet/common/crypto/FieldEncryptorV2Test.java), [common/crypto/KeyringTest.java](../backend/src/test/java/com/cabinet/common/crypto/KeyringTest.java), [common/validation/ValidationRulesTest.java](../backend/src/test/java/com/cabinet/common/validation/ValidationRulesTest.java), [common/validation/MatchingRulesTest.java](../backend/src/test/java/com/cabinet/common/validation/MatchingRulesTest.java), [common/persistence/DeadlockRetryTest.java](../backend/src/test/java/com/cabinet/common/persistence/DeadlockRetryTest.java) |
| Patients, doctors | [patient/PatientManagementIT.java](../backend/src/test/java/com/cabinet/patient/PatientManagementIT.java), [patient/PatientLinkingIT.java](../backend/src/test/java/com/cabinet/patient/PatientLinkingIT.java), [patient/PatientAccessIT.java](../backend/src/test/java/com/cabinet/patient/PatientAccessIT.java), [doctor/DoctorProfileIT.java](../backend/src/test/java/com/cabinet/doctor/DoctorProfileIT.java), [doctor/AssignmentIT.java](../backend/src/test/java/com/cabinet/doctor/AssignmentIT.java) |
| Scheduling | [scheduling/BookingIT.java](../backend/src/test/java/com/cabinet/scheduling/BookingIT.java), [scheduling/AppointmentLifecycleIT.java](../backend/src/test/java/com/cabinet/scheduling/AppointmentLifecycleIT.java), [scheduling/RescheduleIT.java](../backend/src/test/java/com/cabinet/scheduling/RescheduleIT.java), [scheduling/PatientCancellationIT.java](../backend/src/test/java/com/cabinet/scheduling/PatientCancellationIT.java), [scheduling/UnavailabilityIT.java](../backend/src/test/java/com/cabinet/scheduling/UnavailabilityIT.java), [scheduling/ScheduleVisibilityIT.java](../backend/src/test/java/com/cabinet/scheduling/ScheduleVisibilityIT.java), [scheduling/WorkingHoursTimeIT.java](../backend/src/test/java/com/cabinet/scheduling/WorkingHoursTimeIT.java) |
| Concurrency | [scheduling/SlotConcurrencyIT.java](../backend/src/test/java/com/cabinet/scheduling/SlotConcurrencyIT.java), [scheduling/SlotDeadlockIT.java](../backend/src/test/java/com/cabinet/scheduling/SlotDeadlockIT.java), [scheduling/service/SlotWriteLocksTest.java](../backend/src/test/java/com/cabinet/scheduling/service/SlotWriteLocksTest.java), [billing/BillingConcurrencyIT.java](../backend/src/test/java/com/cabinet/billing/BillingConcurrencyIT.java) |
| Scheduling units | [scheduling/service/PatientCancellationPolicyTest.java](../backend/src/test/java/com/cabinet/scheduling/service/PatientCancellationPolicyTest.java) |
| Medical | [medical/MedicalAccessIT.java](../backend/src/test/java/com/cabinet/medical/MedicalAccessIT.java), [medical/MedicalLifecycleIT.java](../backend/src/test/java/com/cabinet/medical/MedicalLifecycleIT.java), [medical/PatientMedicalViewIT.java](../backend/src/test/java/com/cabinet/medical/PatientMedicalViewIT.java), [medical/MedicalEncryptionIT.java](../backend/src/test/java/com/cabinet/medical/MedicalEncryptionIT.java), [medical/MedicalDocumentIT.java](../backend/src/test/java/com/cabinet/medical/MedicalDocumentIT.java), [medical/service/DocumentTypesTest.java](../backend/src/test/java/com/cabinet/medical/service/DocumentTypesTest.java) |
| Notifications | [notification/NotificationOutboxIT.java](../backend/src/test/java/com/cabinet/notification/NotificationOutboxIT.java), [notification/NotificationDispatcherIT.java](../backend/src/test/java/com/cabinet/notification/NotificationDispatcherIT.java), [notification/ReminderIT.java](../backend/src/test/java/com/cabinet/notification/ReminderIT.java), [notification/NotificationApiIT.java](../backend/src/test/java/com/cabinet/notification/NotificationApiIT.java), [notification/service/AppointmentEmailComposerTest.java](../backend/src/test/java/com/cabinet/notification/service/AppointmentEmailComposerTest.java) |
| Billing | [billing/InvoiceLifecycleIT.java](../backend/src/test/java/com/cabinet/billing/InvoiceLifecycleIT.java), [billing/DeskPaymentIT.java](../backend/src/test/java/com/cabinet/billing/DeskPaymentIT.java), [billing/CheckoutIT.java](../backend/src/test/java/com/cabinet/billing/CheckoutIT.java), [billing/StripeWebhookIT.java](../backend/src/test/java/com/cabinet/billing/StripeWebhookIT.java), [billing/PaymentAlertIT.java](../backend/src/test/java/com/cabinet/billing/PaymentAlertIT.java), [billing/BillingPermissionsIT.java](../backend/src/test/java/com/cabinet/billing/BillingPermissionsIT.java), [billing/BillingDatabaseIT.java](../backend/src/test/java/com/cabinet/billing/BillingDatabaseIT.java), [billing/BillingExportIT.java](../backend/src/test/java/com/cabinet/billing/BillingExportIT.java), [billing/BillingLoggingIT.java](../backend/src/test/java/com/cabinet/billing/BillingLoggingIT.java), [billing/BillingUnitTest.java](../backend/src/test/java/com/cabinet/billing/BillingUnitTest.java), [billing/domain/MoneyTest.java](../backend/src/test/java/com/cabinet/billing/domain/MoneyTest.java) |
| Reporting | [reporting/ReportingViewsIT.java](../backend/src/test/java/com/cabinet/reporting/ReportingViewsIT.java), [reporting/ReportingIsolationIT.java](../backend/src/test/java/com/cabinet/reporting/ReportingIsolationIT.java), [reporting/ReportingRevocationIT.java](../backend/src/test/java/com/cabinet/reporting/ReportingRevocationIT.java), [reporting/ReportingExportIT.java](../backend/src/test/java/com/cabinet/reporting/ReportingExportIT.java), [reporting/ReportingCsvTest.java](../backend/src/test/java/com/cabinet/reporting/ReportingCsvTest.java), [reporting/MetabaseIT.java](../backend/src/test/java/com/cabinet/reporting/MetabaseIT.java) |

### 7.4 Running tests

From `backend` in PowerShell. Docker must run for every command except the unit tests.

| What | Command |
|---|---|
| Unit tests only | `..\mvnw.cmd -B test` |
| Everything except Metabase | `..\mvnw.cmd -B clean verify` |
| One unit class | `..\mvnw.cmd -B test "-Dtest=MoneyTest"` |
| One integration class | `..\mvnw.cmd -B verify "-Dit.test=BookingIT"` (unit tests also run first) |
| Real Metabase test | `..\mvnw.cmd -B verify -Pmetabase-it` |
| Frontend (from `frontend`) | `npm ci`, `npm run typecheck`, `npm test`, `npm run build` |

Last recorded full run on this branch: 86 unit, 316 integration, 6 Metabase tests, all green. They were not re-run for
this guide. Frontend: 38 tests.

---

## 8. Frontend

### 8.1 Structure

```
main.tsx → App.tsx → BrowserRouter → AuthProvider → ToastProvider → AppRoutes → guard → layout → page
page → useAsync(() => api.something()) → services/api.ts → mockApi (default) or liveApi
```

| Folder | Content |
|---|---|
| `pages/` | One file per screen (some files hold several) |
| `components/` | Reusable pieces |
| `layouts/` | Page frames: patient portal and staff back-office |
| `routes/` | URLs and guards |
| `contexts/` | State shared by the whole application |
| `hooks/` | Reusable logic |
| `services/` | Everything that fetches or computes data |
| `services/mock/` | The fake backend |
| `types/` | Data types |
| `utils/`, `i18n/`, `styles/` | Formatting, texts (English), the stylesheet |
| `test/` | Tests |

### 8.2 Core files

| File | Responsibility | Where to modify / debug |
|---|---|---|
| [main.tsx](../frontend/src/main.tsx), [App.tsx](../frontend/src/App.tsx) | Start React, install router and providers. | — |
| [config.ts](../frontend/src/config.ts) | Reads `VITE_*`; `isMock`. | wrong mode or URL |
| [routes/AppRoutes.tsx](../frontend/src/routes/AppRoutes.tsx) | Every URL and the roles allowed. | adding a page |
| [routes/guards.tsx](../frontend/src/routes/guards.tsx) | `RequireRole`, `GuestOnly`. Navigation comfort only, not security. | wrong redirect |
| [contexts/AuthContext.tsx](../frontend/src/contexts/AuthContext.tsx) | `useAuth()`: user, `login`, `logout`, `hasRole`; `homeFor(role)`. | login state |
| [contexts/ToastContext.tsx](../frontend/src/contexts/ToastContext.tsx) | Short messages, `useToast()`. | — |
| [hooks/useAsync.ts](../frontend/src/hooks/useAsync.ts) | `{data, error, loading, reload}` for a request; `useDocumentTitle`. | loading behaviour |
| [services/api.ts](../frontend/src/services/api.ts) | The `Api` interface (all operations) and the choice mock/live. | **start here** to connect a feature |
| [services/live.ts](../frontend/src/services/live.ts) | HTTP calls, proposed contract. | integration |
| [services/http.ts](../frontend/src/services/http.ts) | `fetch` wrapper, `ApiError`, refresh on 401. | headers, errors |
| [services/session.ts](../frontend/src/services/session.ts) | Current session and listeners. | token storage |
| [services/phoneAuth.ts](../frontend/src/services/phoneAuth.ts) | Firebase OTP in the browser; demo code without configuration. | phone verification |
| [services/scheduling.ts](../frontend/src/services/scheduling.ts) | Slot generation and overlap check for the mock. | — |
| [services/analytics.ts](../frontend/src/services/analytics.ts) | Mock statistics. | — |
| [services/assistant.ts](../frontend/src/services/assistant.ts) | Calls to assistants (no such backend here). | — |
| [types/domain.ts](../frontend/src/types/domain.ts) | All types; differ from backend DTOs. | integration |
| [utils/format.ts](../frontend/src/utils/format.ts), [utils/invoicePrint.ts](../frontend/src/utils/invoicePrint.ts) | Dates, money; browser-made invoice PDF. | — |
| [i18n/index.ts](../frontend/src/i18n/index.ts), [i18n/en.ts](../frontend/src/i18n/en.ts) | `t(key)` and the English texts. | labels |

### 8.3 Pages

| File | Screen(s) | `api` operations used |
|---|---|---|
| [pages/public/Home.tsx](../frontend/src/pages/public/Home.tsx) | Home | `listDoctors`, `listAppointmentTypes` |
| [pages/public/Login.tsx](../frontend/src/pages/public/Login.tsx) | Login | `useAuth().login` |
| [pages/public/Register.tsx](../frontend/src/pages/public/Register.tsx) | Registration | `register` |
| [pages/public/AccountPages.tsx](../frontend/src/pages/public/AccountPages.tsx) | Verify e-mail, forgot, reset, not found | `verifyEmail`, `forgotPassword`, `resetPassword` |
| [pages/patient/PatientHome.tsx](../frontend/src/pages/patient/PatientHome.tsx) | Patient home | `myAppointments`, `myInvoices` |
| [pages/patient/BookAppointment.tsx](../frontend/src/pages/patient/BookAppointment.tsx) | Booking | `listDoctors`, `listAppointmentTypes`, `getSettings`, `book` |
| [pages/patient/MyAppointments.tsx](../frontend/src/pages/patient/MyAppointments.tsx) | My appointments | `myAppointments`, `cancelAppointment`, `rescheduleAppointment`, `getSettings` |
| [pages/patient/MyInvoices.tsx](../frontend/src/pages/patient/MyInvoices.tsx) | Invoices, demo checkout | `myInvoices`, `startOnlinePayment`, `confirmDemoPayment` |
| [pages/patient/MyHealth.tsx](../frontend/src/pages/patient/MyHealth.tsx) | Own medical information | `myPatientFile`, `getMedicalRecord`, `listConsultations`, `myDocuments` |
| [pages/patient/PrivacyAndProfile.tsx](../frontend/src/pages/patient/PrivacyAndProfile.tsx) | Consents, data requests, profile | `myConsents`, `setConsent`, `requestData`, `myRequests`, `myPatientFile`, `updatePatient` |
| [pages/staff/Dashboard.tsx](../frontend/src/pages/staff/Dashboard.tsx) | Staff home | `agenda`, `kpis`, `listInvoices`, `listNotifications`, `listRequests`, `setAppointmentStatus` |
| [pages/staff/Agenda.tsx](../frontend/src/pages/staff/Agenda.tsx) | FullCalendar agenda | `agenda`, `book`, `cancelAppointment`, `rescheduleAppointment`, `setAppointmentStatus`, `searchPatients`… |
| [pages/staff/Patients.tsx](../frontend/src/pages/staff/Patients.tsx) | Patient list | `searchPatients`, `createPatient`, `updatePatient` |
| [pages/staff/PatientDetail.tsx](../frontend/src/pages/staff/PatientDetail.tsx) | One patient, medical record | `getPatient`, `getMedicalRecord`, `updateMedicalRecord`, `listConsultations`, `addConsultation`, `listDocuments`, `uploadDocument`, `agenda`, `listInvoices` |
| [pages/staff/Availability.tsx](../frontend/src/pages/staff/Availability.tsx) | Working hours, time off | `getAvailability`, `saveAvailability`, `listTimeOff`, `addTimeOff`, `deleteTimeOff` |
| [pages/staff/Invoices.tsx](../frontend/src/pages/staff/Invoices.tsx) | Invoices | `listInvoices`, `createInvoice`, `issueInvoice`, `recordPayment`… |
| [pages/staff/Notifications.tsx](../frontend/src/pages/staff/Notifications.tsx) | E-mails | `listNotifications` |
| [pages/staff/Analytics.tsx](../frontend/src/pages/staff/Analytics.tsx) | Charts, optional Metabase frame, assistant page | `askAnalytics` (from `assistant.ts`) |
| [pages/admin/AdminPages.tsx](../frontend/src/pages/admin/AdminPages.tsx) | Users, audit log, privacy requests, settings | `listUsers`, `createUser`, `updateUser`, `unlockUser`, `auditLog`, `listRequests`, `handleRequest`, `getSettings`, `saveSettings`, reminder rules |

### 8.4 Components and layouts

| File | Role |
|---|---|
| [layouts/PortalLayout.tsx](../frontend/src/layouts/PortalLayout.tsx), [layouts/AppLayout.tsx](../frontend/src/layouts/AppLayout.tsx) | Patient/public frame; staff frame with menu by role |
| [components/ui.tsx](../frontend/src/components/ui.tsx) | Card, Modal, Loading, ErrorBox, chips, `RichText` (never injects HTML) |
| [components/SlotPicker.tsx](../frontend/src/components/SlotPicker.tsx) | Free slots (`api.getSlots`) |
| [components/PhoneVerification.tsx](../frontend/src/components/PhoneVerification.tsx) | OTP form → `phoneAuth.ts` → `api.verifyPhone` |
| [components/InvoiceDetails.tsx](../frontend/src/components/InvoiceDetails.tsx), [components/BarChart.tsx](../frontend/src/components/BarChart.tsx), [components/DemoBanner.tsx](../frontend/src/components/DemoBanner.tsx) | Invoice window, chart, demo banner |
| [components/ai/HelpAssistant.tsx](../frontend/src/components/ai/HelpAssistant.tsx), [components/ai/AnalyticsAssistant.tsx](../frontend/src/components/ai/AnalyticsAssistant.tsx) | Assistant interfaces, without backend |

### 8.5 Authentication, routing, state

* **Login state**: `AuthContext` + `session.ts`. The token is in memory; mock mode also keeps the session in
  `sessionStorage` so a reload does not log you out.
* **Routing**: react-router; `/patient/*` for patients, `/app/*` for staff.
* **State management**: no Redux. React state per page, `useAsync` for loading, two contexts for global state.

### 8.6 Mock mode versus live mode

`VITE_API_MODE` selects the implementation in [services/api.ts](../frontend/src/services/api.ts). Default: `mock`.

| File | Mock role |
|---|---|
| [services/mock/mockApi.ts](../frontend/src/services/mock/mockApi.ts) | Fake backend with its own roles and rules |
| [services/mock/db.ts](../frontend/src/services/mock/db.ts) | Data kept in `localStorage` |
| [services/mock/seed.ts](../frontend/src/services/mock/seed.ts) | Synthetic data |
| [services/mock/analyticsAssistant.ts](../frontend/src/services/mock/analyticsAssistant.ts) | Rule-based demo assistant |

Why `live` cannot work with this backend today (first blockers; 38 frontend items in the gap analysis):

| Frontend `live` | Backend |
|---|---|
| `http://localhost:8081` by default | port 8080 |
| `/api/...` | `/api/v1/...` |
| sends `X-Requested-With` and cookies | CORS allows neither |
| refresh cookie, `/auth/refresh`, `/auth/logout` | do not exist; response has `expiresAt`, not `expiresIn` |
| appointment types, consents, data requests, assistants | do not exist |

Mock rules also differ from the real ones (for example the mock lets patients reschedule and accepts 8-character
passwords). **The mock is not a specification**; backend code and API documents are. Work list for the frontend:
[docs/integration/member-2-frontend-remediation.md](integration/member-2-frontend-remediation.md).

### 8.7 Frontend tests

[test/logic.test.ts](../frontend/src/test/logic.test.ts) (formatting, slots, analytics, phones), [test/mockApi.test.ts](../frontend/src/test/mockApi.test.ts) (mock rules),
[test/components.test.tsx](../frontend/src/test/components.test.tsx) (assistant rendering), [test/setup.ts](../frontend/src/test/setup.ts). They test the mock; none calls the real backend.

---

## 9. External integrations

### 9.1 Stripe

| File | Role |
|---|---|
| [billing/stripe/StripeGateway.java](../backend/src/main/java/com/cabinet/billing/stripe/StripeGateway.java) | Interface: create, expire, retrieve, list |
| [billing/stripe/StripeSdkGateway.java](../backend/src/main/java/com/cabinet/billing/stripe/StripeSdkGateway.java) | Real implementation (stripe-java, 30 s timeout, no automatic retry) |
| [billing/stripe/PaymentProviderException.java](../backend/src/main/java/com/cabinet/billing/stripe/PaymentProviderException.java) | Classifies what is known after a failed call |
| [billing/config/BillingProperties.java](../backend/src/main/java/com/cabinet/billing/config/BillingProperties.java) | Refuses live keys at startup |

Stripe does not charge TND here: the same number is charged in **test** USD (120.000 TND → 120.00 USD), only if the
amount is an exact number of cents and at least 0.50. Card data never reaches the backend. Locally, `stripe listen`
forwards webhooks; see [backend/docs/external-services.md](../backend/docs/external-services.md).

### 9.2 Firebase

Browser side [services/phoneAuth.ts](../frontend/src/services/phoneAuth.ts); server side [auth/phone/FirebasePhoneVerificationProvider.java](../backend/src/main/java/com/cabinet/auth/phone/FirebasePhoneVerificationProvider.java).
[auth/phone/PhoneVerificationConfig.java](../backend/src/main/java/com/cabinet/auth/phone/PhoneVerificationConfig.java) decides at startup: no file → application starts, endpoint answers 503; unreadable
file → startup fails.

### 9.3 E-mail

[common/mail/SmtpEmailSender.java](../backend/src/main/java/com/cabinet/common/mail/SmtpEmailSender.java) uses SMTP. In development Mailpit catches everything: `http://localhost:8025`.

### 9.4 Metabase

Open-source v0.65.3, optional. It connects **directly to PostgreSQL** through restricted roles and reads views only; it
never calls the backend. Metabase OSS has no row-level security, so each doctor or secretary gets a personal PostgreSQL
role, and the views filter on that role.

| File | Role |
|---|---|
| [backend/docker/postgres/reporting/add-metabase-user.sh](../backend/docker/postgres/reporting/add-metabase-user.sh) | Give access to one person |
| [backend/docker/postgres/reporting/list-metabase-users.sh](../backend/docker/postgres/reporting/list-metabase-users.sh) | List mappings (input of the check) |
| [backend/docker/postgres/reporting/remove-metabase-user.sh](../backend/docker/postgres/reporting/remove-metabase-user.sh) | Remove access |
| [backend/docker/demo/seed-demo.sql](../backend/docker/demo/seed-demo.sql), [backend/docker/demo/remove-demo.sql](../backend/docker/demo/remove-demo.sql) | Demo data |
| [backend/docs/reporting.md](../backend/docs/reporting.md) | Procedure, dashboards, checks |

### 9.5 Docker Compose

[backend/docker-compose.dev.yml](../backend/docker-compose.dev.yml) is a development helper: PostgreSQL (`127.0.0.1:5433`), Mailpit (SMTP 1025, web 8025),
Metabase (`127.0.0.1:3000`, profile `metabase`). The backend and frontend run outside Compose.
[backend/Dockerfile](../backend/Dockerfile) builds a backend image. **There is no Compose file for the whole application yet** (Member 4).

---

## 10. Configuration

### 10.1 Files

| File | Shared or local | Content |
|---|---|---|
| [backend/src/main/resources/application.yml](../backend/src/main/resources/application.yml) | shared | all settings, mostly from environment variables, no secrets |
| [backend/src/main/resources/application-dev.yml](../backend/src/main/resources/application-dev.yml) | shared | profile `dev`: Swagger, Mailpit, local document folder |
| [backend/src/main/resources/application-prod.yml](../backend/src/main/resources/application-prod.yml) | shared | profile `prod`: proxy headers, Swagger off |
| [backend/src/test/resources/application-test.yml](../backend/src/test/resources/application-test.yml) | shared | fake values for tests |
| [backend/config/application-local.example.yml](../backend/config/application-local.example.yml) | shared template | copy to `backend/config/application-local.yml` |
| `backend/config/application-local.yml` | **local, secret** | database passwords, JWT secret, keys |
| [backend/.env.example](../backend/.env.example) | shared template | copy to `backend/.env` |
| `backend/.env` | **local, secret** | read by Docker Compose |
| `backend/secrets/` | **local, secret** | Firebase service account |
| [frontend/.env.example](../frontend/.env.example) | shared template | copy to `frontend/.env.local` |
| `frontend/.env.local` | **local** | `VITE_*`; values are visible in the browser, so never secrets |

`backend/.env` is read by Compose; the backend started with Maven reads `application-local.yml`. Passwords present in
both must be identical.

### 10.2 Profiles

| Profile | Used for |
|---|---|
| `dev` + `local` | your machine: `..\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev,local"` |
| `test` | automated tests (selected by the support classes) |
| `prod` | Docker image |

### 10.3 Environment variables (names only)

| Group | Variables | Required |
|---|---|---|
| Database | `DB_URL`, `DB_USER`, `DB_PASSWORD`, `FLYWAY_URL`, `FLYWAY_USER`, `FLYWAY_PASSWORD` | yes |
| Docker database | `POSTGRES_DB`, `POSTGRES_USER`, `POSTGRES_PASSWORD`, `CABINET_OWNER_PASSWORD`, `CABINET_APP_PASSWORD`, `METABASE_RO_PASSWORD` | for Compose |
| JWT | `APP_JWT_SECRET` (yes), `APP_JWT_EXPIRATION_MINUTES` (60) | secret: yes |
| Encryption | `APP_ENCRYPTION_ACTIVE_KEY_ID`, `APP_ENCRYPTION_KEYS_<ID>` | yes. **Losing a key means losing the data** |
| Mail | `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, `MAIL_SMTP_AUTH`, `MAIL_SMTP_STARTTLS_ENABLE`, `APP_MAIL_FROM` | host and from, outside `dev` |
| Web | `APP_FRONTEND_BASE_URL` (outside `dev`), `APP_CORS_ALLOWED_ORIGINS`, `APP_TIMEZONE` | partly |
| Accounts | `APP_MAX_FAILED_LOGINS`, `APP_LOCKOUT_MINUTES`, `APP_VERIFICATION_TOKEN_HOURS`, `APP_PASSWORD_RESET_TOKEN_MINUTES`, `APP_CONSENT_POLICY_VERSION` | defaults |
| First admin | `APP_BOOTSTRAP_ADMIN_EMAIL`, `APP_BOOTSTRAP_ADMIN_PASSWORD` | optional, remove after first start |
| Documents | `APP_DOCUMENTS_STORAGE_DIR` | outside `dev` and tests |
| Notifications | `APP_NOTIFICATIONS_ENABLED`, `APP_NOTIFICATIONS_POLL_INTERVAL`, `APP_NOTIFICATIONS_BATCH_SIZE` | defaults |
| Billing | `APP_BILLING_CURRENCY`, `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `APP_BILLING_SWEEP_ENABLED` | optional |
| Firebase | `APP_FIREBASE_CREDENTIALS_FILE` | optional |
| Frontend | `VITE_API_MODE`, `VITE_API_URL`, `VITE_ASSISTANT_LIVE`, `VITE_METABASE_DASHBOARD_URL`, `VITE_PRACTICE_PHONE`, `VITE_FIREBASE_*` | defaults |

`VITE_PRACTICE_PHONE` is declared, but no frontend code reads it yet.

Known trap: the committed local template cannot start the backend unchanged; the Firebase and Stripe placeholder lines
must be filled or commented out. Step by step: [docs/team-setup-guide.md](team-setup-guide.md).

---

## 11. Execution flows, step by step

In each flow, **Frontend today** is what really happens now (mock mode), then the backend flow as you can run it with
Swagger or the tests.

### 11.1 A user logs in

**Frontend today.** [pages/public/Login.tsx](../frontend/src/pages/public/Login.tsx) → `useAuth().login` ([contexts/AuthContext.tsx](../frontend/src/contexts/AuthContext.tsx)) → `api.login` →
`mockApi.login` → `setSession` → `homeFor(role)` chooses `/patient` or `/app`. In live mode, [services/live.ts](../frontend/src/services/live.ts) would
post to `/api/auth/login`, which does not exist here.

**Backend.**

1. `POST /api/v1/auth/login` with `{email, password}`. `SecurityConfig` lets it through without token.
2. [auth/api/AuthController.java](../backend/src/main/java/com/cabinet/auth/api/AuthController.java) `login`: `@Valid` checks `LoginRequest`.
3. [auth/service/LoginService.java](../backend/src/main/java/com/cabinet/auth/service/LoginService.java) `login`: normalizes the e-mail, `UserAccountRepository.findByEmail`.
4. SQL: `SELECT … FROM users WHERE email = ?`. Lock checked, then Argon2id compares the password.
5. Wrong → `registerFailedLogin` (one atomic UPDATE) → 401. Right → `resetFailedLogins`, then verified/enabled checks.
6. [common/security/JwtTokenService.java](../backend/src/main/java/com/cabinet/common/security/JwtTokenService.java) `issue` signs the token with `tv = users.token_version`.
7. Response 200: `{accessToken, tokenType: "Bearer", expiresAt, user}`.

On the next request the token goes through [§3.5](#35-jwt-validation-on-each-request).
**Breakpoint:** `LoginService.login`. **Tests:** [auth/LoginIT.java](../backend/src/test/java/com/cabinet/auth/LoginIT.java).

### 11.2 A patient books an appointment

**Frontend today.** [pages/patient/BookAppointment.tsx](../frontend/src/pages/patient/BookAppointment.tsx) + [components/SlotPicker.tsx](../frontend/src/components/SlotPicker.tsx) → `api.getSlots`, `api.book` →
`mockApi.book`. The page also asks for an *appointment type*, which the backend does not have (duration belongs to the
doctor).

**Backend.**

1. `GET /api/v1/doctors/{id}/slots?from=…&to=…` → [scheduling/api/AvailabilityController.java](../backend/src/main/java/com/cabinet/scheduling/api/AvailabilityController.java) → [scheduling/service/SlotService.java](../backend/src/main/java/com/cabinet/scheduling/service/SlotService.java) `freeSlots`:
   reads working hours, unavailability and busy appointments; applies `BookingWindow.PATIENT`.
2. `POST /api/v1/appointments` `{doctorId, startAt}` → [scheduling/api/AppointmentController.java](../backend/src/main/java/com/cabinet/scheduling/api/AppointmentController.java) `book`, inside `DeadlockRetry`.
3. [scheduling/service/AppointmentService.java](../backend/src/main/java/com/cabinet/scheduling/service/AppointmentService.java) `book`, one transaction:
   1. role PATIENT → `PatientSelfService.requireOwnPatient()` (a patient cannot book for someone else);
   2. file active? doctor enabled? `SlotService.isBookable`? else 409 `SLOT_UNAVAILABLE`;
   3. `SlotWriteLocks.lock` (doctor, then patient);
   4. `INSERT INTO appointment` with status `CONFIRME`. Trigger checks unavailability; exclusion constraints check overlaps;
   5. `INSERT INTO appointment_change` (type `CREATED`);
   6. `NotificationService.enqueueBooked` → `INSERT INTO notification` (confirmation, plus a reminder if the start is
      more than 24 h away).
4. Commit, then the dispatcher wakes up ([§11.5](#115-a-notification-is-sent)).
5. If someone was faster, the constraint name becomes 409 `SLOT_CONFLICT` in `GlobalExceptionHandler`.
6. Response 201 with `AppointmentViews.PatientView`.

**Breakpoint:** `AppointmentService.book`. **Tests:** [scheduling/BookingIT.java](../backend/src/test/java/com/cabinet/scheduling/BookingIT.java), [scheduling/SlotConcurrencyIT.java](../backend/src/test/java/com/cabinet/scheduling/SlotConcurrencyIT.java).

### 11.3 A doctor accesses a patient's medical record

**Frontend today.** [pages/staff/PatientDetail.tsx](../frontend/src/pages/staff/PatientDetail.tsx) → `api.getMedicalRecord` → `mockApi` (`requireMedicalRead`).

**Backend.**

1. `GET /api/v1/patients/{patientId}/medical-record` → [medical/api/MedicalDoctorController.java](../backend/src/main/java/com/cabinet/medical/api/MedicalDoctorController.java), `hasRole('DOCTOR')`.
   A secretary or an admin stops here with 403.
2. [medical/service/MedicalRecordService.java](../backend/src/main/java/com/cabinet/medical/service/MedicalRecordService.java) `forDoctor` opens a transaction.
3. [medical/service/MedicalAccessGuard.java](../backend/src/main/java/com/cabinet/medical/service/MedicalAccessGuard.java) `doctorPatient` → [patient/service/PatientAccessService.java](../backend/src/main/java/com/cabinet/patient/service/PatientAccessService.java): file active and
   (assignment or appointment)? Otherwise 404 and a warning in the log.
4. `AuditService.record(READ, "MEDICAL_RECORD", …)` → `INSERT INTO audit_log`, same transaction.
5. Repositories load active history entries, the 10 latest visible consultations, active prescriptions, 20 documents.
   `visibleToDoctor` hides colleagues' drafts.
6. [medical/service/MedicalMapper.java](../backend/src/main/java/com/cabinet/medical/service/MedicalMapper.java) decrypts each value with its column and row id.
7. Response 200 `MedicalRecordView`. The patient later sees this read in `/patients/me/access-log`.

**Breakpoint:** `MedicalAccessGuard.doctorPatient`. **Tests:** [medical/MedicalAccessIT.java](../backend/src/test/java/com/cabinet/medical/MedicalAccessIT.java), [medical/MedicalAuditIT.java](../backend/src/test/java/com/cabinet/medical/MedicalAuditIT.java).

### 11.4 A payment is processed

**Frontend today.** [pages/patient/MyInvoices.tsx](../frontend/src/pages/patient/MyInvoices.tsx) → `api.startOnlinePayment` → the mock sends the user to the internal
`checkout-demo` page → `api.confirmDemoPayment`. No Stripe. When connected, Stripe would return the patient to
`/patient/invoices/{id}?checkout=success`, a route that [routes/AppRoutes.tsx](../frontend/src/routes/AppRoutes.tsx) does not have yet.

**Backend, online.**

1. `POST /api/v1/patients/me/invoices/{id}/checkout` → [billing/api/PatientInvoiceController.java](../backend/src/main/java/com/cabinet/billing/api/PatientInvoiceController.java) → [billing/service/InvoiceQueryService.java](../backend/src/main/java/com/cabinet/billing/service/InvoiceQueryService.java) `checkout` (ownership checked).
2. [billing/service/CheckoutService.java](../backend/src/main/java/com/cabinet/billing/service/CheckoutService.java) `startCheckout`: invoice ISSUED, no alert, amount payable online. An open attempt
   for the same amount is reused.
3. Short transaction: `INSERT INTO stripe_checkout_session` (status `CREATING`). **Then**, outside any transaction, the
   call to Stripe ([billing/stripe/StripeSdkGateway.java](../backend/src/main/java/com/cabinet/billing/stripe/StripeSdkGateway.java) `create`). Then a second transaction records `OPEN` and the URL.
   Reason: never hold database locks while waiting for the internet.
4. Response 200 `{checkoutUrl}`. The browser goes to Stripe; the patient pays with a test card.
5. Stripe calls `POST /api/v1/payments/stripe/webhook` → [billing/api/StripeWebhookController.java](../backend/src/main/java/com/cabinet/billing/api/StripeWebhookController.java) (raw body, max 64 KB).
6. [billing/service/StripeWebhookService.java](../backend/src/main/java/com/cabinet/billing/service/StripeWebhookService.java) `handle`: verifies the signature, then one transaction: event already
   processed? live mode? attempt found? lock invoice then attempt; check amount, currency, invoice, payment status and
   balance.
7. All good → `INSERT INTO payment`, `UPDATE invoice` (`PAID` at zero balance), `invoice_event`, `stripe_webhook_event`,
   `audit_log`. Anything doubtful → `billing_alert`, nothing credited.
8. Response 200 to Stripe (400 bad signature; 500 asks Stripe to send again).

The browser's return to the success page proves nothing; **only the webhook credits**.

**Backend, at the desk.** `POST /api/v1/invoices/{id}/payments` + `Idempotency-Key` → [billing/api/InvoiceController.java](../backend/src/main/java/com/cabinet/billing/api/InvoiceController.java) →
[billing/service/DeskPaymentService.java](../backend/src/main/java/com/cabinet/billing/service/DeskPaymentService.java) `record`: same key → same answer; closes any online attempt first; locks the
invoice; inserts the payment; updates the total; audits.

**Tests:** [billing/CheckoutIT.java](../backend/src/test/java/com/cabinet/billing/CheckoutIT.java), [billing/StripeWebhookIT.java](../backend/src/test/java/com/cabinet/billing/StripeWebhookIT.java), [billing/DeskPaymentIT.java](../backend/src/test/java/com/cabinet/billing/DeskPaymentIT.java).

### 11.5 A notification is sent

**Frontend today.** [pages/staff/Notifications.tsx](../frontend/src/pages/staff/Notifications.tsx) lists mock rows; nothing is sent.

**Backend** (continuing 11.2; no HTTP call starts this):

1. The booking transaction inserted the row (`PENDING`) and published `NotificationsEnqueuedEvent`.
2. After commit, `WakeUp.afterCommit` ([notification/service/NotificationScheduling.java](../backend/src/main/java/com/cabinet/notification/service/NotificationScheduling.java)) schedules the dispatcher. The
   `Poller` does the same every 30 s as a safety net.
3. [notification/service/NotificationDispatcher.java](../backend/src/main/java/com/cabinet/notification/service/NotificationDispatcher.java) `dispatchDue` → `claim`: `UPDATE notification SET status='SENDING' …
   FOR UPDATE SKIP LOCKED`; two servers never take the same row.
4. `deliverImmediate`: reads the recipient now (file e-mail, else account e-mail), doctor name and practice settings.
5. [notification/service/AppointmentEmailComposer.java](../backend/src/main/java/com/cabinet/notification/service/AppointmentEmailComposer.java) writes the text; [common/mail/SmtpEmailSender.java](../backend/src/main/java/com/cabinet/common/mail/SmtpEmailSender.java) sends it.
6. Success → `SENT`. Failure → `PENDING` again in 5 then 30 minutes; after the third, `FAILED`.
7. Reminders (`deliverReminder`) re-check the appointment under a lock first: still confirmed, same time, more than 2 h away.
8. A secretary can see it (`GET /notifications?status=FAILED`) and send it again (`POST /notifications/{id}/resend`).

**Breakpoint:** `NotificationDispatcher.dispatchDue`. **Tests:** [notification/NotificationDispatcherIT.java](../backend/src/test/java/com/cabinet/notification/NotificationDispatcherIT.java), [notification/ReminderIT.java](../backend/src/test/java/com/cabinet/notification/ReminderIT.java).

### 11.6 An administrator exports a reporting CSV

**Frontend today.** No page and no `api` operation exist for this. Use Swagger.

**Backend.**

1. `GET /api/v1/reporting/export?dataset=payments_monthly&from=2026-01-01&to=2026-11-30`.
2. [reporting/ReportingController.java](../backend/src/main/java/com/cabinet/reporting/ReportingController.java) `export`, `hasRole('ADMIN')`.
3. [reporting/ReportingExportService.java](../backend/src/main/java/com/cabinet/reporting/ReportingExportService.java) `export`: checks ADMIN again; `ReportingDataset.fromView` accepts only known names
   (so no SQL injection); period required for dated datasets, at most 366 days.
4. SQL: `SELECT * FROM reporting.payments_monthly WHERE month >= … ORDER BY month`. There is no repository: `JdbcTemplate`
   reads the view created by [V25__reporting.sql](../backend/src/main/resources/db/migration/V25__reporting.sql).
5. [reporting/ReportingCsv.java](../backend/src/main/java/com/cabinet/reporting/ReportingCsv.java) writes the text (`;`, UTF-8 with BOM).
6. Same transaction: `INSERT INTO reporting_export_log` and `audit_log` (`EXPORT`).
7. Response 200 `text/csv`, file `statistiques-payments-monthly-2026-01-01-2026-11-30.csv`.

**Tests:** [reporting/ReportingExportIT.java](../backend/src/test/java/com/cabinet/reporting/ReportingExportIT.java).

---

## 12. Implemented, incomplete, deferred, unavailable

| State | Items |
|---|---|
| **Implemented and tested (backend)** | accounts, e-mail verification, lockout, reset, phone verification, users, settings, consent recording, patients and linking, doctors, assignments, scheduling, 24 h patient cancellation, medical record with encryption and audit, documents, notifications, invoices, PDFs, desk and Stripe test payments, corrections, alerts, CSV exports, reporting views, Metabase provisioning and check |
| **Implemented in the frontend as a mock only** | all screens |
| **Incomplete** | frontend connection to the backend; Compose file for the whole application; end-to-end tests; Phase 8 hardening |
| **Present in the frontend, no backend** | help and analytics assistants, consent screen, data requests, appointment types, reminder rules, KPIs, refresh/logout, unlock user, patient rescheduling, due dates, document sharing flag |
| **Present in the backend, no frontend screen or operation** | reporting export, price list, payment corrections and alerts, patient linking queue, assignments, access log, password change, consultation revisions and addenda |
| **Open team decisions** | G-33 AI assistants, G-34 consents and data requests |
| **Removed or deferred by decision** | SMS reminders, AI assistant, waiting list, refunds, payment opt-out, mock payment gateway in the backend, localization, in-app dashboard |
| **Not available** | Stripe live mode, refresh tokens, server-side logout, key-rotation job, account-e-mail retry, hard deletion of patients |

---

## 13. Where do I look when…

| Problem | Look at |
|---|---|
| The backend does not start | the first `Caused by` → `AppProperties`, `Keyring`, `BillingProperties`, `PhoneVerificationConfig`, `DocumentStorage` |
| `Schema-validation` or Flyway error | `db/migration`, the entity named in the message |
| 401 with a token | expiry; `AccountJwtAuthenticationConverter` (disabled, `tv`) |
| 403 | `@PreAuthorize` on the controller, then `BillingAccess`, `MedicalAccessGuard` |
| 404 although the row exists | ownership rule in the service |
| 409 | search the `code` in `ErrorCode`, then its uses |
| 503 | billing currency, Stripe or Firebase not configured |
| 500 | backend log, `Unhandled exception` from `GlobalExceptionHandler` |
| No e-mail | Mailpit; account mail: `AccountEmailListener` log; appointment mail: `notification` row status |
| Invoice not paid after Stripe | is `stripe listen` running? then `stripe_webhook_event.outcome`, `billing_alert` |
| Browser CORS error | `SecurityConfig`, `APP_CORS_ALLOWED_ORIGINS`, headers in `frontend/src/services/http.ts` |
| A screen shows strange data | are you in mock mode? (`DemoBanner`) |

**To add a field to a feature**: new migration → entity (or row record and SQL) → request DTO → service → each role's view
(decide who may see it) → tests → API document.

---

## 14. Architecture summary

* **One backend, one database.** A modular Spring Boot application: one package per feature, layers
  controller → service → repository.
* **Stateless security** that trusts the database, not the token, for account state and role.
* **Deny by default**, then role, then ownership, then fields, then database rights.
* **The database is the final judge**: exclusion constraints stop double booking, triggers freeze issued invoices and
  finalized consultations, removed privileges protect history.
* **Medical data** is encrypted by the application, bound to its row, and each access is audited in the same transaction.
* **Slow or external work stays outside transactions**: e-mails through an outbox, Stripe between two short transactions.
* **Reporting reads aggregates only**, through separate database roles.
* **History is kept**: archive, cancel, correct, revise; almost nothing is deleted.
* **The frontend** is a complete interface on a mock, waiting to be connected to this API.

---

## 15. Recommended reading order

Read the code with its test open: the test shows how it is used. Tick as you go.

| Step | Goal | Read | Then try |
|---|---|---|---|
| 1 | Run it | [docs/team-setup-guide.md](team-setup-guide.md) | open Swagger |
| 2 | One simple vertical slice | [settings/api/SettingsController.java](../backend/src/main/java/com/cabinet/settings/api/SettingsController.java) → [settings/service/SettingsService.java](../backend/src/main/java/com/cabinet/settings/service/SettingsService.java) → [settings/domain/SystemSetting.java](../backend/src/main/java/com/cabinet/settings/domain/SystemSetting.java) → [V6__system_setting.sql](../backend/src/main/resources/db/migration/V6__system_setting.sql) | `GET /settings` |
| 3 | Errors and validation | [common/exception/ApiException.java](../backend/src/main/java/com/cabinet/common/exception/ApiException.java), [common/exception/GlobalExceptionHandler.java](../backend/src/main/java/com/cabinet/common/exception/GlobalExceptionHandler.java), [auth/api/AuthDtos.java](../backend/src/main/java/com/cabinet/auth/api/AuthDtos.java) | send a bad body |
| 4 | Login | [auth/service/LoginService.java](../backend/src/main/java/com/cabinet/auth/service/LoginService.java), [common/security/JwtTokenService.java](../backend/src/main/java/com/cabinet/common/security/JwtTokenService.java), [auth/LoginIT.java](../backend/src/test/java/com/cabinet/auth/LoginIT.java) | flow [11.1](#111-a-user-logs-in) |
| 5 | Request security | [common/security/SecurityConfig.java](../backend/src/main/java/com/cabinet/common/security/SecurityConfig.java), [common/security/AccountJwtAuthenticationConverter.java](../backend/src/main/java/com/cabinet/common/security/AccountJwtAuthenticationConverter.java), [security/JwtSecurityIT.java](../backend/src/test/java/com/cabinet/security/JwtSecurityIT.java) | call without token |
| 6 | Entities with rules | [user/domain/UserAccount.java](../backend/src/main/java/com/cabinet/user/domain/UserAccount.java), [auth/service/RegistrationService.java](../backend/src/main/java/com/cabinet/auth/service/RegistrationService.java) | register, read Mailpit |
| 7 | Patients and access | [patient/api/PatientViews.java](../backend/src/main/java/com/cabinet/patient/api/PatientViews.java), [patient/service/PatientAccessService.java](../backend/src/main/java/com/cabinet/patient/service/PatientAccessService.java), [patient/service/PatientLinkingService.java](../backend/src/main/java/com/cabinet/patient/service/PatientLinkingService.java) | — |
| 8 | Scheduling | [scheduling/service/SlotService.java](../backend/src/main/java/com/cabinet/scheduling/service/SlotService.java), [scheduling/service/AppointmentService.java](../backend/src/main/java/com/cabinet/scheduling/service/AppointmentService.java), [V12__appointment.sql](../backend/src/main/resources/db/migration/V12__appointment.sql), [scheduling/BookingIT.java](../backend/src/test/java/com/cabinet/scheduling/BookingIT.java) | flow [11.2](#112-a-patient-books-an-appointment) |
| 9 | Notifications | [notification/service/NotificationService.java](../backend/src/main/java/com/cabinet/notification/service/NotificationService.java), [notification/service/NotificationDispatcher.java](../backend/src/main/java/com/cabinet/notification/service/NotificationDispatcher.java) | flow [11.5](#115-a-notification-is-sent) |
| 10 | Audit and encryption | [audit/AuditService.java](../backend/src/main/java/com/cabinet/audit/AuditService.java), [common/crypto/FieldEncryptor.java](../backend/src/main/java/com/cabinet/common/crypto/FieldEncryptor.java) (the v2 part), [medical/service/MedicalMapper.java](../backend/src/main/java/com/cabinet/medical/service/MedicalMapper.java) | — |
| 11 | Medical | [medical/service/MedicalAccessGuard.java](../backend/src/main/java/com/cabinet/medical/service/MedicalAccessGuard.java), [medical/service/ConsultationService.java](../backend/src/main/java/com/cabinet/medical/service/ConsultationService.java), [medical/service/DocumentService.java](../backend/src/main/java/com/cabinet/medical/service/DocumentService.java) | flow [11.3](#113-a-doctor-accesses-a-patients-medical-record) |
| 12 | Billing without Stripe | [billing/domain/Money.java](../backend/src/main/java/com/cabinet/billing/domain/Money.java), [billing/service/InvoiceService.java](../backend/src/main/java/com/cabinet/billing/service/InvoiceService.java), [billing/service/DeskPaymentService.java](../backend/src/main/java/com/cabinet/billing/service/DeskPaymentService.java) | — |
| 13 | Stripe (hardest part) | [billing/service/StripeWebhookService.java](../backend/src/main/java/com/cabinet/billing/service/StripeWebhookService.java), then [billing/service/CheckoutService.java](../backend/src/main/java/com/cabinet/billing/service/CheckoutService.java) | flow [11.4](#114-a-payment-is-processed) |
| 14 | Reporting | [reporting/ReportingExportService.java](../backend/src/main/java/com/cabinet/reporting/ReportingExportService.java), [V25__reporting.sql](../backend/src/main/resources/db/migration/V25__reporting.sql), [backend/docs/reporting.md](../backend/docs/reporting.md) | flow [11.6](#116-an-administrator-exports-a-reporting-csv) |
| 15 | Frontend | [App.tsx](../frontend/src/App.tsx), [routes/AppRoutes.tsx](../frontend/src/routes/AppRoutes.tsx), [services/api.ts](../frontend/src/services/api.ts), [pages/patient/BookAppointment.tsx](../frontend/src/pages/patient/BookAppointment.tsx) | `npm run dev` |
| 16 | The gap | [docs/integration/frontend-backend-gap-analysis.md](integration/frontend-backend-gap-analysis.md) | — |
| 17 | Why it is so | [backend/docs/decisions.md](../backend/docs/decisions.md), [backend/docs/security.md](../backend/docs/security.md) | — |

Steps 1–6 teach the whole pattern; every later module repeats it.

---

## 16. Small glossary

| Term | Meaning |
|---|---|
| AAD | extra data authenticated by the cipher (here: format, key, column, row) |
| Advisory lock | a PostgreSQL lock on a number chosen by the application |
| Bean | an object created and injected by Spring |
| CORS | browser rule deciding which sites may call the API |
| DTO / view | an object that only carries data in or out of the API |
| Exclusion constraint | database rule "no two rows may overlap" |
| Idempotent | doing it twice has the same effect as once |
| Outbox | table of messages to send, written with the business change |
| Problem+json | standard error format (RFC 7807) |
| Token version | number that cancels old tokens when increased |
| Transaction | group of changes that succeed or fail together |
| Webhook | an HTTP call made by an external service to us |
