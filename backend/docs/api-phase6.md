# API reference: Phase 6 (billing and payments)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile). Conventions and errors:
`api-conventions.md`. Earlier phases: `api-phase1.md` … `api-phase5.md`. Design: `project-reference/phase-6-approved-plan.md`.

## What changes for the frontend

1. **Everything is in TND.** Amounts in JSON are **decimal strings with exact scale**: TND with 3 decimals (`"120.000"`),
   USD with 2 (`"120.00"`, staff views of online payments only). Never parse them as floating-point numbers for
   arithmetic; display them as received (or format the string). Inputs accept at most 3 decimals (`"45"`, `"45.5"`,
   `"45.500"`); anything else is 400 `INVALID_AMOUNT`.
2. **Who sees what.**
   * Secretaries: invoices (create, edit drafts, issue, cancel), desk payments, PDFs, receipts, alerts, CSV export.
   * Admins: **no invoice access** (403 on `/invoices/**` and the PDFs). They manage the price list, see the payments
     ledger and the alerts as metadata (invoice number, patient file number; no names), correct desk payments, resolve
     alerts and export the CSV.
   * Patients: their own issued invoices, PDFs and receipts, and the "Payer en ligne" button.
   * Doctors: nothing (403 everywhere).
3. **Invoice lifecycle**: `DRAFT` → `ISSUED` → `PAID`, or `CANCELLED` while nothing is paid. "Partially paid" is not a
   status: use `paymentState` (`UNPAID`, `PARTIALLY_PAID`, `PAID`). Drafts have no number and are never shown to
   patients. An issued invoice's lines and amounts can no longer change.
4. **Online payment (Stripe Checkout, test mode)**: no extra screen, warning or checkbox. Stripe's page shows the same
   number in **USD** (120.000 TND → 120.00 USD); the application shows TND everywhere.
5. **Practice settings** (`/api/v1/settings`, admin only, unchanged otherwise) gain `practiceTaxId` (≤ 50) and
   `invoiceFooter` (≤ 500, plain text). `PUT` replaces every value: send all five fields, a missing one is cleared.

## Patient flow: "Payer en ligne"

1. `GET /patients/me/invoices/{id}`: show the balance and the button only when `onlinePaymentAvailable` is `true`.
   Otherwise `onlinePaymentUnavailableReason` says why:
   * `BELOW_MINIMUM`: balance under 0.500 TND; `NOT_CENT_EXACT`: the balance is not a multiple of 0.010 TND. Show
     "à régler au cabinet".
   * `PAYMENT_UNDER_REVIEW`: a payment on this invoice is being checked by the practice.
2. Click: `POST /patients/me/invoices/{id}/checkout` → `{ "checkoutUrl": "https://checkout.stripe.com/..." }`.
   Redirect the browser to that URL (`window.location.assign`). A double click returns the same URL.
3. Stripe sends the patient back to:
   * `{APP_FRONTEND_BASE_URL}/patient/invoices/{invoiceId}?checkout=success`;
   * or `…?checkout=cancel` if the patient gave up.
   
   This route must exist in the frontend.
4. On that page, reload the invoice. **The redirect proves nothing**: only the server's webhook credits the payment,
   usually within seconds. After `?checkout=success` only, while the invoice is unchanged, show "paiement en cours de
   vérification" and reload every few seconds for a limited time. `paymentInProgress` alone does not prove a payment: it
   is `true` while any attempt is not closed, including one the patient abandoned (`?checkout=cancel` or a closed tab).
   Keep the button while `onlinePaymentAvailable` is `true`: step 2 returns the same session while it can still be used.
5. If step 2 answers **409 `ONLINE_PAYMENT_IN_PROGRESS`**, an earlier attempt is still being verified: show the same
   message and retry after the number of seconds in the `Retry-After` header (exposed through CORS). 503
   `PAYMENT_PROVIDER_UNAVAILABLE`: show "paiement en ligne indisponible, réessayez plus tard". 409
   `PAYMENT_ALERT_UNRESOLVED`: show "paiement en cours de vérification par le cabinet".

## Endpoints (base `/api/v1`)

