---
id: staff.agenda
title: Agenda and appointments
module: booking
audience: [doctor, secretary]
status: implemented
---

# Agenda and appointments

{{menu.agenda}} shows the appointments by day, week, month or as a list, always in the practice's time (Tunis). A doctor sees their own agenda; the secretary sees all doctors or one.

## Book for a patient
Click {{btn.newAppointment}}, search the patient, choose the doctor (secretary) and a free slot, then confirm. The patient receives a confirmation e-mail. Staff can book from now to 365 days ahead.

## Manage an appointment
Click it in the agenda:
- before it starts: {{btn.move}} to another free slot (the secretary may also change the doctor; a doctor only the time), or {{btn.cancel}}; the patient is informed by e-mail;
- after it has started: mark it {{status.completed}} or {{status.noShow}}.
The window also shows the history of changes and the e-mails sent for this appointment.

## Statuses
{{status.confirmed}} (every new booking), {{status.completed}}, {{status.noShow}}, {{status.cancelled}}.

## Invoicing
The secretary can invoice a completed appointment directly with {{btn.invoiceThis}}.
