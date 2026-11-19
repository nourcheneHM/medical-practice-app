# Phase 6 plan: billing and payments (APPROVED)

Approved on 19 nov. 2026 as revision 8. Implementation follows this document; any deviation or
implementation choice is recorded in `docs/decisions.md` ("Phase 6"). The history of the proposal follows.

Proposed 19 nov. 2026; revision 4 corrected admin access, lock ordering, webhook timing, draft lines, numbering and CSV
corrections; revision 5 corrected Checkout Session expiry and recovery; revision 6 (same day) removes every reliance on the
client-side HTTP timeout and re-establishes the blocking limit on Stripe-enforced facts (§9.2, §9.3–§9.6, §9.9, §18, §22);
revision 7 (same day) makes expiry-based closing depend on Stripe's `Date` header only, with no server-clock fallback;
revision 8 (same day) blocks invoices with uncredited Stripe payments until an admin resolves the alert, requires a
complete list operation for the not-found rule, and marks the two new practice settings as an admin-only extension.
Nothing is implemented, no dependency is added and no Stripe call or resource is made until this plan is explicitly
approved.

Sources: project brief §5 (refunds, payment opt-out, mock gateway removed), §6 (roles), §7 (security principles), §10 Phase 6
(invoices, PDF, payments, Stripe test mode, payment status, financial calculations, exports; no card data; no mock gateway;
no refunds; no opt-out; configurable currency, no hardcoded default); `decisions.md` ("Billing", Phases 0–5 and the
deadlock fix); the decisions of 19 nov. 2026 (§20); Stripe API reference (19 nov. 2026): Checkout Session `expires_at`
"anywhere from 30 minutes to 24 hours after Checkout Session creation"; expire "when it is in one of these statuses:
open", after which "a customer can't complete" it; list filters `created` and `status` (no metadata filter); idempotency
(v1): results saved only once endpoint execution begins (including 500 errors), not on validation failure or concurrent
conflict, keys prunable after 24 hours, parameters compared on reuse; amounts in minor units; USD 0.50 minimum; account
countries (stripe.com/global, Tunisia not among them). The cahier des charges is not in the repository.

---

## 1. Scope

**In scope**
* Price list in TND managed by admins.
* One invoice per completed appointment, created by a secretary: `DRAFT → ISSUED → PAID`, or `CANCELLED` while nothing is
  paid. Gapless yearly numbers, immutable issued content, price snapshots.
* Desk payments (cash, cheque, card terminal, bank transfer), partial and multiple, recorded by secretaries.
* Online payments with Stripe Checkout, **test mode only**, charged in **USD with the same numerical amount** as the TND
  balance (nominal 1:1, `NOMINAL_1_TO_1`), confirmed only by verified webhooks, credited in TND.
* Admin billing administration: price list, payment corrections (mandatory reason, append-only, audited), resolution of
  flagged Stripe payments, CSV export — **without access to invoices themselves** (§4).
* PDF invoices and payment receipts (Apache PDFBox), TND only.
* CSV export for the accountant (file number only, reconciliation data, corrected payments identifiable,
  formula-injection safe).
* Audit of issuance, cancellation, payments, webhook outcomes, corrections, alert resolutions and exports.

**Out of scope** (not to be reintroduced): refunds and credit notes, Stripe refund API calls, payment opt-out, a mock
gateway, any card data, exchange-rate conversion or rate APIs, taxes/VAT computation, invented legal wording, billing
e-mails or SMS (Phase 5 untouched), insurers/third-party payers, instalment plans, Stripe fees and payouts accounting,
statistics and Metabase exposure (Phase 7), Stripe live mode, a currency disclosure screen or extra confirmation step.

## 2. Principles

1. **TND everywhere** in the application: prices, invoices, payments, balances, PDFs, receipts, screens, CSV.
2. **Exact money**: every TND amount is a `BIGINT` number of **millimes** (ISO 4217: 3 decimals); every USD amount is a
   `BIGINT` number of **cents**. Java uses `long` and a small `Money`/`Millimes` value type; parsing and formatting go
   through `BigDecimal` with exact scale (no rounding mode allowed to round); **no `float`/`double` anywhere**.
3. **Nominal 1:1 for Stripe, never conversion**: `usdCents = millimes / 10`, allowed **only if** `millimes % 10 == 0`.
   An amount that is not an exact number of cents is never rounded and never sent to Stripe: it can be paid at the desk.
4. **No medical data** in any billing data, PDF, CSV, log or API response: a service label (e.g. "Consultation"), the
   appointment date and the doctor only. Secretaries and admins keep no access to medical data (Phases 2–4 unchanged).
5. **Immutable history**: issued invoice content and lines, payments, corrections, webhook records and billing history
   are append-only (privileges + triggers, as for medical data). Mistakes are fixed by new rows, never by overwriting.
   The only deletions allowed are lines of a **draft** invoice (§6.5).
6. **The server decides every amount**; a redirect or frontend callback is never proof of payment; only a verified
   Stripe webhook credits an online payment.
7. **No desk payment, cancellation or new Checkout attempt while an earlier attempt of the invoice could still produce a
   payable session, or is paid but not yet credited**: every attempt must first be proven closed (§9.6), and no unresolved
   payment alert may remain on the invoice (§9.8). An HTTP timeout or an unanswered request is never treated as proof of
   anything.
8. **Test mode only**: live keys refused at startup, live events refused at the webhook.
9. **No secrets, card data or unnecessary payloads in logs** (ids, statuses and error types only).
10. **One lock order** for all billing transactions (§17); no transaction is open during a Stripe call.

## 3. Currency rules

| Rule | Value |
|---|---|
| Application currency | `TND`, from `APP_BILLING_CURRENCY` (must be `TND` in this phase; anything else stops startup with a clear message; empty → billing endpoints answer 503 `BILLING_NOT_CONFIGURED`) |
| Stripe currency | `usd`, fixed in code for this phase (not a setting, to avoid a misconfigured mapping) |
| Mapping | `NOMINAL_1_TO_1`: 120.000 TND → 120.00 USD (`amount = 12000`, `currency = usd`) |
| Online payment allowed when | balance ≥ 500 millimes (0.50 USD Stripe minimum) **and** balance % 10 = 0 |
| Otherwise | 409 `ONLINE_PAYMENT_NOT_AVAILABLE` with reason `BELOW_MINIMUM` or `NOT_CENT_EXACT`; the patient pays at the desk |
| Stored per online payment | TND credited (`amount`, `currency=TND`), USD charged as reported by Stripe (`provider_amount`, `provider_currency=USD`), `conversion_rule=NOMINAL_1_TO_1` |

Prices, invoice lines and desk payments may use any whole number of millimes; only online payment requires a cent-exact
balance. (The price list UI may recommend 0.010 TND multiples; this is not enforced.)

## 4. Roles and permissions (backend-enforced)

Two kinds of access are distinguished:
* **Invoice access** — the invoice as a document and its details: patient name, appointment, doctor, lines, PDFs,
  receipts, full payment history. **Secretaries only** (and the patient for their own invoices).
* **Billing administration** — the admin's tasks, done on **financial metadata only**, identified by invoice number and
  patient file number (the same level of data as the CSV export): no patient name, no appointment, no doctor, no lines,
  no PDF or receipt.

| Capability | Patient | Secretary | Doctor | Admin |
|---|---|---|---|---|
| Price list: read | – | ✓ | – | ✓ |
| Price list: create, update, deactivate | – | – | – | ✓ |
| Create/edit/issue/cancel invoices | – | ✓ | – | – |
| Record desk payments | – | ✓ | – | – |
| Invoice access: invoices, lines, payments, receipts, PDFs, attempts | own invoices only | ✓ | – | **–** |
| Billing administration views: payments ledger, alerts (metadata only) | – | ✓ (alerts) | – | ✓ |
| Payment corrections; alert resolution | – | – | – | ✓ |
| Practice settings, including the new `practice_tax_id` and `invoice_footer` (§13) | – | – | – | ✓ |
| CSV export (file number only) | – | ✓ | – | ✓ |
| Start online payment | own outstanding issued invoices | – | – | – |

* This keeps the earlier decision "doctors and admins have no invoice access": admins get only what their
  administrative tasks need. Note: revision 3's instruction "Admin: view billing" is interpreted as
  these metadata-only administration views, not as invoice access.
* Method security (`@PreAuthorize`) on controllers **and** service-level checks; doctors get 403 on every billing
  endpoint; admins get 403 on invoice endpoints; patients get 404 for invoices that are not theirs (existence not
  revealed), 409 `PATIENT_PROFILE_PENDING` while pending (Phase 2 rule). Patients never see drafts.
* Billing responses contain no medical data and no staff contact details.

## 5. Price list

`billing_item`: `id`, `label` (≤ 100, administrative wording only), `unit_price` (millimes, > 0), `active`, created/updated
by and at, `version`. Admins create, update and deactivate items (no deletion). Changing a price never affects existing
invoices (lines keep a snapshot, §6.1).

## 6. Invoices

### 6.1 Content

* `invoice`: patient, appointment, doctor, service date (appointment start, Africa/Tunis), currency `TND`, `status`,
  `number`, `issued_at`, `total` (millimes), `paid_total` (millimes, maintained transactionally, excludes corrected
  payments), `alert_flag`, cancel metadata, and at issue time a **snapshot** of: patient full name and file number, doctor
  name, practice name, address, phone, tax identifier and invoice footer (§13). Balance = `total − paid_total`.
