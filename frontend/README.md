# Frontend

React 19 + Vite + TypeScript, FullCalendar (Africa/Tunis time zone through the Luxon plugin), no UI framework (one
stylesheet with design tokens). The interface is in French, English and German. It talks only to the backend of this repository
(`/api/v1`); there is no mock mode.

## Start

Everything at once (Windows): `.\start.ps1` at the repository root (see the root `README.md`). By hand:

Prerequisites: Node.js 22+ and the backend running (see `backend/README.md`:
`..\mvnw.cmd spring-boot:run "-Dspring-boot.run.profiles=dev,local"`, port 8080, CORS allowing `http://localhost:5173`).

```powershell
cd frontend
copy .env.example .env.local   # then fill in the values (never committed)
npm ci
npm run dev          # http://localhost:5173
npm test             # unit and component tests (Vitest + Testing Library)
npm run typecheck
npm run build        # production bundle in dist/
```

## Configuration (`.env.local`, see `.env.example`)

Every `VITE_*` value is compiled into the JavaScript bundle: never put a secret there.

| Variable | Use |
|---|---|
| `VITE_API_URL` | Backend origin, default `http://localhost:8080`. Every call goes to `${VITE_API_URL}/api/v1`. |
| `VITE_PRACTICE_PHONE` | Practice phone shown to patients when they must call (after the 24-hour cancellation limit, to move an appointment). Decision B-03. Empty = the sentences are shown without a number. |
| `VITE_METABASE_URL` | Metabase address: the administrator's statistics page links to it in a new tab (decision D1). Empty = no link. |
| `VITE_ASSISTANT_ENABLED` | `true` shows the AI help button (every page) and the statistics assistant (doctor and admin dashboards, "Assistant statistiques" menu). Needs the backend assistant on (`backend/docs/assistant.md`). Default `false`: nothing is shown. |
| `VITE_FIREBASE_*` | Firebase Web SDK settings (public identifiers) for the verification of the account phone by SMS. Same Firebase project as the backend. |

## How it works

* **Session** (`services/session.ts`): `{accessToken, expiresAt, user}` in `sessionStorage`; no refresh token, no
  cookie. On page load `GET /users/me` checks it. Any 401 ends the session and opens the login page; a
  403 `PASSWORD_CHANGE_REQUIRED` (or `user.mustChangePassword`) opens `/account/password`.
* **HTTP** (`services/http.ts`): Bearer token, JSON, problem+json errors turned into `ApiError` (`code`, field messages
  from the `errors` array, the raw body for special fields, `Retry-After`). Only the headers allowed by the backend
  CORS are sent (`Authorization`, `Content-Type`, `Accept`, `Idempotency-Key`).
* **Messages** (`services/errors.ts`): one mapping from the stable `code` to a message for every screen.
* **API modules** (`services/api/*.ts`): one function per backend endpoint, grouped by area (account, people,
  scheduling, medical, billing).
* **Downloads** (`services/download.ts`): PDFs, receipts, documents and CSV are fetched with the Authorization header and
  saved from a blob; the token never appears in a URL.
* **Languages** (`i18n/`): French, English, German, chosen with the menu in the headers and kept in this browser
  (`localStorage` `cabinet.lang`). The French text is the key: `t("Mes rendez-vous")` returns it from `en.ts` / `de.ts`,
  or unchanged in French or when a translation is missing; `{name}` placeholders are filled by `t(text, { name })`.
  Dates, numbers and amounts follow the language (`getLocale()`); the time zone stays Africa/Tunis. A new screen text
  needs its entry in `en.ts` and `de.ts`.
* **Appearance** (`styles/app.css`, `theme.ts`): every colour is a token of `:root`; the dark theme only gives those tokens other
  values (`:root[data-theme="dark"]`), so never write a colour in a component. It follows the system setting until the
  header button is used; the choice stays in this browser (`localStorage` `cabinet.theme`, applied by `index.html` before the
  first paint). The font (Manrope, OFL) is bundled: no request to a font service.
* **Money**: decimal strings as received (`"120.500"`), formatted without converting to a number; inputs accept at
  most 3 decimals.
* **Times**: instants are sent with their `+01:00` offset (`toInstantParam`) and always displayed in Africa/Tunis,
  whatever the computer's time zone.

## Screens by role

| Role | Screens |
|---|---|
| Patient | Home, booking (slots of a doctor), my appointments (cancellation until 24 h before, after a confirmation), my health record (history, finalized consultations without clinical notes, prescriptions, documents with upload, who accessed my record), my invoices (online payment with Stripe, PDF, receipts), my statistics, my contact details, my account |
| Doctor | Home (today), agenda, my patients, patient file (appointments, history entries, consultations draft → finalize → addenda, prescriptions, documents), working hours and absences, statistics, my account |
| Secretary | Home (today, failed e-mails, payment alerts), agenda (all doctors), patient files (create with consent, duplicates, archive), working hours and absences of any doctor, e-mail follow-up (resend), invoices (from a completed appointment, issue, desk payments, PDF, receipts, alerts, CSV), statistics, my account |
| Administrator | Staff accounts and roles, doctor settings, assignments, account-link queue, audit log, practice settings, price list, payments ledger and corrections, payment alerts, billing CSV, practice statistics and their CSV, my account |

Hiding a menu is never the protection: the backend checks every request.

## Folder structure

```
src/
  components/   shared UI (ui.tsx), SlotPicker, PhoneVerification, DocumentUpload, PendingProfile, staff/ (appointment, booking, patient picker)
  contexts/     AuthContext (session), ToastContext
  hooks/        useAsync, usePaged, useNow
  i18n/         en.ts and de.ts (keyed by the French text), labels.ts (labels of the backend enums)
  layouts/      AppLayout (staff), PortalLayout (public site and patient portal)
  pages/        public/, account/, patient/, staff/, admin/, statistics/
  routes/       AppRoutes, guards (navigation only)
  services/     http, session, errors, download, phoneAuth, api/ (one module per backend area)
  styles/       app.css (design tokens and components)
  types/        domain.ts (shapes of the backend API)
  utils/        format.ts (dates in Africa/Tunis, money strings, phone and password rules, 24-hour rule)
  test/         unit and component tests
```

## References

* Backend contract: `backend/docs/api-conventions.md`, `auth.md`, `api-phase1.md` … `api-phase7.md`, and the Swagger UI
  of the backend (`http://localhost:8080/swagger-ui.html`, `dev` profile). See `docs/API-CONTRACT.md`.
* Remediation plan and status: `docs/integration/member-2-frontend-remediation.md`, `frontend/docs/REMEDIATION-STATUS.md`.
