# API reference: OBS-30 (practice stamp)

Design: `project-reference/obs-30-approved-plan.md`.

## What it does

The administrator uploads the practice stamp, an image. The server prints it on every **issued invoice** and every
**payment receipt**, whoever downloads the PDF (secretary or patient). No frontend change is needed for those downloads.

- Each document keeps the version that was active when it became final: when the invoice was issued, or when the
  payment was recorded (by the desk or by the Stripe webhook). Replacing or retiring the stamp never changes a document
  already issued.
- Drafts never carry a stamp.
- Documents created before this feature carry none.
- The stamp is an image, not an electronic signature; no legal value is claimed.

## Endpoints (base `/api/v1`, ADMIN only)

Doctors, secretaries and patients get `403`; an anonymous call gets `401`.

| Method | Path | Answer |
|---|---|---|
| GET | `/settings/stamp` | `200` `{id, widthPx, heightPx, sizeBytes, uploadedAt, uploadedById, uploadedByName}`; `404 STAMP_NOT_SET` when there is none |
| GET | `/settings/stamp/image` | `200 image/png` (inline, `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`); `404 STAMP_NOT_SET` |
| PUT | `/settings/stamp` | `multipart/form-data`, part `file`. `201` with the metadata above. The previous stamp is retired in the same transaction. |
| DELETE | `/settings/stamp` | `204`. Retires the active stamp (nothing is deleted); `404 STAMP_NOT_SET` when there is none. |

Fetch the image with the token, as for the other files (`fetchFile`), never with the token in a URL.

## Accepted files

- **Format:** PNG or JPEG, decided from the file's content, not from its name or declared type. A transparent PNG is
  best.
- **Size:** at most **512 KB**, also after conversion to PNG.
- **Dimensions:** 50 to 2,000 pixels per side, at most 4 megapixels. They are checked before decoding and again after.
- **Storage:** the image is decoded and re-encoded as a new PNG; no metadata of the uploaded file is kept.

The global multipart limit of the application (11 MB, for medical documents) is unchanged. The 512 KB limit is checked
by the service, which answers `413 STAMP_FILE_TOO_LARGE`.

## In the PDFs

- The stamp is drawn on the last page, right-aligned, after all the content: the total, the footer and any
  cancellation note on an invoice; the amounts and any correction note on a receipt.
- It fits within 45 × 30 mm, with its proportions kept.
- It is placed in the normal flow of the page, so it never covers text. A new page starts when the current one is too
  full.
- A PDF downloaded twice is still byte-identical.

## Error codes (new)

| HTTP | `code` | When |
|---|---|---|
| 400 | `STAMP_FILE_INVALID` | Not a readable PNG/JPEG within the limits. `reason`: `EMPTY`, `TYPE`, `DIMENSIONS` or `UNREADABLE` (corrupt file, or a variant such as CMYK JPEG) |
| 413 | `STAMP_FILE_TOO_LARGE` | Above 512 KB (as sent or after conversion) |
| 404 | `STAMP_NOT_SET` | No active stamp (GET, image, DELETE) |
| 409 | `CONFLICT` | Only if a concurrent change ever bypassed the lock; try again |

## Audit

- Upload: `CREATE` on target `PRACTICE_STAMP`.
- Retirement, explicit or by replacement: `REVOKE` on `PRACTICE_STAMP`.
- No patient id and no content.
- Viewing the image is not audited, because it is admin-only and the image is not personal data.
