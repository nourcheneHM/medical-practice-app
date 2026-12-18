# CabinetCare

[![CI](https://github.com/nourcheneHM/medical-practice-app/actions/workflows/ci.yml/badge.svg)](https://github.com/nourcheneHM/medical-practice-app/actions/workflows/ci.yml) [![MIT licence](https://img.shields.io/badge/licence-MIT-0e6e66)](LICENSE)

**A web application that runs a medical practice.** Patients book online and find their prescriptions and invoices.
Doctors keep encrypted medical records. The secretary manages the agenda and the payments, and the administrator follows
the activity. The interface is in French, English and German, in light and dark mode, from phone to desktop.

This is a **team university project**. It uses fictitious data only and Stripe in test mode.

![Booking, consultation and dark mode](docs/images/cabinetcare.gif)

[Watch the 3-minute video](demo/cabinetcare-highlights.mp4): a tour of what patients, doctors, secretaries and administrators can do.


https://github.com/user-attachments/assets/b55e7879-5460-4b87-83d4-e31dff060387


## What each role sees

### Patient
Books a free slot, cancels up to 24 hours before, reads the medical record and the prescriptions, pays online, and sees who opened the record.

| Light | Dark |
|---|---|
| ![Patient, light](docs/images/patient-light.png) | ![Patient, dark](docs/images/patient-dark.png) |

### Doctor
Follows the day, writes consultations and prescriptions, and opens only the records of their own patients.

| Light | Dark |
|---|---|
| ![Doctor, light](docs/images/doctor-light.png) | ![Doctor, dark](docs/images/doctor-dark.png) |

### Secretary
Manages every doctor's agenda, patient files, e-mails, invoices and desk payments. Has no access to medical notes.

| Light | Dark |
|---|---|
| ![Secretary, light](docs/images/secretary-light.png) | ![Secretary, dark](docs/images/secretary-dark.png) |

### Administrator
Manages accounts, practice settings, prices, payment corrections, statistics and the audit log. Has no access to medical notes.

| Light | Dark |
|---|---|
| ![Administrator, light](docs/images/admin-light.png) | ![Administrator, dark](docs/images/admin-dark.png) |

## Architecture

![Architecture: React application, Spring Boot API, PostgreSQL, encrypted files, e-mail, Stripe, Firebase and Metabase](docs/images/architecture.svg)

| Part | Technology |
|---|---|
| Frontend | React 19, TypeScript, Vite, FullCalendar, Recharts |
| Backend | Java 25, Spring Boot 4.1, Spring Security, JPA and JDBC, Flyway |
| Data | PostgreSQL 18, with separate owner, application and reporting roles |
| Services | Stripe Checkout (test mode), Firebase (phone verification), SMTP, Metabase (optional), Ollama (optional local assistant) |
| Tests | JUnit, Testcontainers, Vitest, Testing Library |

## Engineering highlights

* **The database blocks double booking.** Two PostgreSQL exclusion constraints refuse overlapping appointments, for the
  doctor and for the patient, even when two people click at the same moment. Concurrency tests check it.
* **Medical data is encrypted with AES-256-GCM.** Every value has its own IV and is bound to its column and its row, so a
  ciphertext copied to another record does not decrypt. Keys have versions and can be rotated.
* **Every medical read is logged.** The audit log is append-only for the application (database rights and triggers), and
  patients can see who opened their record.
* **E-mails go through an outbox.** The message is saved in the same transaction as the appointment, then sent with up to
  three attempts. Failures are listed for the secretary, who can send them again.
* **Stripe payments recover.** Webhooks are signature-checked and idempotent, and a job settles the payments whose answer
  was lost, so an invoice is not credited twice.
* **Access is checked on the server.** A doctor needs an appointment or an assignment to open a record; secretaries and
  administrators never see medical notes.
* **650+ automated tests**: 112 unit and 363 integration tests for the backend (on a real PostgreSQL), 189 for the frontend.

## Quick start (Windows)

You need JDK 25, Node.js 22 or later, and Docker Desktop running.

### First run

Create the two configuration files (they are ignored by Git), then fill in the passwords and keys:

```powershell
copy backend\.env.example backend\.env
copy backend\config\application-local.example.yml backend\config\application-local.yml
```

The comments in the files explain each value; [backend/README.md](backend/README.md) has the details. Stripe and Firebase are
optional. Then, from this folder:

```powershell
.\start.ps1 -Seed    # starts everything, loads the demo data and opens the browser
.\start.ps1          # the same without the demo data
.\start.ps1 -Stop    # stops everything; the database is kept
```

The first start downloads Maven and the dependencies (several minutes). If PowerShell refuses to run scripts:
`powershell -ExecutionPolicy Bypass -File .\start.ps1 -Seed`.

| Address | What |
|---|---|
| http://localhost:5173 | The application |
| http://localhost:8025 | The e-mails it sends (Mailpit) |
| http://localhost:8080/swagger-ui.html | The API documentation |

### If it does not start

The script names what is missing. For a port already in use, a migration error or a refused connection, see
"If it does not start" in [backend/README.md](backend/README.md). On macOS or Linux, follow that file and
[frontend/README.md](frontend/README.md) to start each part by hand.

## Demo accounts
Loaded by `.\start.ps1 -Seed`. Everyone is fictitious and the passwords are public: development database only.

| Role | E-mail | Password |
|---|---|---|
| Patient | `patient@demo.cabinet.invalid` | `Demo-patient-2026` |
| Doctor | `doctor@demo.cabinet.invalid` | `Demo-doctor-2026` |
| Secretary | `secretary@demo.cabinet.invalid` | `Demo-secretary-2026` |
| Administrator | `admin@demo.cabinet.invalid` | `Demo-admin-2026` |

The dates are relative to the day of loading. To load the data again (or to replace an older version of it), remove it first:
```powershell
docker compose -f backend\docker-compose.dev.yml --env-file backend\.env cp backend\docker\demo\remove-demo.sql postgres:/tmp/remove-demo.sql
docker compose -f backend\docker-compose.dev.yml --env-file backend\.env exec postgres sh -c 'psql -q -v ON_ERROR_STOP=1 -v confirm_dev=yes -U $POSTGRES_USER -d $POSTGRES_DB -f /tmp/remove-demo.sql'
.\start.ps1 -Seed
```

## Tests

```powershell
cd backend; ..\mvnw.cmd verify     # unit and integration tests (Docker must be running)
cd frontend; npm ci; npm test      # frontend tests
```

GitHub Actions runs both on every push.

## Documentation

* [backend/README.md](backend/README.md) and [backend/docs](backend/docs): API, security, reporting, external services, decisions
* [frontend/README.md](frontend/README.md): structure, languages, theme
* [docs/codebase-guide.md](docs/codebase-guide.md) and [docs/team-setup-guide.md](docs/team-setup-guide.md)

## Team & my role

A two-person project by Nourchene Hammami ([@nourcheneHM](https://github.com/nourcheneHM)) and Ryan Trabelsi.

Ryan built the frontend (React, Vite) and the AI integration.

I built the backend and the connection between the frontend and the backend:

* **API**: Java 25 and Spring Boot 4.1, about 125 endpoints under `/api/v1` for patients, appointments, medical records, invoices and statistics, documented with OpenAPI.
* **Database**: PostgreSQL 18 with 28 Flyway migrations, separate owner, application and read-only roles, exclusion constraints that make double bookings impossible, AES-256-GCM encryption of medical fields and an append-only audit log.
* **Authentication and access**: Spring Security with JWT, Argon2id password hashing, account lockout, e-mail verification, Firebase phone verification, and role rules checked on the server (a doctor only sees the patients they treat).
* **Payments and documents**: Stripe Checkout in test mode with signed webhooks that credit a payment once even when delivered twice, PDF invoices and medical documents with PDFBox, e-mail notifications with up to three attempts.
* **Frontend connection**: the API contracts and the frontend's API layer (`frontend/src/services/api`), with error and session handling.
* **Tests and CI**: 112 unit and 363 integration tests against a real PostgreSQL with Testcontainers, and GitHub Actions running the backend and frontend tests on every push.

The AI assistant (help answers from the user guide and plain-language statistics questions) needs the local Ollama models on Ryan's machine, so it is off by default (`APP_ASSISTANT_ENABLED=false`). Its code is in the repository, but the public version hides it and works without it, and the demo video does not show it.

## Licence

[MIT](LICENSE)
