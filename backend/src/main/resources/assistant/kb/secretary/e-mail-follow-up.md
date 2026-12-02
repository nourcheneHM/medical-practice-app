---
id: secretary.emails
title: E-mail follow-up
module: notifications
audience: [secretary]
status: implemented
---

# E-mail follow-up

Patients automatically receive e-mails for a confirmation, a cancellation, a rescheduling, and a reminder 24 hours before the appointment. E-mails never contain medical information.

## Follow-up page
{{menu.emails}} lists the e-mails with their state: pending, sending, sent, failed, not sent (no address, appointment changed, too late) or cancelled.

## A failed e-mail
Each e-mail is tried three times (at once, after 5 minutes, after 30 minutes). If it still fails, check the patient's e-mail address in their file, correct it, then click {{btn.resend}} on the failed e-mail. An e-mail can only be resent while it is still true (for example the appointment has not changed).
