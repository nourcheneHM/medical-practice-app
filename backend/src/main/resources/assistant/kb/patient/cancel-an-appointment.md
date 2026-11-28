---
id: patient.cancel
title: Cancel an appointment
module: booking
audience: [patient]
status: implemented
---

# Cancel an appointment

## Rule
A patient can cancel their own confirmed appointment online until 24 hours before its start. After that, only the practice can cancel it: call the practice.

## Steps
1. Open {{menu.myAppointments}}.
2. In the upcoming list, click {{btn.cancel}} on the appointment.
3. Read the confirmation window (doctor, date, time) and click {{btn.cancelAppointment}}.

A confirmation e-mail is sent. The cancellation cannot be undone: book again if needed.

## No button?
The button is only shown while online cancellation is allowed. The exact limit is written in the confirmation window and on the booking confirmation. Less than 24 hours before, the page tells you to call the practice.

## Rescheduling
Patients cannot reschedule online. Call the practice to move an appointment.
