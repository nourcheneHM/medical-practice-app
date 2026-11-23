# Team set-up guide

Audience: Members 2, 3 and 4, setting up the project on their own laptop for the first time.

This guide was checked on 23 nov. 2026 on a **fresh clone** of branch `phase-7-reporting` (commit `111f5f5`) on
Windows 10, with the tool versions of §2. Each command below was run as written, unless it is marked **not verified**.
Commands are for **PowerShell** unless stated otherwise; Git Bash is used only to generate random values.

Your role-specific work is described in `docs/integration/` (start with `frontend-backend-gap-analysis.md`, then your
`member-N-….md` handoff).

---

## 0. Before you start: what you need from the project owner

| What | Why | How |
|---|---|---|
| **Access to the GitHub repository** | The repository `nourcheneHM/medical-practice-app` is **private**: without an invitation `git clone` fails | Ask the owner to add your GitHub account as a collaborator; accept the e-mail invitation |
| The branch to use | `main` does **not** contain Phase 7 yet (pull request not merged) | Use `phase-7-reporting` until it is merged into `main`, then switch to `main` |
| Nothing else | Each person creates **their own** local database passwords, JWT secret and encryption key (§3). Never ask for, send or reuse someone else's `.env` or `application-local.yml` | – |

Optional, only if your tasks need them (see §8): Stripe **test** keys and the Firebase service-account file. They are
never in the repository and are never sent through Git, the chat of a pull request or an issue.

---

## 1. Clone the repository and open it in VS Code

```powershell
cd $HOME\Documents                      # or any folder; a path with spaces works
git clone https://github.com/nourcheneHM/medical-practice-app.git
cd medical-practice-app
git checkout phase-7-reporting
git log --oneline -1                    # shows 111f5f5 (or a later commit)
code .                                  # opens VS Code on the repository
```

Git asks for your GitHub login the first time (browser window). This clone could only be verified from the owner's
copy of the same branch: without a login it fails, as expected for a private repository.

Layout:

```
medical-practice-app/
  mvnw, mvnw.cmd, .mvn/      Maven wrapper (downloads Maven 3.10.1 by itself)
  backend/                   Spring Boot API, docker-compose.dev.yml, docs/ (API reference, security, reporting)
  frontend/                  React + Vite application
  docs/integration/          gap analysis and one handoff per team member
  docs/team-setup-guide.md   this guide
```

VS Code extension (recommended, not required): *Extension Pack for Java* (Microsoft) for the backend. The frontend has
no linter configured; TypeScript checking is `npm run typecheck`. If VS Code shows Java errors that Maven does not show, run
**Java: Clean Java Language Server Workspace** (command palette, `Ctrl+Shift+P`).

---

## 2. Install the tools