* `invoice_line`: `item_id` (nullable reference), `label`, `quantity` (1–99), `unit_price`, `line_total`
  (`quantity × unit_price`, computed by the server). Label and unit price are **copied** from the price list when the line is
  added (price snapshot); a secretary may change the unit price of a draft line.
* `invoice_event`: append-only lifecycle history (CREATED, LINES_REPLACED, ISSUED, CANCELLED, PAYMENT_RECORDED,
  PAYMENT_CORRECTED, PAID, REOPENED_BY_CORRECTION, CHECKOUT_CREATED, CHECKOUT_CLOSED, ALERT_RAISED, ALERT_RESOLVED),
  actor, time.

### 6.2 Lifecycle

| Status | Patient sees | Allowed |
|---|---|---|
| `DRAFT` (no number) | no | replace lines; issue; cancel (discard) |
| `ISSUED` (numbered, content frozen) | yes, with balance | desk payment; online payment; cancel only if `paid_total = 0`, every Checkout attempt is proven closed (§9.6) and no payment alert is unresolved (§9.8) |
| `PAID` (balance 0) | yes | none, except an admin correction (§8) which returns it to `ISSUED` |
| `CANCELLED` | yes if it had been issued; never if discarded as a draft | none; kept forever |

* Created by a secretary for an appointment with status `TERMINE`; **one non-cancelled invoice per appointment**
  (partial unique index). The patient's profile may be archived (billing must still be possible).
* "Partially paid" is not a separate status: it is `ISSUED` with `0 < paid_total < total`, exposed as
  `paymentState = UNPAID | PARTIALLY_PAID | PAID` in views.
* Issue requires at least one line and `total > 0`. Cancellation requires a reason (≤ 500).
* No cancellation once any payment is received (corrected payments do not count as received; §8).

### 6.3 Numbering

`F-<year>-<6 digits>`, year of the issue date in Africa/Tunis. `invoice_number_counter(year PK, last_value)`: the issuing
transaction (invoice row already locked, §17) runs `INSERT … ON CONFLICT (year) DO UPDATE SET last_value = last_value + 1
RETURNING last_value`, which locks the year row until commit: concurrent issues are serialised, a rolled-back issue rolls
the counter back, so numbers are **gapless and unique**. Drafts never take a number; discarded drafts leave no gap.

### 6.4 Number and issue constraints

* `number` UNIQUE; `number IS NULL` ⇔ `issued_at IS NULL` ⇔ the invoice was **never issued**.
* `DRAFT` ⇒ `number IS NULL`; `ISSUED` and `PAID` ⇒ `number IS NOT NULL`; `CANCELLED` ⇒ either: **an issued invoice that
  is cancelled keeps its number** (and `issued_at`); a draft discarded by cancellation never had one.
* A trigger forbids changing or clearing `number` and `issued_at` once set.

### 6.5 Immutability and draft lines

* Trigger on `invoice`: once `status <> 'DRAFT'`, content and snapshot columns cannot change; only `status`,
  `paid_total`, `alert_flag`, cancellation columns, `updated_at` and `version` may change, and only along allowed
  transitions (`DRAFT→ISSUED|CANCELLED`, `ISSUED→PAID|CANCELLED`, `PAID→ISSUED` by correction).
* **Draft line replacement** (`PUT /invoices/{id}`): in one transaction, the invoice row is locked and must be `DRAFT`, its
  lines are deleted and the new lines inserted, an `invoice_event` LINES_REPLACED is written.
* **Least privilege**: `cabinet_app` gets `DELETE` on **`invoice_line` only** — the single DELETE privilege on billing
  tables — and a trigger on `invoice_line` refuses INSERT, UPDATE and DELETE unless the parent invoice is `DRAFT` (checked
  on the locked parent row). TRUNCATE stays revoked everywhere. Lines of issued, paid or cancelled invoices can therefore
  never be removed or changed, even by a bug or SQL injection running as `cabinet_app` (tested).

## 7. Desk payments

Recorded by a secretary on an `ISSUED` invoice: method `CASH`, `CHEQUE`, `CARD_TERMINAL` or `BANK_TRANSFER`; amount in
millimes (> 0, ≤ balance); `paid_at` (defaults to now, not in the future, not before the issue date); optional `reference`
(≤ 100: cheque number, transfer reference; labelled "do not enter card numbers"; the API rejects values that look like a
card number: 13–19 digits passing the Luhn check); `recorded_by`. Multiple and partial payments allowed.

Steps (lock order §17):
1. **Close online attempts** (§9.6): every non-final Checkout attempt of the invoice must be proven closed, and the invoice
   must have no unresolved payment alert (otherwise 409 `PAYMENT_ALERT_UNRESOLVED`, §9.8). Outcomes: all closed → continue; an attempt completed (paid, webhook pending) or not yet provably closed → 409
   `ONLINE_PAYMENT_IN_PROGRESS` with `Retry-After`; Stripe unreachable while an attempt needs confirmation → 503
   `PAYMENT_PROVIDER_UNAVAILABLE`. Invoices without unresolved attempts never call Stripe.
2. Transaction: lock the **invoice** row → check `ISSUED`, no non-final attempt (re-checked under the lock: one created
   meanwhile → 409 `ONLINE_PAYMENT_IN_PROGRESS`), `amount ≤ total − paid_total` → insert payment → update `paid_total`
   (`PAID` when 0) → history, audit.
* **Overpayment impossible**: the check under the invoice lock and a CHECK `paid_total <= total`.
* **Duplicate submissions**: required `Idempotency-Key` header (UUID); UNIQUE (`invoice_id`, `client_request_id`); a
  repeated key returns the first result (200).
* Each payment stores `balance_after` (for the receipt).

## 8. Corrections (admin only)

A correction cancels the effect of one **desk** payment recorded in error (wrong amount, method, invoice):
`payment_correction(id, payment_id UNIQUE, reason NOT NULL ≤ 500, corrected_by, corrected_at)`. Transaction: lock the
**invoice** row → check the payment is a desk payment and not yet corrected → insert the correction → `paid_total −=
amount`; `PAID → ISSUED` if needed → history, audit. The original payment row is never changed or deleted; views and the
CSV show it as `CORRECTED` (§11). The secretary then records the right payment. A correction moves no money and is not a
refund.

The admin finds the payment through the **payments ledger** (§16: invoice number, patient file number, date, method,
amount, reference, status — no patient name, no invoice document). Stripe payments cannot be corrected in the application
(they reflect money actually charged by Stripe); flagged Stripe situations are resolved by an admin with a mandatory note,
without crediting (§9.8).

## 9. Online payments (Stripe Checkout, USD, test mode)

### 9.1 Patient flow (no extra step)

1. The patient sees the invoice and balance in TND and clicks **Payer en ligne** (shown only when online payment is
   allowed, §3; the invoice view carries `onlinePaymentAvailable` and, if not, the reason).
2. `POST /patients/me/invoices/{id}/checkout` → the backend reuses, recovers or creates a Checkout Session for the same
   numerical amount in USD and returns `{checkoutUrl}`.
3. The frontend redirects straight to Stripe Checkout (Stripe displays USD).
4. Stripe redirects back to the frontend (`success_url` / `cancel_url`); the page reloads the invoice and shows the status
   and balance **in TND**. Until the webhook is processed it shows the unchanged balance with "paiement en cours de
   vérification" if an attempt is not final.
No disclosure screen, warning, checkbox, confirmation or consent record is added. In the rare case where a previous
attempt is not yet provably closed, step 2 answers 409 `ONLINE_PAYMENT_IN_PROGRESS` with `Retry-After` and the frontend
shows the same "paiement en cours de vérification" state.

### 9.2 Timing: what is controlled, what is proven

**What the client timeout does not tell us.** When an HTTP call to Stripe times out, is cut, or gets no answer, the request
may still be in transit, queued, or executing at Stripe, and may create a session later. The plan therefore **never**
infers anything from a timeout, an unanswered request or the passage of time on the server's clock.

**What is fixed per attempt.** For an attempt created at `T0` (server clock), the row stores `expires_at = T0 + 40 min` as
an absolute Unix timestamp. Every create request ever sent for that attempt carries the **same idempotency key and the
same parameters, including this same absolute `expires_at`** (Stripe compares parameters on reuse of a key, so no request
with this key can carry another value). Consequently **every session that can ever exist for this attempt has this
`expires_at`**, whenever and however it is created.

