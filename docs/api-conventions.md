# API conventions

Audience: Member 2 (frontend), Member 3 (API review and backend testing).

## General
* Base path `/api/v1`. JSON in and out (`Content-Type: application/json`). Ids are UUIDs.
* Instants are ISO-8601 UTC (`2026-11-18T09:30:00Z`). The practice timezone is `Africa/Tunis`.
* Authentication: see `auth.md`. Authorization is always enforced by the backend.
* The live contract is the OpenAPI document: `http://localhost:8080/swagger-ui.html` (dev profile).

## Errors: RFC 7807 problem+json
Every error, whether raised by a controller or by the security layer, has `Content-Type: application/problem+json`:
```json
{
  "type": "about:blank",
  "title": "Bad Request",
  "status": 400,
  "detail": "Request validation failed.",
  "code": "VALIDATION_FAILED",
  "errors": [ { "field": "email", "message": "must be a well-formed email address" } ]
}
```
* **Use `code` in the frontend.** It is stable. `title`/`detail` are human-readable and may change.
* `errors` is present only for validation failures (one entry per invalid field).
* Server errors never contain stack traces or internal messages.

## Error codes
| HTTP | `code` | When |
|---|---|---|
| 400 | `VALIDATION_FAILED` | Body or parameter fails validation (see `errors`) |
| 400 | `MALFORMED_REQUEST` | Unreadable JSON, wrong parameter type |
| 400 | `BAD_REQUEST` | Other client errors (e.g. missing required query parameter) |
| 401 | `UNAUTHENTICATED` | Missing/invalid/expired token, unknown or disabled account |
| 403 | `ACCESS_DENIED` | Authenticated, but not allowed |
| 404 | `NOT_FOUND` | Unknown route or resource |
| 405 | `METHOD_NOT_ALLOWED` | Wrong HTTP method |
| 406 | `NOT_ACCEPTABLE` | Unsupported `Accept` |
| 409 | `CONFLICT` | Generic conflict |
| 415 | `UNSUPPORTED_MEDIA_TYPE` | Wrong `Content-Type` |
| 500 | `INTERNAL_ERROR` | Unexpected error (logged server-side) |

Reserved business codes (used from the phase indicated): `ACCOUNT_LOCKED` (1), `DUPLICATE_PATIENT`, `PATIENT_PROFILE_PENDING` (2),
`SLOT_CONFLICT`, `PATIENT_OVERLAP`, `INVALID_STATUS_TRANSITION` (3). Each phase documents its new codes here.