| Tool | Version used for the verification | Notes |
|---|---|---|
| Git | 2.56 (Git for Windows, includes **Git Bash** and `openssl`) | |
| JDK | **25** (Oracle JDK 25.0.5 here; any JDK 25 distribution should work, not verified) | `java -version` must print 25. The project does not build with an older JDK |
| Maven | **nothing to install**: use the wrapper `..\mvnw.cmd` from `backend\` | It downloads Maven 3.10.1 the first time |
| Docker Desktop | Docker 29.9.3, Compose v5.7.0 | Must be **running** for the database **and for the backend tests** |
| Node.js / npm | Node **26.13.1**, npm **11.20.0** | `frontend/package.json` declares no minimum version; older Node versions were not tested |
| VS Code | 1.147 | |

Check:

```powershell
git --version
java -version
docker --version
docker compose version
node -v
npm -v
```

---

## 3. Configure your local environment (your own values, never committed)

Two files, both created from committed templates and both ignored by Git:

| File | Used by | Template |
|---|---|---|
| `backend\.env` | Docker Compose only (PostgreSQL and the three database roles) | `backend\.env.example` |
| `backend\config\application-local.yml` | the backend (Spring Boot reads this file, **not** `.env`) | `backend\config\application-local.example.yml` |

### 3.1 Generate your own values (Git Bash)

Open **Git Bash** (installed with Git) and run each line; copy each output into the files below. Never reuse these
values elsewhere, never paste them in a chat.

```bash
openssl rand -hex 24      # run 4 times: POSTGRES_PASSWORD, CABINET_OWNER_PASSWORD, CABINET_APP_PASSWORD, METABASE_RO_PASSWORD
openssl rand -base64 48   # JWT secret
openssl rand -base64 32   # encryption key k1 (must be exactly 32 bytes once decoded: use this command)
```

Keep a private copy of the encryption key: data encrypted with it cannot be read without it.

### 3.2 `backend\.env`

```powershell
cd backend
Copy-Item .env.example .env
code .env
```

Fill the empty values `POSTGRES_PASSWORD`, `CABINET_OWNER_PASSWORD`, `CABINET_APP_PASSWORD`, `METABASE_RO_PASSWORD` with
four different generated values. Leave the other lines as they are (they are documented in the file; only Docker uses
this file in this guide).

### 3.3 `backend\config\application-local.yml`

```powershell
Copy-Item config\application-local.example.yml config\application-local.yml
code config\application-local.yml
```

Replace:
* `spring.datasource.password` → the **same** value as `CABINET_APP_PASSWORD`;
* `spring.flyway.password` → the **same** value as `CABINET_OWNER_PASSWORD`;
* `app.jwt.secret` → the generated base64-48 value;
* `app.encryption.keys.k1` → the generated base64-32 value.

Then, **unless you have the corresponding credentials**, comment out these lines with `#` (verified: the backend
does **not** start while they keep their placeholder values):
* the two Firebase lines `firebase:` and `credentials-file: …` → without them the backend starts and phone
  verification answers 503 (expected);
* the two Stripe lines `secret-key: CHANGE_ME_sk_test_...` and `webhook-secret: CHANGE_ME_whsec_...` → without them
  online payment answers 503 (expected). Keep `currency: TND`.

First administrator (needed once, to log in as ADMIN): uncomment the `bootstrap-admin:` block and set an e-mail of
your choice and a password of 10–128 characters with at least one letter and one digit. After the first start, log in,
change the password when asked, then comment the block out again. (Verified with the equivalent environment variables
`APP_BOOTSTRAP_ADMIN_EMAIL` / `APP_BOOTSTRAP_ADMIN_PASSWORD`; the YAML block is the method of `README.md`.)

---

## 4. Start PostgreSQL and the backend

From `backend\`, with Docker Desktop running:

```powershell
docker compose -f docker-compose.dev.yml --env-file .env up -d
docker compose -f docker-compose.dev.yml --env-file .env ps        # postgres: healthy; mailpit: running
```

The first start creates an empty database and runs `docker/postgres/init/01-roles.sh` and `02-reporting-roles.sh`
(roles and passwords from your `.env`). They run **only on an empty volume**: if you change the role passwords later,
see `README.md` ("recreate the volume", which deletes your local database).

Start the backend (the quotes are **required** in PowerShell; without them the command fails with "Unknown lifecycle
phase"):

```powershell
..\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev,local"
```

The first start downloads Maven and the dependencies (several minutes), then applies the database migrations V1–V26.
It is ready when the log shows `Started CabinetApplication`. Leave this terminal open; stop with `Ctrl+C`.

Ports used on your laptop: 5433 (PostgreSQL), 1025 and 8025 (Mailpit), 8080 (backend), 5173 (frontend), 3000
(Metabase, optional). They must be free.

---

## 5. Start the frontend

In a **second** terminal:

```powershell
cd frontend
npm ci              # first time, and whenever package-lock.json changes
npm run dev         # http://localhost:5173
```

npm 11 may print warnings that it skipped some dependencies' install scripts; the build and the tests still pass.

> **Important: the frontend cannot talk to this backend yet.** Its configuration and API client were written for a
> different, proposed contract (`frontend/.env.example` defaults to `VITE_API_MODE=mock` and
> `VITE_API_URL=http://localhost:8081`; paths start with `/api/` instead of `/api/v1/`; it sends an `X-Requested-With`
> header and cookies that the backend's CORS policy does not allow, so the browser blocks the requests). Today the
> frontend works only in **mock mode** (synthetic data in the browser). Connecting it to the backend is Member 2's
> first task (`docs/integration/member-2-frontend-remediation.md`, items G-01 to G-05). Until then, test the backend
> with Swagger (§7).