**Two Stripe-enforced facts** (Stripe API reference, quoted in Sources):
* **F1 — no late creation**: Stripe accepts `expires_at` only if it is at least 30 minutes after the session's creation. A
  request that Stripe processes later than `expires_at − 30 min` (Stripe's clock) is rejected with a validation error and
  creates nothing. This rejection is not saved under the idempotency key.
* **F2 — no payment after expiry**: once a session has expired, "a customer can't complete" it. A session with this
  `expires_at` can therefore never be paid after `expires_at` (Stripe's clock), whatever happened before.

F2 alone bounds the risk: **after `expires_at`, no session of the attempt can be paid, even one created late by a delayed
request** (F1 additionally says such a late creation is refused). Neither fact depends on the client timeout.

| Constant | Value | Role |
|---|---|---|
| `T0` | — | `created_at` of the attempt row (Tx A), server clock |
| `expires_at` | `T0 + 40 min` | fixed, absolute, sent identically in every request of the attempt |
| `SEND_WINDOW` | `T0 + 5 min` (`send_deadline`) | the application **starts** create requests (first send or identical resend) only before this time; it is a margin for validity, not a proof of anything |
| `GRACE` | 10 min | after `expires_at`: time for a session completed just before expiry to be visible in Stripe's list and for its webhook to arrive |
| `REUSE_MIN` | 10 min | an `OPEN` session is reused only if it expires more than 10 min later |
| HTTP timeout | 30 s, SDK network retries disabled | limits how long a request thread waits; **not** used as evidence |

Why `SEND_WINDOW` keeps requests valid in normal conditions: a request started before `T0 + 5 min` and delivered promptly
gets about 35 minutes of validity, above Stripe's 30-minute minimum; a request delayed so much (or a clock so skewed) that
fewer than 30 minutes remain is simply **rejected by Stripe** (F1) — the request creates nothing, which is safe, and the
attempt is resolved by the rules below. The server must be NTP-synchronised (deployment note §14) so that this normal case
is the usual one; correctness does not depend on it, because closing decisions use **Stripe's clock** (§9.5).

**Stripe's clock.** Every decision that closes an unresolved attempt because of expiry compares `expires_at + GRACE` with
**Stripe's** current time `now_S`, taken from the HTTP `Date` header of the Stripe response on which the decision is based
(the list response of §9.5; exposed by the SDK's last-response object — to be verified at implementation). **The server
clock is never used for such a decision, with or without a margin**: if the `Date` header is missing or unparsable, the
attempt is **not** closed; it stays non-final and blocked, and the decision is retried at the next request or sweep, when a
Stripe response with a usable `Date` header is available. (No server-clock margin can be proven safe, since the server
clock may be ahead of Stripe's by an unknown amount.) The server clock is still used for `T0`, `send_deadline` and
`Retry-After` estimates, which do not close anything.

### 9.3 Local attempt record

`stripe_checkout_session` (one row per attempt; id generated by the application):
`id`, `invoice_id`, `status`, `expected_amount` (millimes), `expected_provider_amount` (cents), `conversion_rule`,
`created_at` (`T0`), `send_deadline` (`T0 + 5 min`), `expires_at` (`T0 + 40 min`), `stripe_idempotency_key` (= `id`),
`sends_started`, `sends_answered`, `last_send_outcome`, `stripe_session_id` (NULL until known), `stripe_created_at`,
`checkout_url`, `credited`, `closed_by` (`STRIPE_EXPIRE`, `STRIPE_RETRIEVE`, `STRIPE_LIST`, `WEBHOOK`, `ALL_SENDS_REJECTED`),
`updated_at`.

`sends_started` is incremented and committed **before** each create request is sent; `sends_answered` is incremented when
an HTTP response is received. `sends_started > sends_answered` therefore means "some request of this attempt may still be
in transit or executing at Stripe".

| Status | Meaning | Final? |
|---|---|---|
| `CREATING` | create request(s) sent or about to be sent; outcome not yet known | no |
| `OPEN` | Stripe session known and payable until `expires_at` | no |
| `EXPIRING` | expiry requested, confirmation pending | no |
| `COMPLETED` | Stripe reported the session complete (credited or flagged, §9.7) | yes |
| `EXPIRED` | proven closed: Stripe confirmed the session expired, or proven that no session of the attempt can be paid (§9.5) | yes |
| `FAILED` | proven that no session was created: **every** request of the attempt was answered, and every answer was a definite rejection (§9.4) | yes |

Non-final = `CREATING`, `OPEN`, `EXPIRING`; partial UNIQUE (`invoice_id`) on non-final rows: at most one per invoice, so a
new attempt (new key) can only be created once the previous one is final.

Every parameter sent to Stripe comes from this row and fixed configuration (return URLs): amount, currency, line label,
`client_reference_id` (invoice id), `metadata` (`invoice_id`, `local_session_id`), `expires_at`, idempotency key. A resend is
therefore always identical to the first send.

### 9.4 Creation

1. **Tx A** — lock the **invoice** row, then its non-final attempt if any (§17): invoice `ISSUED`, balance allowed (§3).
   * Non-final attempt exists → **resolve it first** (§9.5). If it ends `OPEN` for the same expected amount and
     `expires_at > now + 10 min`, return its URL (double click, retry). If it ends final, continue. If it is not provably
     closed yet → 409 `ONLINE_PAYMENT_IN_PROGRESS` with `Retry-After` (or 503 if Stripe is unreachable).
   * `OPEN` attempt with another amount or expiring within 10 min → close it (§9.6), then continue.
   * Insert a row `CREATING` with `T0`, `send_deadline`, `expires_at`, `sends_started = 0`, commit.
2. **Send** (only if `now < send_deadline`): Tx: `sends_started += 1`, commit; then, outside any transaction,
   `checkout.sessions.create` (`mode=payment`, `payment_method_types=[card]` — no asynchronous methods, line "Facture
   F-2026-000123", USD amount, `currency=usd`, `client_reference_id`, `metadata`, `expires_at`, return URLs, idempotency key).
3. **Tx B** — lock the **invoice**, then the attempt row, and record the outcome:

| Outcome of this request | Interpretation | Row |
|---|---|---|
| 200 with session | a session exists for this key (created now or the saved result of an earlier identical request) | `sends_answered += 1`; store `stripe_session_id` (only if NULL or equal — never overwritten), `stripe_created_at`, URL; check returned `amount_total`, `currency`, `expires_at`, metadata; `CREATING → OPEN` (stays `COMPLETED` if a webhook got there first) |
| 4xx definite rejection (`invalid_request_error` such as a validation error on `expires_at`, authentication or permission errors) | **this request** created nothing | `sends_answered += 1`, outcome recorded; the row becomes `FAILED` (`ALL_SENDS_REJECTED`) **only if** `sends_answered = sends_started` and every answer so far was a definite rejection; otherwise it stays `CREATING`. Patient: 503 `PAYMENT_PROVIDER_UNAVAILABLE` |
| 409 idempotency conflict, 429 rate limit | the same key is being processed, or the request was not accepted now; outcome unknown | `sends_answered += 1`, stays `CREATING` → 409 `ONLINE_PAYMENT_IN_PROGRESS`, `Retry-After: 5` |
| 5xx | Stripe may have begun executing and may or may not have created the session | `sends_answered += 1`, stays `CREATING` → 503 |
| Timeout, connection reset, no response | **unknown**: the request may still create a session later | `sends_answered` unchanged (the request is still "outstanding"), stays `CREATING` → 503 |

Why `FAILED` is safe: it requires that **all** requests ever sent for the attempt received an answer and were definitely
rejected; since SDK retries are disabled and every send is counted before it leaves, there is no other request with this
key that could still create a session. Any unanswered request keeps the attempt non-final.

### 9.5 Resolving an attempt that is not yet proven closed (`CREATING`)

Triggered by the next checkout request, a desk payment, a cancellation, or the sweep (§9.5.1).

* **Before `send_deadline`** → **resend** the identical request (same key, same parameters, counted as in §9.4 step 2):
  * a session exists for the key (original succeeded, or delayed original executed meanwhile) → Stripe returns it (saved
    result) → `OPEN`; no second session can be created because the key is the same;
  * original still executing → 409 conflict → caller retries;
  * original never reached Stripe, or was rejected without saving → this resend executes; at most one session per key;
  * a definite rejection → handled as in §9.4 (becomes `FAILED` only if every send is answered and rejected).
* **After `send_deadline`** → **never send a create again** for this attempt. Instead **list** Checkout Sessions with
  `created[gte] = T0 − 15 min`, `created[lte] = expires_at + 15 min` (all pages; filter on `metadata.local_session_id`
  in the application — the list endpoint has no metadata filter), and read Stripe's current time `now_S` from the `Date`
  header of the **last page** response, i.e. once the whole list operation has completed (§9.2).

  **Completeness rule.** A list operation is *complete* only when every page has been retrieved successfully (`has_more`
  followed to the end) and the last page response carries a usable `Date` header. A *found* result (the session appears on
  a successfully retrieved page) may be applied even if a later page fails, because it comes from Stripe's own record of
  the session. The *not-found* result may be used **only** after a complete list operation. If any page request fails, is
  rate-limited or times out, or if the last page has no usable `Date` header, the operation is incomplete: the attempt stays
  non-final and blocked, and the lookup is restarted from the first page at the next request or sweep.

  Outcomes:
  * found `open` → store its id → `OPEN` (then reused or closed by the caller);
  * found `complete` → store its id → stays non-final until its webhook is processed (§9.7); caller gets 409;
  * found `expired` → `EXPIRED` (`STRIPE_LIST`);
  * not found after a complete list operation and `now_S < expires_at + GRACE` → stays `CREATING`; caller gets 409 with
    `Retry-After` = seconds until `expires_at + GRACE` (by Stripe's clock);
  * not found after a complete list operation and `now_S ≥ expires_at + GRACE` → `EXPIRED` (`STRIPE_LIST`), justified by
    §9.9: no session of this attempt can be paid any more (F2), and a session paid before `expires_at` would have been
    visible in the list;
  * not found but the list operation is **incomplete** (a page failed, or the last page has no usable `Date` header) →
    stays `CREATING`; caller gets 409 `ONLINE_PAYMENT_IN_PROGRESS` with `Retry-After: 60` (or 503 if Stripe is
    unreachable); logged at WARN; the lookup is restarted later;
  * Stripe unreachable → unchanged; caller gets 503.

**No duplicate payable session, no overlooked session.**
* All create requests of an attempt share one key and identical parameters: Stripe executes at most one and returns the
  saved result to the others; a delayed request arriving after a successful one gets the saved result; a delayed request
  arriving after `expires_at − 30 min` is rejected (F1). After `send_deadline` the application sends no create at all.
* A key pruned after 24 hours cannot be reused to create a second session: any request still carrying it would be
  processed more than 24 hours after `T0`, i.e. long after `expires_at`, and is rejected (F1).
* A new attempt (new key) is created only after the previous attempt is final, i.e. only once no session of the previous
  attempt can be paid (or it is completed and processed).
* An existing session is never "overlooked" in a way that lets it be paid: if it is not found, the attempt stays
  non-final until `expires_at + GRACE`, after which it is unpayable (F2). The remaining residual case is covered in §9.9.

#### 9.5.1 Sweep

The existing scheduler thread (Phase 5) runs a job every 5 minutes that, with Stripe reachable: resolves `CREATING` rows
past their `send_deadline` (list lookup above — never a create; closing only with Stripe's time from the `Date` header,
§9.2); retrieves `OPEN`/`EXPIRING` rows past `expires_at` and
records Stripe's status (`expired` → `EXPIRED`; `complete` → left for the webhook, and if no webhook has been processed by
`expires_at + GRACE`, a `WEBHOOK_MISSING` alert is raised so staff can resend the event from Stripe). The sweep only reads
from Stripe; it never creates or expires sessions.

### 9.6 Closing attempts (before desk payments, cancellations and a new attempt)

For each non-final attempt of the invoice, Stripe calls outside any transaction, results recorded in a transaction (lock
**invoice**, then **attempt**):
* `OPEN` (session id known) → Tx: `EXPIRING`; Stripe `expire`:
  * success (`status: expired`) → `EXPIRED` (`STRIPE_EXPIRE`); Stripe guarantees the customer can no longer complete it;
  * error "not expireable" → `retrieve`: `expired` → `EXPIRED` (`STRIPE_RETRIEVE`); `complete` → wait for the webhook,
    caller gets 409 `ONLINE_PAYMENT_IN_PROGRESS`;
  * no answer → stays `EXPIRING`, caller gets 503.
* `EXPIRING` → retry `expire`/`retrieve` as above.
* `CREATING` → resolve (§9.5): before the deadline the resend yields the session, which is then expired as `OPEN`; after
  the deadline, the list lookup and Stripe's clock decide.
The desk payment, cancellation or new attempt proceeds **only when every attempt of the invoice is final and the invoice
has no unresolved payment alert**. In particular, a `COMPLETED` attempt with `credited = false` (amount, currency or
invoice mismatch, late payment, or any other reason it was not credited) always has an unresolved `billing_alert` and
sets `invoice.alert_flag`; it blocks desk payments, cancellation and new Checkout attempts with 409
`PAYMENT_ALERT_UNRESOLVED` until an admin resolves the alert (§9.8).

### 9.7 Webhook and crediting

`POST /api/v1/payments/stripe/webhook`: public path (no JWT, excluded from the password-change and JWT filters), raw body
≤ 64 KB, signature verified with the Stripe SDK and `STRIPE_WEBHOOK_SECRET` (default 5-minute tolerance). Invalid or
missing signature → 400, nothing stored, WARN log without payload.

For a valid event, **one transaction** (lock order §17):
1. Insert `stripe_webhook_event(id = Stripe event id, type, livemode, created, outcome)`; PRIMARY KEY conflict (already
   processed, or a concurrent delivery being processed, which waits) → 200, nothing else. The row is committed only
   together with a final outcome.
2. `livemode = true` → `REJECTED_LIVE_MODE`, alert, nothing credited, 200.
3. Types other than `checkout.session.completed` and `checkout.session.expired` → `IGNORED`, 200.
4. Find the attempt by `stripe_session_id`, else by `metadata.local_session_id` (the row exists because Tx A commits before
   any send). Read its `invoice_id` without a lock, then lock the **invoice** row, then the **attempt** row, re-read both.
   * Found with `stripe_session_id = NULL` → set it from the signed event after checking `metadata.invoice_id`,
     `client_reference_id` and the row agree; continue. Tx B or a later resolution sees the same id and does not
     overwrite it.
   * Found in **any** status, including `EXPIRED` or `FAILED` → processed normally (a completed event is authoritative; a
     final row may still become `COMPLETED` from a verified webhook — this is also how the residual case of §9.9 is
     detected).
   * Not found → rollback (no event row), **500**, so Stripe redelivers (automatic retries are fewer and shorter in test mode
     than in live mode; a test event can also be resent with `stripe events resend <id>`); once the event is older than 1
     hour it is recorded as `UNKNOWN_SESSION` with an alert, 200.
   * Metadata missing or inconsistent with the row → `REJECTED_INVALID` with an alert, 200.
5. `checkout.session.expired` → `EXPIRED` (`WEBHOOK`) unless `COMPLETED`; outcome `PROCESSED`.
6. `checkout.session.completed` → crediting. Checks, all required: `metadata.invoice_id` = `client_reference_id` = local
   `invoice_id`; `payment_status = paid`; `currency = usd`; `amount_total = expected_provider_amount`;
   `expected_provider_amount × 10 = expected_amount`; not already `credited`.
   * All good and invoice `ISSUED` with balance = `expected_amount` → insert a `payment` (`method = STRIPE_CHECKOUT`,
     `amount = expected_amount` TND, `provider_amount = amount_total`, `provider_currency = USD`, `conversion_rule`, Stripe
     session and PaymentIntent ids — both UNIQUE — and `balance_after`), update `paid_total`, `PAID`, attempt
     `COMPLETED` + `credited = true`, history, audit (actor: system). Outcome `CREDITED`.
   * A check fails → not credited: attempt `COMPLETED`, `credited = false`, `billing_alert` (`AMOUNT_MISMATCH`,
     `CURRENCY_MISMATCH`, `INVOICE_MISMATCH`), `invoice.alert_flag = true`. Outcome `NOT_CREDITED_MISMATCH`.
   * Invoice settled, cancelled or with another balance → not credited, alert `LATE_PAYMENT`, `alert_flag = true`. Outcome
     `NOT_CREDITED_LATE`. Never silently credited, never refunded.
7. Commit, 200. A transient database error → rollback, 500, Stripe redelivers from step 1.

### 9.8 Alerts

`billing_alert(id, type, invoice_id, attempt_id, event_id, created_at, resolved_by, resolved_at, resolution_note)`, types
`AMOUNT_MISMATCH`, `CURRENCY_MISMATCH`, `INVOICE_MISMATCH`, `LATE_PAYMENT`, `UNKNOWN_SESSION`, `REJECTED_INVALID`,
`REJECTED_LIVE_MODE`, `WEBHOOK_MISSING`. Shown in the billing administration view (admin) and in the secretaries' invoice
views, as metadata (invoice number, file number, amounts, Stripe ids, type). Resolved by an admin with a mandatory note
(resolution columns set once, by trigger); `alert_flag` cleared when no unresolved alert remains. Money issues are then
handled in the Stripe Dashboard (outside the application; no refund API calls).

**Blocking effect.** An alert linked to an invoice (all types except `UNKNOWN_SESSION` and `REJECTED_LIVE_MODE` without
a matching invoice) keeps `invoice.alert_flag = true` while unresolved. While it is set:
* desk payments, invoice cancellation and new Checkout attempts on that invoice are refused with 409
  `PAYMENT_ALERT_UNRESOLVED` (checked under the invoice lock, §17);
* the patient's invoice view reports `onlinePaymentAvailable = false` with reason `PAYMENT_UNDER_REVIEW`, and the checkout
  endpoint returns the same 409 (no extra step is added to the patient flow; the screen shows that the payment is being
  checked by the practice).
**After resolution** (admin, mandatory note), normal operations proceed. Resolution **never credits** the disputed Stripe
payment: the attempt stays `COMPLETED` with `credited = false`, no `payment` row is created, the balance is unchanged, and
no Stripe call is made. If the practice decides the money should count, that is handled outside the application (no
manual Stripe credit exists in this phase).

### 9.9 Guarantees, the blocking limit, and what is not guaranteed

**G1 — Stripe only ever creates sessions with a valid `expires_at`.** Requests are started only before `T0 + 5 min`; any
request Stripe processes when less than 30 minutes remain (long delay or clock skew) is rejected by Stripe (F1) and creates
nothing. No request is ever sent after `send_deadline`.

**G2 — at most one session per attempt, no duplicate payable session.** One key and identical parameters per attempt
(§9.5); a new attempt only after the previous one is final.

**G3 — no desk payment, cancellation or new attempt while an earlier request could still produce a payable session.** An
attempt becomes final only on: Stripe's confirmation (expire, retrieve, list showing `expired`, webhook); `FAILED` when every
request was answered and rejected; or `EXPIRED` by a **complete** list lookup (every page retrieved) once **Stripe's**
clock — read from the `Date` header of its last page — has passed `expires_at + GRACE`; without a complete lookup and that
header the attempt is not closed. In the last case, even a request still in transit or executing can only produce a session carrying this same `expires_at`
(F1 makes such a late creation rejected; F2 makes it unpayable in any case). Timeouts and unanswered requests never make an
attempt final.

**Reassessment of the 50-minute limit.** The limit is `expires_at + GRACE = T0 + 50 min`, evaluated on **Stripe's clock**.
* It is **safe for payability without any assumption about request delays or the client timeout**: every session of the
  attempt, whenever created, has `expires_at = T0 + 40 min` and cannot be paid after it (F2). Revision 5's argument "the
  request reaches Stripe within 30 seconds" is withdrawn; it is not needed.
* The 10-minute `GRACE` covers the delay before a session paid just before `expires_at` appears in Stripe's list (and its
  webhook arrives). This visibility delay is an **operational assumption, not a documented Stripe guarantee**.
* The limit is measured **only** on Stripe's clock (`Date` header). On the server clock it corresponds to about 50 minutes
  when the server is NTP-synchronised; a skewed server clock (ahead or behind) changes neither the decision nor its
  safety, only the accuracy of the `Retry-After` estimate. If Stripe's time cannot be obtained, **no closure happens** and
  the invoice stays blocked until a Stripe response with a usable `Date` header is received — the 50-minute limit then
  applies from that moment; there is no server-clock fallback.

| Situation (Stripe reachable) | Desk payment / cancellation / new attempt blocked until |
|---|---|
| No online attempt, or attempts final | never blocked; no Stripe call |
| `OPEN` (patient left the Stripe page) | one `expire` call, then immediate |
| `CREATING`, all sends answered, a session returned | immediate (`OPEN`, then expired) |
| `CREATING`, all sends answered and definitely rejected | immediate (`FAILED`) |
| `CREATING`, some send unanswered or ambiguous (timeout, 5xx, 409), before `send_deadline` | one identical resend: immediate if it returns a session or a definite answer; otherwise as the next rows |
| `CREATING` after `send_deadline`, session found by the list | immediate (expired, or already expired) |
| `CREATING` after `send_deadline`, session not found | until a **complete** list operation whose last-page `Date` header shows `expires_at + GRACE` = **T0 + 50 min** has passed; longer if pagination keeps failing or no usable `Date` header can be obtained (never closed on the server clock) |
| An unresolved payment alert on the invoice (e.g. `COMPLETED` with `credited = false`) | until an admin resolves the alert with a note (§9.8); the disputed payment is never credited automatically |
| A session is `complete` (a real payment) | until its webhook is processed — correct, the invoice is being paid |
| Stripe unreachable | an invoice with a non-final attempt stays blocked (503) until Stripe answers: without Stripe it cannot be shown that no payment completed. Invoices without non-final attempts are unaffected |

**What is not guaranteed (residual case, stated honestly).** If a session was paid shortly before `expires_at` and is
neither visible in Stripe's list nor delivered by webhook within `GRACE` (10 minutes), the attempt is closed as `EXPIRED`
and a desk payment may then be accepted. The patient could have paid twice (online and at the desk). The application
never credits twice: the late webhook is processed against the settled invoice and raises `LATE_PAYMENT`; if no webhook
arrives, the sweep's `WEBHOOK_MISSING` alert and Stripe's Dashboard make it visible; the money question is handled outside
the application (no refunds in this phase). Making this impossible would require keeping the invoice blocked until Stripe
**confirms** the absence of a payment, which the list endpoint cannot prove; the plan accepts the residual risk for the
test-mode demonstration and records it in `decisions.md`. If you prefer, `GRACE` can be raised (e.g. to 30 minutes, limit
`T0 + 70 min`) to make the residual case even less likely, at the cost of longer blocking.

**G4 — a late successful payment is handled safely.** A verified `completed` webhook is processed whatever the local
status: credited if the invoice still has that balance, otherwise flagged `LATE_PAYMENT`; a completed session without
webhook is flagged `WEBHOOK_MISSING`.

### 9.10 Test-mode enforcement and library

* Startup: if billing is configured, `STRIPE_SECRET_KEY` must start with `sk_test_` or `rk_test_`, else startup fails;
  missing Stripe keys → desk payments on invoices without online attempts work, online payment 503
  `PAYMENT_PROVIDER_UNAVAILABLE`.
* Webhook: `livemode = true` refused (§9.7).
* Library: official `com.stripe:stripe-java` (exact version and its pinned Stripe API version chosen at implementation and
  recorded in `decisions.md`; dependency added only after approval). Calls: Checkout Session **create** (idempotency key),
  **expire**, **retrieve** and **list** only. SDK network retries disabled; 30-second timeout; SDK logging disabled;
  response `Date` header read for Stripe's clock (§9.2) — if the SDK version chosen does not expose response headers, this
  is reported before implementation continues, since expiry-based closing depends on it.

## 10. PDFs (Apache PDFBox 3, Apache License 2.0)

* **Invoice PDF**: generated from the immutable issued invoice (snapshots and lines) only, so it is identical every time it
  is generated; it does not change when payments are recorded. Drafts: "BROUILLON" watermark, secretaries only.
  Cancelled: "ANNULÉE" mark (the number stays).
* **Receipt PDF**: one per payment, from the payment row: invoice number, date, method, amount, balance after the payment
  (`balance_after`), and "Paiement corrigé le …" if corrected. Online payments: amount in TND only (no USD on any PDF).
* Content: French; TND with 3 decimals (`120,000 TND`); practice details and the configurable tax identifier and footer
  (§13), empty by default — no legal or tax wording is invented.
* Access: secretaries; patients only their own issued invoices and payments. Admins and doctors: 403. Headers
  `attachment`, `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`. No medical data.

## 11. CSV export

`GET /billing/export?from=&to=&type=invoices|payments` (secretary, admin; period ≤ 366 days; UTF-8 with BOM; `;`
separator; RFC 4180 quoting).
* **Invoices**: invoice number, status, issue date, service date, patient file number, total, paid (valid payments
  only), balance, cancelled date, alert flag.
* **Payments**: payment id, invoice number, patient file number, payment date, method, TND amount, **`payment_status`**
  (`VALID` | `CORRECTED`), **`counted_amount`** (= TND amount if `VALID`, `0` if `CORRECTED`), correction date and
  correction id (for corrected rows), and for Stripe: USD amount, `USD`, `NOMINAL_1_TO_1`, Checkout Session id,
  PaymentIntent id. Summing `counted_amount` (or filtering `payment_status = VALID`) gives the valid payment total, which
  equals the sum of the invoices' `paid` column. Correction reasons are not exported (free text, may contain personal
  data); they stay in the application.
* **No** patient or doctor names, contact details or medical data. All amounts positive.
* **Formula injection**: any cell starting with `=`, `+`, `-`, `@`, tab or carriage return is prefixed with `'`.
* Each export writes `billing_export_log` (who, when, period, type, row count) and `audit_log`.

## 12. Audit, logs and Metabase

* `audit_log` rows (existing append-only table, `patient_id` NULL because billing is not medical access, so they never
  appear in a patient's medical access log; visible in the Phase 4 admin audit view, metadata only): new actions `ISSUE`,
  `CANCEL`, `RECORD_PAYMENT`, `CORRECT_PAYMENT`, `RESOLVE_ALERT`, `EXPORT`, `WEBHOOK`, with target types `INVOICE`,
  `PAYMENT`, `PAYMENT_CORRECTION`, `BILLING_ALERT`, `BILLING_EXPORT`, `STRIPE_EVENT` (webhook outcome recorded with the
  event). Webhook rows have no actor (system). Written in the same transaction as the operation.
* Domain history: `invoice_event` (§6.1). Append-only.
* Logs: ids, statuses, error types; never keys, signing secrets, webhook bodies, card data, references, names or amounts
  with patient identity.
* Metabase: `metabase_ro` gets no privilege on billing tables (it only reads the `reporting` schema); tested.

## 13. Invoice wording, taxes, accounting: to confirm before production

**Extension of the practice settings (explicit scope change).** Until now, practice settings were limited to practice
name, address and phone (Phase 1). This phase **extends** them with two keys, empty by default: `practice_tax_id` (≤ 50)
and `invoice_footer` (≤ 500, plain text), printed on invoices as entered. They are read and changed only through the
existing **admin-only** settings endpoints (Phase 1 rule: settings endpoints are admin-only); secretaries, doctors and
patients get 403 on them. Invoices copy their values into the issue-time snapshot (§6.1), so later changes never alter
issued invoices. To be confirmed by the practice and its
accountant (documented in `decisions.md`, not invented): mandatory mentions on a medical practice invoice in Tunisia;
VAT or other taxes and stamp duty; numbering format and yearly reset; treatment of USD receipts for TND invoices, Stripe
fees and payouts; retention period (§15).

## 14. Data model (Flyway, run by `cabinet_owner`, after V20)

| Migration | Content |
|---|---|
| **V21** `billing_item` | price list; `system_setting` CHECK extended with `practice_tax_id`, `invoice_footer` (+ rows, NULL) — the settings extension of §13 |
| **V22** `invoice` | `invoice`, `invoice_line`, `invoice_number_counter`, `invoice_event`; immutability and draft-line triggers |
| **V23** `payment` | `payment`, `payment_correction` |
| **V24** `stripe` | `stripe_checkout_session`, `stripe_webhook_event`, `billing_alert`, `billing_export_log` |

Main constraints and indexes:
* `invoice`: `status IN (...)`; `currency = 'TND'`; `number` UNIQUE; `(number IS NULL) = (issued_at IS NULL)`;
  `status <> 'DRAFT' OR number IS NULL`; `status NOT IN ('ISSUED','PAID') OR number IS NOT NULL` (cancelled: either, §6.4);
  trigger: `number`/`issued_at` never changed once set; `total >= 0`, `0 <= paid_total <= total`; UNIQUE (`appointment_id`)
  WHERE `status <> 'CANCELLED'`; indexes on (`patient_id`, `issued_at`), (`status`), (`issued_at`); FKs to `patient`,
  `appointment`, `users`.
* `invoice_line`: `quantity BETWEEN 1 AND 99`, `unit_price > 0`, `line_total = quantity * unit_price`; trigger: changes
  only while the parent is `DRAFT` (§6.5).
* `payment`: `amount > 0`; `method IN ('CASH','CHEQUE','CARD_TERMINAL','BANK_TRANSFER','STRIPE_CHECKOUT')`;
  `currency = 'TND'`; Stripe columns all NULL for desk methods and all NOT NULL for `STRIPE_CHECKOUT`;
  `provider_currency = 'USD'`, `conversion_rule = 'NOMINAL_1_TO_1'`, `provider_amount * 10 = amount` for Stripe;
  UNIQUE (`invoice_id`, `client_request_id`); UNIQUE (`stripe_payment_intent_id`); UNIQUE (`stripe_session_id`); index
  (`paid_at`).
* `payment_correction`: UNIQUE (`payment_id`); reason NOT NULL; trigger: only desk payments.
* `stripe_checkout_session`: status CHECK (`CREATING`, `OPEN`, `EXPIRING`, `COMPLETED`, `EXPIRED`, `FAILED`);
  `send_deadline = created_at + interval '5 minutes'`; `expires_at = created_at + interval '40 minutes'`;
  `0 <= sends_answered <= sends_started`; `status <> 'FAILED' OR (sends_answered = sends_started AND sends_started > 0)`;
  UNIQUE (`stripe_session_id`) (NULLs allowed); UNIQUE (`stripe_idempotency_key`); partial UNIQUE (`invoice_id`) WHERE
  status IN (`CREATING`, `OPEN`, `EXPIRING`); `expected_provider_amount * 10 = expected_amount`; triggers:
  `stripe_session_id` set once, never changed; `expires_at`, `send_deadline` and the idempotency key never changed; final
  statuses only change to `COMPLETED` (webhook); index (`status`, `expires_at`) for the sweep.
* `stripe_webhook_event`: `id` PRIMARY KEY; outcome CHECK.
* **Privileges for `cabinet_app`**: TRUNCATE revoked on all billing tables; DELETE revoked on all billing tables **except
  `invoice_line`** (draft lines only, by trigger, §6.5); UPDATE revoked on `invoice_event`, `payment`,
  `payment_correction`, `stripe_webhook_event`, `billing_export_log`; UPDATE on `billing_alert` limited by trigger to
  setting the resolution once. `metabase_ro`: nothing.

Deployment note (also in `external-services.md`): the backend host should be NTP-synchronised (§9.2); correctness of the
closing decisions relies on Stripe's clock, not on it.

## 15. Retention

Invoices, lines of issued invoices, payments, corrections, Stripe records, alerts and export logs are kept; **no automatic
deletion** is implemented. The retention period of accounting records is to be confirmed by the practice/accountant
(§13); `data-retention.md` records them as "kept, period to be confirmed", consistent with the 10-year patient-file
decision, without asserting a legal duration.

## 16. API (base `/api/v1`)

| Method and path | Role | Notes |
|---|---|---|
| `GET /billing/items` | SECRETARY, ADMIN | `?active=` |
| `POST /billing/items`, `PUT /billing/items/{id}` | ADMIN | label, unitPrice (string "120.000"), active |
| `POST /invoices` | SECRETARY | `{appointmentId, lines:[{itemId, quantity, unitPrice?}]}` → 201 DRAFT |
| `PUT /invoices/{id}` | SECRETARY | replace draft lines (§6.5) |
| `POST /invoices/{id}/issue` | SECRETARY | number assigned |
| `POST /invoices/{id}/cancel` | SECRETARY | `{reason}`; draft discard or issued without payment (attempts closed first, §9.6) |
| `GET /invoices` | SECRETARY | `?status=&paymentState=&patientId=&from=&to=&alert=&page=&size=` |
| `GET /invoices/{id}` | SECRETARY | lines, payments, corrections, attempts, alerts |
| `GET /invoices/{id}/pdf` | SECRETARY | |
| `POST /invoices/{id}/payments` | SECRETARY | header `Idempotency-Key`; `{method, amount, paidAt?, reference?}` |
| `GET /payments/{id}/receipt` | SECRETARY | PDF |
| `GET /billing/payments` | ADMIN | payments ledger, metadata only: `?invoiceNumber=&from=&to=&method=&status=&page=&size=` |
| `POST /payments/{id}/corrections` | ADMIN | `{reason}`, desk payments only |
| `GET /billing/alerts` | SECRETARY, ADMIN | metadata only |
| `POST /billing/alerts/{id}/resolve` | ADMIN | `{note}` |
| `GET /billing/export` | SECRETARY, ADMIN | CSV |
| `GET /patients/me/invoices` | PATIENT | issued, paid, cancelled-after-issue |
| `GET /patients/me/invoices/{id}` | PATIENT | lines, payments (TND), `onlinePaymentAvailable` |
| `GET /patients/me/invoices/{id}/pdf`, `GET /patients/me/payments/{id}/receipt` | PATIENT | own only |
| `POST /patients/me/invoices/{id}/checkout` | PATIENT | → `{checkoutUrl}` |
| `POST /payments/stripe/webhook` | Stripe | signature |

Admin views (`/billing/payments`, `/billing/alerts`) return: ids, invoice number, patient file number, dates, method,
amounts (TND and, for Stripe, USD), status, reference (desk), Stripe ids, correction data — never patient names,
appointments, doctors, lines or documents.

Amounts in JSON are decimal strings with exact scale (`"120.000"` TND, `"120.00"` USD); inputs with more than 3 decimals →
400 `INVALID_AMOUNT`. 409 `ONLINE_PAYMENT_IN_PROGRESS` always carries a `Retry-After` header (seconds) when a time can be
given.

New error codes: `BILLING_NOT_CONFIGURED`, `PAYMENT_PROVIDER_UNAVAILABLE` (503); `INVOICE_NOT_EDITABLE`,
`INVOICE_ALREADY_EXISTS`, `INVALID_INVOICE_STATUS`, `APPOINTMENT_NOT_BILLABLE`, `AMOUNT_EXCEEDS_BALANCE`,
`ONLINE_PAYMENT_NOT_AVAILABLE`, `ONLINE_PAYMENT_IN_PROGRESS`, `PAYMENT_ALERT_UNRESOLVED`, `INVOICE_HAS_PAYMENTS`,
`PAYMENT_NOT_CORRECTABLE`, `ALERT_ALREADY_RESOLVED` (409); `INVALID_AMOUNT`, `CARD_NUMBER_NOT_ALLOWED` (400).
`onlinePaymentAvailable` reasons: `BELOW_MINIMUM`, `NOT_CENT_EXACT`, `PAYMENT_UNDER_REVIEW`.

## 17. Services, transactions and lock order

**Global lock order** (every billing transaction takes the locks it needs in this order, never the reverse):

1. `stripe_webhook_event` row (insert; webhook transaction only — no other transaction touches this table);
2. `invoice` row (`SELECT … FOR UPDATE`);
3. `stripe_checkout_session` row(s) of that invoice (`FOR UPDATE`);
4. new rows: `payment`, `payment_correction`, `billing_alert`, `invoice_event` (inserts; their unique constraints are
   only contended by transactions that already hold the same invoice lock);
5. `invoice_number_counter` row (issue only).

Rows needed only to *find* the invoice (e.g. the attempt row in a webhook, read by id or metadata) are read **without**
a lock first, then locked in the order above and re-read. No billing transaction locks appointment, doctor or patient rows
(Phase 3 locks untouched), and **no transaction is open during a Stripe call**: every Stripe call sits between two short
transactions (the send counter is committed before the call), and the result is applied only if the row is still in the
state the call was made for.

| Operation | Locks, in order | Stripe calls (outside transactions) |
|---|---|---|
| Issue invoice | invoice → counter | – |
| Replace draft lines | invoice (then line deletes/inserts) | – |
| Cancel invoice | invoice → attempts | close attempts first (§9.6): expire / retrieve / resend within window / list |
| Desk payment | invoice → attempts (all final) → payment | same as cancellation |
| Correction | invoice → payment row read → correction | – |
| Checkout Tx A / send / Tx B | invoice → attempt | create (first send or identical resend, before `send_deadline` only) |
| Resolution of `CREATING` | invoice → attempt | resend (before deadline) or list (after) |
| Sweep | invoice → attempt, per row | list, retrieve (read-only) |
| Webhook | event → invoice → attempt → payment/alert | – |
| Alert resolution | invoice → alert | – |

| Component | Responsibility |
|---|---|
| `Money` (millimes/cents) | parse, format, exact 1:1 mapping |
| `BillingItemService` | price list |
| `InvoiceService` | drafts, line replacement, issue (counter), cancel |
| `DeskPaymentService` | record, idempotency, balance |
| `PaymentCorrectionService` | admin corrections |
| `CheckoutService` | create, reuse, resolve and close attempts; send counting; timing rules (§9.2) |
| `CheckoutSweepJob` | read-only reconciliation of non-final attempts every 5 minutes |
| `StripeGateway` (interface) + `StripeSdkGateway` | create (idempotency key), expire, retrieve, list, Stripe time from responses; webhook signature verification |
| `StripeWebhookService` | idempotent events, attempt matching, crediting, alerts |
| `InvoicePdfService`, `ReceiptPdfService` | PDFs |
| `BillingExportService` | CSV, escaping, export log |
| `BillingAdminQueryService` | admin metadata views |
| `BillingAccess` | role and ownership checks |

## 18. Tests

The Stripe test double used in tests models Stripe's documented rules and lets tests control time and delivery: its own
clock (independent of the server clock, with configurable skew); `expires_at` accepted only 30 min – 24 h after its creation
time (else a validation error that creates nothing and saves nothing); idempotency (saved results replayed for identical
parameters, error for different parameters, 409 while a request with the same key is executing, nothing saved on
validation failure or conflict; keys prunable after 24 h); `expire` only for `open` sessions; sessions cannot complete
after `expires_at`; list by `created` and `status` without metadata filter, with a configurable visibility delay; response
`Date` header. A request can be **held** and delivered at any later Stripe time, after the client has already timed out;
failures can be injected before arrival, after execution (lost response), as saved 5xx, 409, 429 and timeouts. It is a test
double only, not a gateway in the product.

* **Money (unit)**: parsing/formatting, 3-decimal input limits, `millimes ↔ cents` only when exact, minimum 500 millimes,
  no floating point (reflection check on billing DTOs/entities for `double`/`float`).
* **Invoices**: create only for `TERMINE` appointments; one per appointment; draft line replacement; price snapshot
  unchanged after a price-list change; issue numbering gapless and unique with 6 concurrent issues; a cancelled issued
  invoice keeps its number; number/issued_at never changed (trigger); immutability via API and as `cabinet_app`
  (UPDATE refused; DELETE refused on every billing table, and on `invoice_line` of issued/paid/cancelled invoices; DELETE of
  draft lines allowed); cancel rules.
* **Desk payments**: each method; partial and multiple; overpayment refused (also 6 concurrent payments exceeding the
  balance); idempotency key replay; card-number-like reference refused; `PAID` when settled.
* **Corrections**: admin only; reason required; desk only; original row unchanged; `PAID → ISSUED`; audited; second
  correction refused.
* **Expiry parameters**: every create the double accepts has `expires_at − creation ≥ 30 min`; no create is sent after
  `send_deadline` (the double records all calls, including after timeouts); the same absolute `expires_at` and key in
  every request of an attempt.
* **Delayed processing after the HTTP timeout**:
  * request held 10 min, client times out at 30 s → attempt stays `CREATING` (never `FAILED`), desk payment refused (409),
    the held request is then processed at `T0 + 10.5 min` → Stripe rejects it (less than 30 min left), no session; the
    attempt is closed only by the list rule at `T0 + 50 min` (Stripe clock);
  * request held 3 min (still valid) while the client timed out and a resend was sent at `T0 + 4 min` → exactly one
    session; whichever arrives second gets the saved result or a 409;
  * request held until **after `send_deadline`**, then accepted (still ≥ 30 min left) → the session appears; the list lookup
    finds it (`open` → expired before the desk payment; `complete` → 409 then credited by the webhook);
  * request held past `expires_at − 30 min` → late **validation rejection**, nothing created; attempt still not `FAILED`
    because a send was unanswered at the client.
* **Late validation rejection with all sends answered**: first send answered 400 (e.g. skewed clock) → `FAILED`
  immediately, next click creates a new attempt; first send timed out and a resend answered 400 → stays `CREATING`.
* **Requests still in progress at the 50-minute boundary**: a create still "executing" (held) when Stripe's clock reaches
  `T0 + 50 min` → the attempt becomes `EXPIRED` by the list rule; when the held request is finally processed it is rejected
  (or, if the double is configured to create it, the session is already past `expires_at` and cannot be completed); no
  credit, no second payable session; the desk payment made in between stands.
* **Stripe clock vs server clock**: server clock **ahead** of Stripe by 8 min → when the server clock already shows
  `T0 + 50 min` (Stripe's `Date` header shows `T0 + 42 min`), the attempt stays `CREATING` and the desk payment is refused
  (409); it is closed only once the `Date` header reaches `T0 + 50 min`; server clock **behind** Stripe by 8 min → closed as
  soon as the `Date` header reaches `T0 + 50 min`, although the server clock shows only `T0 + 42 min`.
* **`Date` header unavailable**: the double omits (or corrupts) the header on list responses → a not-found attempt is
  **never** closed, even long after `T0 + 50 min` on both clocks: 409 with `Retry-After: 60`, desk payment, cancellation and
  new attempt refused, WARN logged; once the header returns, the next resolution or sweep closes it normally.
* **Pagination and completeness** (after `T0 + 50 min` on Stripe's clock, session not in the list):
  * 3 pages, page 2 fails (5xx, 429 or timeout) → not closed, 409/503, lookup restarted from page 1 next time; the next
    complete operation closes it;
  * all pages succeed but the **last** page has no `Date` header (earlier pages do) → not closed;
  * the session is on page 3 while page 2 fails → not closed as not-found; a later complete operation finds it and applies
    its real status;
  * the session found `expired` on page 1 and page 2 fails → `EXPIRED` (found result from Stripe's record);
  * a complete operation with a usable last-page header → closed.
* **Completed but uncredited payments** (`COMPLETED`, `credited = false`, alert unresolved) — for each of
  `AMOUNT_MISMATCH`, `CURRENCY_MISMATCH`, `INVOICE_MISMATCH`, `LATE_PAYMENT`:
  * desk payment, cancellation and a new Checkout attempt → 409 `PAYMENT_ALERT_UNRESOLVED`, nothing recorded;
  * patient view → `onlinePaymentAvailable = false`, reason `PAYMENT_UNDER_REVIEW`;
  * secretary cannot resolve (403); admin resolution without a note → 400;
  * admin resolution with a note → operations allowed again; the attempt stays `COMPLETED` with `credited = false`; no
    `payment` row, balance unchanged, no Stripe call; the resolution is audited;
  * two alerts on one invoice → still blocked after resolving one, unblocked after resolving both.
* **Practice settings extension**: admin can set and clear `practice_tax_id` and `invoice_footer`; secretary, doctor and
  patient get 403; values appear on invoices issued afterwards and not on invoices issued before the change.
* **Recovery within the send window**: original succeeded but response lost → resend returns the same session; saved 5xx
  → stays `CREATING`; 409 → retried; 429 → stays `CREATING`; never reached → resend creates exactly one session.
* **Recovery after the window**: list finds `open` → reused or expired; finds `complete` → 409, then credited by the webhook;
  finds `expired` → `EXPIRED`; not found before `expires_at + GRACE` → 409 with correct `Retry-After`; not found after →
  `EXPIRED`; pagination; list visibility delay below `GRACE` → found; above `GRACE` (residual case) → closed, later
  webhook → `LATE_PAYMENT`, never a double credit.
* **Closing before desk payments, cancellations and new attempts**: `OPEN` → expire succeeds → desk payment recorded;
  expire fails because complete → 409, webhook credits; `EXPIRING` retried; Stripe unreachable → 503 for invoices with
  non-final attempts only; never a desk payment, cancellation or second attempt while an attempt is non-final (concurrent
  desk payment + checkout click + cancellation).
* **Online flow**: mapping 120.000 → 12000 cents; `NOT_CENT_EXACT` and `BELOW_MINIMUM` refused; partial desk payment then
  online payment of the remainder; double click → one attempt and the same URL; `OPEN` close to expiry → closed and
  replaced; live key refused at startup; live event refused.
* **Webhooks**: bad/missing/stale signature (400); duplicate event (one credit, also concurrent); `completed` before Tx B
  (matched by metadata, credited once); `completed` for an attempt already `EXPIRED` or `FAILED` locally → processed,
  credited or flagged; attempt not found → 500 and no event row, old unknown event → `UNKNOWN_SESSION`; out-of-order
  `expired` after `completed`; mismatched amount, currency, invoice → not credited + alert; invoice settled meanwhile →
  `LATE_PAYMENT`; complete at Stripe with no webhook → `WEBHOOK_MISSING` from the sweep.
* **Sweep**: only read-only Stripe calls; resolves `CREATING` after the deadline; records expiries; no row closed without
  the rules of §9.5–§9.6.
* **Lock order**: concurrent desk payment + webhook + checkout + cancellation + sweep on the same invoice, repeated: no
  deadlock (PostgreSQL deadlock counter unchanged), consistent final balance, never two non-final attempts.
* **PDF**: parsed back with PDFBox; invoice PDF identical before and after payments; receipt shows `balance_after`; TND
  only; no medical text; authorization (patient own only, other patient 404, admin and doctor 403).
* **CSV**: columns; `payment_status` and `counted_amount` for corrected payments; sum of `counted_amount` = sum of
  invoices' `paid`; file number only (no names, checked against fixture names); formula-injection escaping; period limit;
  export log + audit row.
* **Permissions**: every endpoint × role; admins 403 on invoice endpoints and PDFs but allowed on items, ledger, alerts,
  corrections and export; admin views contain no patient name; patient isolation; doctors 403 everywhere; pending patient
  409.
* **Audit and logs**: audit rows for issue, cancel, payment, correction, alert resolution, export, webhook outcomes; log
  capture shows no key, secret, webhook body or card-like data.
* **Database**: privileges and triggers (including the `send_deadline`/`expires_at`/send-counter CHECKs and the
  final-status trigger); `metabase_ro` cannot read billing tables; migration test from V20.
* Phase 0–5 suites and the deadlock fix tests keep passing; `mvn -B clean verify`.

## 19. Documentation to produce

* `api-phase6.md` (Member 2): endpoints, roles (invoice access vs billing administration), money format (decimal
  strings), lifecycle, payment states, online-payment flow and return URLs, `ONLINE_PAYMENT_IN_PROGRESS` + `Retry-After`
  handling ("paiement en cours de vérification"), error codes, `onlinePaymentAvailable` reasons.
* `api-conventions.md`: new error codes.
* `security.md`: billing permissions, immutability and the single DELETE privilege, webhook verification, idempotency,
  lock order, attempt lifecycle, the facts F1/F2 and guarantees G1–G4 of §9.9, the 50-minute limit measured on Stripe's
  `Date` header only (no server-clock fallback) and the residual case,
  no card data, test-mode enforcement, logs, Metabase isolation.
* `external-services.md`: Stripe test account setup, keys, Stripe CLI (`stripe listen --forward-to
  localhost:8080/api/v1/payments/stripe/webhook`, `stripe events resend`), test cards, signing secrets (CLI vs
  Dashboard), configuration and secrets (`STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `APP_BILLING_CURRENCY=TND`, return
  URLs), NTP recommendation.
* `decisions.md`: Phase 6 decisions; currency mapping `NOMINAL_1_TO_1` as a **test-mode demonstration**; timing constants
  and their justification; the residual double-charge case and the accepted `GRACE`; production limitations (§20.2); open
  legal/accounting confirmations (§13); the "view billing" interpretation (§4).
* `data-retention.md`: financial records (§15). `README.md`: status, tests, V1–V24, docs list. `.env.example`:
  placeholders only.

## 20. Decisions and production limitations

### 20.1 Decisions incorporated (19 nov. 2026)

TND everywhere; Stripe in USD with the same numerical amount (`NOMINAL_1_TO_1`), no exchange-rate API; both amounts and
currencies stored; exact arithmetic, no silent rounding, non-cent-exact or below-minimum balances paid at the desk;
test mode only; seamless patient flow without disclosure or confirmation step; webhook-only confirmation; one invoice per
completed appointment by a secretary; no medical data on invoices; `DRAFT → ISSUED → PAID` / `CANCELLED` without payment;
gapless numbering; admin price list, secretary may adjust draft prices, price snapshots; two new admin-only practice
settings (tax identifier, invoice footer) as an explicit extension of the Phase 1 settings; desk payments (four methods,
partial, multiple, no overpayment, no card data); online payment rules (balance-based amount, verification, idempotency,
mismatch flagging, one active attempt, safe concurrency, no desk payment, cancellation or new attempt while an earlier
request could still produce a payable session or an uncredited payment alert is unresolved, late payments flagged, no
refunds); admin corrections with reason,
append-only; doctors and admins without invoice access, admins with billing administration (§4); PDFBox PDFs and receipts
in TND; CSV with file number only, corrected payments identifiable, formula-injection protection; no taxes, no invented
wording; no billing e-mails/SMS; no automatic deletion; audit of the listed operations; no secrets/card data in logs; no
Metabase access.

### 20.2 Production limitations (to be reviewed separately before any production use)

Stripe account eligibility (Tunisia is not a Stripe account country; whether a foreign account may collect for a Tunisian
practice); the USD presentment of a TND amount (USD is worth substantially more than TND in real terms); Tunisian
foreign-exchange rules for card payments in foreign currency; consumer information and professional fee rules;
accounting and tax treatment; invoice mentions; the residual double-charge case of §9.9 (acceptable for a test-mode
demonstration, to be reassessed for real money). The code refuses live keys and live events, so the arrangement cannot be
used in production by configuration alone.

## 21. Implementation order (after approval)

Branch `phase-6-billing` from `fix-slot-deadlock-retry`. V21–V24 and `Money` → price list → invoices (numbering,
immutability, draft lines) → PDFs → desk payments and corrections → admin views, audit and export → Stripe test double
(documented rules, held/delayed requests, separate clock) → `StripeGateway`, attempts, send counting, resolution, closing,
sweep, webhook, alerts → patient endpoints → tests throughout → `mvn -B clean verify` (repeated concurrency tests) → docs →
dev startup (V21–V24) → report. Dependencies added at that point: `com.stripe:stripe-java`, `org.apache.pdfbox:pdfbox`
(versions recorded). A Stripe test call is made only during implementation with your test key, if you agree then. Commit
only when you ask.

## 22. Changes

### Revision 4
1. Admin invoice access: metadata-only billing administration (§4). 2. One global lock order (§17). 3. Webhook before Tx B
matched by metadata; unknown sessions redelivered (§9.7). 4. `DELETE` on `invoice_line` only, draft-guarded (§6.5).
5. Cancelled issued invoices keep their number (§6.4). 6. Checkout recovery by idempotent replay (superseded). 7. CSV
`payment_status` and `counted_amount` (§11).

### Revision 5
Checkout expiry and recovery: `expires_at = T0 + 40 min`, creates only before `T0 + 5 min`, list lookup after the window,
closing only on Stripe's confirmation, 50-minute limit (its justification is replaced in revision 6).

### Revision 6 (delayed requests and the HTTP timeout)
* **Problem**: revision 5 assumed a request "reaches Stripe within 30 seconds" because of the client timeout, and allowed
  `FAILED` after a 4xx even if an earlier send was still unanswered; a timed-out request may still be processed later.
* **§9.2**: the timeout is no longer evidence of anything. Safety rests on two Stripe-enforced facts: F1 (a request
  processed less than 30 minutes before `expires_at` is rejected and creates nothing) and F2 (no session can be completed
  after `expires_at`), together with one key and one absolute `expires_at` per attempt. Closing decisions use **Stripe's
  clock** (response `Date` header; the server-clock fallback introduced here was removed in revision 7).
* **§9.3–§9.4**: `sends_started`/`sends_answered` counters committed around every send; a timeout leaves the send
  outstanding; `FAILED` only if every send was answered with a definite rejection; 409 and 429 are ambiguous.
* **§9.5**: delayed requests explained (saved result, 409, late validation rejection, key pruning); list window widened
  (`T0 − 15 min` to `expires_at + 15 min`); closing by Stripe's clock.
* **§9.9**: G1–G4 restated; the 50-minute limit (`expires_at + GRACE` on Stripe's clock) is shown safe for payability
  without any delay assumption; the remaining dependency — a paid session becoming visible in the list or via webhook
  within `GRACE` — is stated as an operational assumption, with its residual case (possible double charge, never a double
  credit, always flagged) and the option of a longer `GRACE`.
* **§14**: send counters and their CHECKs; `expires_at`, `send_deadline` and key immutable.
* **§18**: Stripe double with held/delayed requests and its own clock; tests for processing after the HTTP timeout and
  after `send_deadline`, late validation rejection, requests in progress at the 50-minute boundary, clock difference, and
  the residual case.

### Revision 7 (Stripe time for closing decisions)
* **Problem**: revision 6 fell back to the server clock plus 5 minutes when Stripe's `Date` header was unavailable, which is
  unsafe if the server clock is more than 5 minutes ahead of Stripe's; its 8-minute skew test contradicted that fallback.
* **§9.2, §9.5, §9.5.1, §9.9**: closing an unresolved attempt because of expiry uses only Stripe's time from the `Date` header
  of the response the decision is based on; without it the attempt stays blocked (409, `Retry-After: 60`) and the
  decision is retried later. The 5-minute server-clock fallback and its 55-minute figure are removed.
* **§9.10**: the SDK's access to response headers is a prerequisite, checked before implementation continues.
* **§18**: 8-minute skew test corrected (server ahead: not closed until Stripe's time; server behind: closed on Stripe's
  time); new test with the `Date` header unavailable (never closed, closed once the header returns).
* **§19**: documentation updated accordingly. Unchanged: 40-minute expiry, 5-minute send window, 10-minute grace,
  patient flow and all other decisions.

### Revision 8 (uncredited payments, list completeness, settings scope)
* **§2, §6.2, §7, §9.6, §9.8, §16**: a `COMPLETED` attempt with `credited = false` (or any unresolved payment alert on the
  invoice) blocks desk payments, cancellation and new Checkout attempts (409 `PAYMENT_ALERT_UNRESOLVED`; patient view
  reason `PAYMENT_UNDER_REVIEW`) until an admin resolves the alert with a mandatory note; resolution never credits the
  disputed Stripe payment.
* **§9.5**: the not-found rule requires a complete list operation — every page retrieved successfully and a usable
  `Date` header on the last page; otherwise the attempt stays non-final and the lookup restarts later. A found result may
  be applied from a successfully retrieved page.
* **§4, §13, §14**: `practice_tax_id` and `invoice_footer` explicitly identified as an extension of the Phase 1 practice
  settings (name, address, phone), admin-only through the existing settings endpoints.
* **§18**: tests for uncredited-payment blocking and resolution, pagination failures and the last-page `Date` header, and
  settings permissions.
* Unchanged: patient flow, 40-minute expiry, 5-minute send window, 10-minute grace, TND/USD nominal 1:1 mapping,
  test-mode-only restriction, accepted residual risk and all other decisions.
