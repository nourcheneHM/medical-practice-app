---
id: general.statistics
title: Statistics and the statistics assistant
module: general
audience: [doctor, admin]
status: implemented
---

# Statistics and the statistics assistant

## Dashboards
{{menu.statistics}} opens Metabase, where each person logs in with their own Metabase account: a doctor sees their own figures, the administrator the whole practice.

## Statistics assistant
{{menu.assistant}} (also on the home page) answers questions in everyday language about appointments, no-shows, cancellations, occupancy and booking lead time; the administrator can also ask about revenue. It only uses aggregated figures, never names or medical content. Click {{btn.viewData}} to see the figures behind the chart.

## Definitions
- No-show rate = no-shows / (completed + no-shows); cancelled appointments are not counted.
- Occupancy = booked minutes / working minutes of the week (current working hours).
- Booking lead time = median time between booking and appointment.