Frontend settings go in `frontend\.env.local` (git-ignored), created from `frontend\.env.example`. After Member 2's
G-01–G-05 work, the live settings will be `VITE_API_MODE=live`, `VITE_API_URL=http://localhost:8080`, and
`VITE_PRACTICE_PHONE` (a fictitious test number in international format on your laptop; the real practice number is
set only in the deployment environment).

---

## 6. Run the tests

Docker Desktop must be running (the backend integration tests start their own PostgreSQL container; they do **not**
use your local database or your `application-local.yml`).

```powershell
cd backend
..\mvnw.cmd -B clean verify            # 86 unit + 316 integration tests, about 10 minutes the first time
..\mvnw.cmd -B verify -Pmetabase-it    # 6 tests with a real Metabase container (slower; downloads the Metabase image)

cd ..\frontend
npm run typecheck
npm test                                # 38 tests (Vitest)
npm run build
```

Verified results on the fresh clone: backend `BUILD SUCCESS` with 86 + 316 tests, 0 failures; frontend typecheck
passed, 38/38 tests passed, build succeeded (a "chunks larger than 500 kB" warning is normal). The `-Pmetabase-it`
profile was verified on the owner's machine, not on the fresh clone.

---

## 7. Check that everything works

With PostgreSQL and the backend running:

| Check | Expected (verified) |
|---|---|
| http://localhost:8080/actuator/health | `{"groups":["liveness","readiness"],"status":"UP"}` |
| http://localhost:8080/swagger-ui.html | Swagger UI opens (API documentation; dev profile only) |
| http://localhost:8025 | Mailpit inbox (every e-mail sent by the backend arrives here; nothing leaves your laptop) |
| In Swagger: `POST /api/v1/auth/login` with your bootstrap admin | 200, `user.mustChangePassword: true` |
| In Swagger: **Authorize** with the `accessToken`, then any other call | 403 `PASSWORD_CHANGE_REQUIRED` until the password is changed |
| `PUT /api/v1/users/me/password` with `currentPassword`, `newPassword` | 200 with a new `accessToken`; use it from now on |
| `GET /api/v1/users/me` | 200, `role: ADMIN`, `mustChangePassword: false` |
| http://localhost:5173 (frontend) | The application opens in mock mode (demo accounts) |

From there, create staff accounts as admin (`POST /api/v1/users`: the "set your password" e-mail arrives in Mailpit)
and patient accounts with `POST /api/v1/auth/register` (verification e-mail in Mailpit). Use **synthetic data only**.

---

## 8. Instructions by member

### Member 2 — frontend developer

1. §1–§5. Run the backend locally: you need it to connect the frontend.
2. Read `docs/integration/frontend-backend-gap-analysis.md`, then `docs/integration/member-2-frontend-remediation.md`.
3. Start with Step 1 of your handoff (G-01 to G-05: base URL `http://localhost:8080` + `/api/v1`, no
   `X-Requested-With`, no cookies, token in `sessionStorage`, live mode). Your check: login from http://localhost:5173
   reaches the backend without a CORS error in the browser console.
4. API contract: `backend/docs/api-conventions.md` (errors, and the table of paged vs plain-array lists),
   `backend/docs/auth.md`, `backend/docs/api-phase1.md` … `api-phase7.md`, and Swagger.