| Method and path | Who | Result |
|---|---|---|
| `GET /billing/items?active=` | SECRETARY, ADMIN | `ItemView[]` (`id, label, unitPrice, active, updatedAt`) |
| `POST /billing/items` | ADMIN | `{label, unitPrice, active?}` → 201 `ItemView` |
| `PUT /billing/items/{id}` | ADMIN | same body → `ItemView` (deactivate with `active: false`; no deletion) |
| `POST /invoices` | SECRETARY | `{appointmentId, lines:[{itemId, quantity, unitPrice?}]}` → 201 `InvoiceDetail` (`DRAFT`). The appointment must be `TERMINE`. `unitPrice` overrides the price list for this line. |
| `PUT /invoices/{id}` | SECRETARY | `{lines:[…]}` replaces all lines of a draft → `InvoiceDetail` |
| `POST /invoices/{id}/issue` | SECRETARY | → `InvoiceDetail` with `number` (`F-2026-000123`) and `issuedAt` |
| `POST /invoices/{id}/cancel` | SECRETARY | `{reason}` → `InvoiceDetail`. Discards a draft, or cancels an issued invoice without payment (it keeps its number). |
| `GET /invoices?status=&paymentState=&patientId=&from=&to=&alert=&page=&size=` | SECRETARY | page of `InvoiceListItem`, newest first; `from`/`to` are dates (service date) |
| `GET /invoices/{id}` | SECRETARY | `InvoiceDetail`: lines, payments (with corrections), online attempts, alerts |
| `GET /invoices/{id}/pdf` | SECRETARY | PDF (drafts: "BROUILLON" watermark; cancelled: "ANNULÉE") |
| `POST /invoices/{id}/payments` | SECRETARY | header **`Idempotency-Key: <UUID>`** (one new UUID per form submission, reused on retry); body `{method, amount, paidAt?, reference?}` → 201 `PaymentView`; **200** with the first result if the key was already used |
| `GET /payments/{id}/receipt` | SECRETARY | receipt PDF |
| `GET /billing/payments?invoiceNumber=&from=&to=&method=&status=&page=&size=` | ADMIN | page of `LedgerEntry` (metadata only) |
| `POST /payments/{id}/corrections` | ADMIN | `{reason}` → 201 `PaymentView` (status `CORRECTED`); desk payments only |
| `GET /billing/alerts?resolved=` | SECRETARY, ADMIN | `AlertView[]`, newest first |
| `POST /billing/alerts/{id}/resolve` | ADMIN | `{note}` → `AlertView` |
| `GET /billing/export?type=INVOICES\|PAYMENTS&from=&to=` | SECRETARY, ADMIN | CSV download (UTF-8 with BOM, `;`), period ≤ 366 days |
| `GET /patients/me/invoices` | PATIENT | `PatientInvoiceListItem[]` (issued, paid and cancelled invoices) |
| `GET /patients/me/invoices/{id}` | PATIENT | `PatientInvoiceView` (lines, payments in TND, `onlinePaymentAvailable`, `paymentInProgress`) |
| `GET /patients/me/invoices/{id}/pdf` | PATIENT | invoice PDF |
| `GET /patients/me/payments/{id}/receipt` | PATIENT | receipt PDF |
| `POST /patients/me/invoices/{id}/checkout` | PATIENT | `{checkoutUrl}` |
| `POST /payments/stripe/webhook` | Stripe only | signature required; not for the frontend |

Desk payment `method`: `CASH`, `CHEQUE`, `CARD_TERMINAL` (the practice's own card terminal), `BANK_TRANSFER`. Online
payments appear as `STRIPE_CHECKOUT`. `paidAt` defaults to now; it cannot be in the future or before the issue date.

**`reference` must never contain a card number**: label the field "N° de chèque / référence du virement (jamais de
numéro de carte)". Values that look like a card number are refused with 400 `CARD_NUMBER_NOT_ALLOWED`.

All PDFs and the CSV are downloads (`Content-Disposition: attachment`); fetch them with the `Authorization` header and
save the blob.

Errors that block an operation while something is pending:
* desk payment, cancellation and online payment return **409 `ONLINE_PAYMENT_IN_PROGRESS`** (with `Retry-After`)
  while an online attempt cannot yet be proven closed. This normally lasts seconds; it can last up to about 50 minutes
  after a Stripe incident.
* they return **409 `PAYMENT_ALERT_UNRESOLVED`** while an admin has not resolved an alert on the invoice.

Show these to secretaries as "paiement en ligne en cours de vérification, réessayez dans … minutes" and "alerte de
paiement à traiter par l'administrateur".

## Error codes (new)

See `api-conventions.md` ("Phase 6"). `onlinePaymentAvailable` reasons: `BELOW_MINIMUM`, `NOT_CENT_EXACT`,
`PAYMENT_UNDER_REVIEW`; the 409 `ONLINE_PAYMENT_NOT_AVAILABLE` body carries the same value in `reason`.
