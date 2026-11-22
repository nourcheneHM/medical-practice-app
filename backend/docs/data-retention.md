# Data retention

Audience: the practice (decision owner), Members 3 and 4, future maintainers. State: Phase 4.
This document records what the application keeps and for how long. **It is not a legal assessment and does not claim
compliance with any regulation.** The practice must confirm the periods below with the applicable rules before real use.

## Patient files

* Patient profiles are **never deleted** by the application. A secretary can **archive** a profile (`active = false`):
  it disappears from default searches and from doctors' lists, and can be restored. The application database role cannot
  delete patient rows at all (privilege revoked in migration V7).
* **Retention period: 10 years after the patient's last consultation.** Decided by the practice on 18 nov. 2026
  (the earlier proposal of 20 years, based on the French reference for health establishments, was not retained).
  The cahier des charges asks the application to follow the GDPR principles, including storage limitation.
* The practice operates in Tunisia (timezone Africa/Tunis). This decision does not replace a legal check: if the applicable
  rules (notably the Organic Law n° 2004-63 of 27 July 2004 on the protection of personal data, and the professional rules
  applicable to physicians) require a longer period for some records, those rules prevail and this document is updated.
* "Last consultation" is the latest **finalized consultation** (Phase 4); for a patient without one, the latest appointment
  with status `TERMINE` (Phase 3); otherwise the last update of the profile.
* **No automatic purge is implemented in this phase** (approved decision). A purge, anonymisation or export procedure at the
  end of the period is a future, separately approved feature; it will have to handle the medical records (Phase 4), invoices
  (Phase 6, which have their own accounting retention) and the audit log consistently.

## Related records

| Record | Kept | Why |
|---|---|---|
| Consent (`consent`) | With the patient file | Proof of consent; insert-only, history never rewritten |
| Doctor–patient assignments | With the patient file | History of who could access the file; revoked rows are kept |
| Appointments and their history (`appointment`, `appointment_change`) | With the patient file | Never deleted; history is append-only |
| Appointment e-mail notifications (`notification`, Phase 5) | With the patient file (10 years) | Delivery history, never deleted; no e-mail address, no body, no medical data |
| Account-linking requests | With the patient file | Trace of how an account was attached to a file |
| Medical history entries and their revisions | With the patient file | Never deleted (set `INACTIVE`); revisions append-only |
| Consultations, revisions and addenda | With the patient file | Never deleted; finalized consultations locked, corrections appended |
| Prescriptions | With the patient file | Never deleted; cancelled ones are kept and marked |
| Medical documents (rows and encrypted files) | With the patient file | Never deleted; withdrawn ones are kept, hidden from the patient |
| Invoices, lines of issued invoices, invoice history (`invoice`, `invoice_line`, `invoice_event`, Phase 6) | Kept, **period to be confirmed** by the practice and its accountant | Accounting records; never deleted (cancelled invoices are kept); no automatic deletion |
| Payments, corrections, Stripe attempts and events, billing alerts, export log (Phase 6) | Kept, period to be confirmed | Financial history, append-only; no card data is ever stored |
| Audit log (`audit_log`) | At least as long as the medical data it describes | Accountability of access to medical data |
| E-mail and reset links (`verification_token`) | Expired links have no further use | A cleanup job may be added later; they contain only hashes |
| User accounts | Disabled, not deleted | Accounts are referenced by records above (created_by, recorded_by…) |

## What this means for backups

Backups contain the same data and must follow the same retention, and encryption keys must be kept for as long as any
backup encrypted with them is kept (`security.md` section 6).