5. Create `frontend\.env.local` for your own settings (§5), including `VITE_PRACTICE_PHONE` with a fictitious number.
6. Before each pull request: `npm run typecheck`, `npm test`, `npm run build`.

You do **not** need Stripe or Firebase credentials to start. Phone verification and online payment answer 503 until
they are configured (§8, Member 4).

### Member 3 — backend testing and API review

1. §1–§4 and §6 (the full backend test suite must pass on your laptop first: report the result).
2. Read `docs/integration/member-3-backend-testing.md` (contract tests, authorization matrix, validation, security).
3. Work against your local backend with Swagger or a replayable HTTP tool (for example a Postman collection); keep
   tokens and passwords in tool variables, never in committed files.
4. Test data: the bootstrap admin (§3.3), staff created with `POST /api/v1/users`, patients registered with
   `POST /api/v1/auth/register` and verified through Mailpit. Synthetic data only.
5. Some cases need a configured service: online payment needs Stripe test keys, phone verification needs the Firebase
   service-account file (see Member 4). Mark those cases "blocked: not configured" until then.

You do not need the frontend running.

### Member 4 — integration, Docker, Metabase, acceptance

1. §1–§7.
2. Read `docs/integration/member-4-integration-testing.md`.
3. **Metabase** (optional service, open-source edition, pinned):
   ```powershell
   cd backend
   docker compose -f docker-compose.dev.yml --env-file .env --profile metabase up -d     # http://127.0.0.1:3000
   ```
   Then follow `backend/docs/reporting.md` §3 (settings, connections, per-person accounts) and §5 (configuration
   check). The backend's reporting views are created by migration V25 automatically. The guided Metabase set-up was
   verified on the owner's machine, not on a fresh clone.
4. **Stripe test mode** (only for payment scenarios): your own Stripe test account or test keys shared privately by the
   owner, then `backend/docs/external-services.md` §5 (keys in `application-local.yml`, Stripe CLI forwarding to
   `http://localhost:8080/api/v1/payments/stripe/webhook`). **Not verified** on a fresh clone.
5. **Firebase** (only for phone verification): the service-account file goes to `backend\secrets\` (git-ignored) and its
   path into `app.firebase.credentials-file`; the frontend needs the public Web settings `VITE_FIREBASE_*`. See
   `backend/docs/external-services.md` §2. **Not verified** on a fresh clone. The file is a secret: obtain it privately
   from the owner, never through Git.
6. End-to-end tests start once Member 2 has connected the frontend (G-01–G-05).

---

## 9. Known obstacles to a fresh set-up

| # | Obstacle | Effect | What to do |
|---|---|---|---|
| 1 | The repository is private | Clone fails | Owner invites each member as collaborator |
| 2 | Phase 7 is only on `phase-7-reporting` | `main` lacks reporting, the 24-hour patient cancellation and the integration documents | Check out `phase-7-reporting` until the pull request is merged |
| 3 | The local configuration template keeps Firebase and Stripe placeholders | Backend refuses to start | Comment out those lines (§3.3) unless you have the credentials |
| 4 | The frontend is not yet connected to this backend | Only mock mode works | Member 2, G-01–G-05 |
| 5 | Unquoted `-Dspring-boot.run.profiles=dev,local` in PowerShell | "Unknown lifecycle phase" | Keep the quotes (§4) |
| 6 | `frontend/README.md` mentions `launch/Start app.bat`, Ollama and an assistant backend | They do not exist in this repository | Ignore those instructions; use §5 |
| 7 | Docker Desktop not running | Database does not start; backend tests fail | Start Docker Desktop first |
| 8 | Ports 5433, 1025, 8025, 8080, 5173, 3000 already used | Start-up fails | Free the port (5173 is strict: Vite will not pick another one) |

Not verified in this guide: macOS/Linux commands, JDK distributions other than Oracle JDK 25, Node versions other than
26, the Stripe and Firebase flows, and the Metabase guided set-up on a fresh laptop.
