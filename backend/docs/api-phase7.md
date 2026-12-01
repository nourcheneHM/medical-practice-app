# API reference: Phase 7 (reporting)

Audience: Member 2 (frontend), Member 3 (API review). Live contract: Swagger UI (`dev` profile). Conventions and errors:
`api-conventions.md`. Design: `project-reference/phase-7-approved-plan.md`. Views and Metabase: `reporting.md`.

## What changes for the frontend

* Phase 7 as approved: no new screen was needed. The statistics dashboards were in Metabase (ADMIN, DOCTOR, SECRETARY),
  not in the React application (decision D1). No existing endpoint changes.
* **Later change, OBS-25 (1 Dec. 2026):** every role now has a « Statistiques » page inside the application, with one
  endpoint per role (`api-obs-25.md`). Metabase stays an optional back-office tool of the administrator. The two
  endpoints below are unchanged.
* Optional, admin only: a "Télécharger les statistiques (CSV)" action using the two endpoints below.

## `GET /api/v1/reporting/datasets`

ADMIN only (403 for every other role, 401 without a token). The exportable datasets: the ADMIN views of the `reporting`
schema. The scoped DOCTOR and SECRETARY views are never exportable.

```json
[
  {"name": "invoicing_monthly", "period": "MONTH", "description": "Invoiced, paid and outstanding amounts per month and doctor"},
  {"name": "receivables_aging", "period": "NONE", "description": "Outstanding balance today by days since issue"}
]
```

`period`: `DAY`, `WEEK` (ISO, Monday), `MONTH` or `NONE` (a snapshot: `doctors`, `patient_age_bands`,
`receivables_aging`). 14 datasets: see `reporting.md` §1.1 for their columns.

## `GET /api/v1/reporting/export?dataset=…&from=YYYY-MM-DD&to=YYYY-MM-DD`

ADMIN only. Returns `text/csv; charset=UTF-8` as an attachment (`statistiques-<dataset with - for _>[-<from>-<to>].csv`,
e.g. `statistiques-invoicing-monthly-2026-01-01-2026-03-31.csv`),
`Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.

* `dataset` (required): a `name` from `/datasets`. Anything else is 400 `VALIDATION_FAILED` (field `dataset`).
* `from`, `to`: required for a dataset with a period, **forbidden** for a `NONE` dataset (400 otherwise). `to ≥ from`,
  at most **366 days**. A row is included when its day is in the period, or when its week or month starts in it or
  contains `from`. Days, weeks and months are Africa/Tunis.
* Content: aggregates only, the columns of the view in order, one header row. UTF-8 with BOM, `;` separator, CRLF,
  RFC 4180 quoting. Numbers in plain notation with a dot (`120.500`; amounts in `*_millimes` and `*_tnd`). Dates
  `YYYY-MM-DD`. A text cell starting with `=`, `+`, `-`, `@`, tab or CR is prefixed with `'` (spreadsheet formula
  protection). A suppressed age band has an empty `patients` cell and `suppressed` = `true`.
* No patient identifier, name, contact detail or medical content. Doctors appear by `doctor_id` and, in `doctors`, by
  display name (decision D2).
* Every export is recorded in `reporting_export_log` (who, when, dataset, period, row count; append-only) and in
  `audit_log` (`EXPORT`, target `REPORTING_EXPORT`), in the same transaction.

| Status | When |
|---|---|
| 200 | CSV |
| 400 `VALIDATION_FAILED` | unknown dataset; missing, reversed or too long period; period given for a snapshot dataset |
| 401 / 403 | no token / not an ADMIN |
