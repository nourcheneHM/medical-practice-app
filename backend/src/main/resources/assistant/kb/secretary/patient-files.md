---
id: secretary.patients
title: Patient files
module: records
audience: [secretary, doctor]
status: implemented
---

# Patient files

{{menu.patients}} lists the patient files. The secretary manages the administrative files (no medical content); a doctor only sees the patients they follow, by assignment or appointment.

## Create a file (secretary)
Click {{btn.newPatient}}, enter the identity and contact details, tick {{check.consent}} (required), then save. The file gets a number such as P-000123.

## Possible duplicate
If a file already has the same names and date of birth, the file numbers are shown: check, and confirm only if it is really another person.

## Archive
A file is never deleted: {{btn.archive}} removes it from searches and doctors lose access. Archived files are in {{tab.archived}} and can be restored with {{btn.restore}}.
