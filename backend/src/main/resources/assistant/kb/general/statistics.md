---
id: general.statistics
title: Statistics
module: general
audience: [patient, doctor, secretary, admin]
status: implemented
---

# Statistics

## The statistics page
{{menu.statistics}} shows your statistics inside the application, with your usual account: there is nothing else to log in to. Choose the period at the top (the last 3, 6, 12 or 24 months). Every chart has a table with the same figures.

## What each role sees
- A patient sees their own figures: upcoming and past appointments, appointments per year and status, invoices (amount invoiced, paid and left to pay) and documents.
- A doctor sees only their own activity: appointments and their outcome, booking lead time, weekly occupancy and medical activity as counts. No amounts and no other doctor.
- The secretary sees the practice's appointments, patient records and e-mails, all doctors together.
- The administrator sees the whole practice: appointments, patients by age band, medical activity as counts, invoicing, payments, unpaid invoices and online payments. {{btn.openMetabase}} remains available as an optional tool.

## Privacy and definitions
The figures are aggregated: no patient names and no medical content. An age band with fewer than 5 patients is hidden.
- No-show rate = no-shows / (completed + no-shows); cancelled appointments are not counted.
- Cancellation rate = cancelled / booked appointments.
- Occupancy = booked minutes / working minutes of the week (current working hours).
- Booking lead time = time between booking and appointment (median and 90th percentile).
