# AI assistants (help and statistics)

Audience: the whole team, future maintainers. State: optional module, **off by default**.
Two assistants run on a local model (Ollama on the practice's server). No question, answer or figure leaves the server.

| Assistant | Endpoint | Who | What it answers from |
|---|---|---|---|
| Help | `POST /api/v1/assistant/help` | everyone, including visitors (public) | the guide pages in `src/main/resources/assistant/kb/` |
| Statistics | `POST /api/v1/assistant/analytics` | `DOCTOR`, `ADMIN` | the aggregated `reporting.*` views (the same as the in-app statistics pages of OBS-25, Metabase and the CSV export) |

Both are switched on together by `APP_ASSISTANT_ENABLED=true` (backend) and `VITE_ASSISTANT_ENABLED=true` (frontend).
When the flag is off, the frontend shows nothing and the endpoints answer `503 ASSISTANT_DISABLED`; the rest of the
application does not depend on them.

## Setup

1. Install [Ollama](https://ollama.com) on the server and pull the two models:
   ```
   ollama pull llama3.1:8b
   ollama pull bge-m3
   ```
2. Backend environment (defaults in `application.yml`, section `app.assistant`):

   | Variable | Default | Meaning |
   |---|---|---|
   | `APP_ASSISTANT_ENABLED` | `false` | turns both assistants on |
   | `APP_ASSISTANT_OLLAMA_URL` | `http://localhost:11434` | Ollama server |
   | `APP_ASSISTANT_CHAT_MODEL` | `llama3.1:8b` | answers and question reading |
   | `APP_ASSISTANT_EMBEDDING_MODEL` | `bge-m3` | search in the guide (multilingual) |
   | `APP_ASSISTANT_ANALYTICS_USE_MODEL` | `true` | `false`: statistics questions are read by keyword rules only |

3. Frontend: `VITE_ASSISTANT_ENABLED=true` in `frontend/.env.local` (see `.env.example`).

At startup the guide is indexed in memory in the background (log line `Assistant knowledge index built: … sections from
… pages`). If Ollama is down, the help assistant answers `503 ASSISTANT_UNAVAILABLE` and the statistics assistant falls
back to its keyword rules; nothing else is affected.

## Languages

Both endpoints take `language`: `fr` (default), `en` or `de`, the language chosen in the interface. The help answer is
written in that language whatever the language of the question; the fixed messages (emergency, not found) exist in the
three languages. The statistics endpoint returns figures only: the sentence is composed by the frontend in the chosen
language.

## Help assistant

Request `{ "question": "Comment annuler mon rendez-vous ?", "language": "fr" }` (question: 1 to 500 characters).
Response:

```json
{ "kind": "ANSWER", "answer": "…", "aiGenerated": true,
  "sources": [ { "id": "patient.cancel", "title": "Cancel an appointment", "section": "…", "score": 0.71 } ] }
```

`kind` is `ANSWER`, `NOT_COVERED` (nothing relevant in the guide: fixed message, no model call) or `EMERGENCY` (fixed
message with SAMU 190, no model call; detected in French, English and German).

* The role of the caller (or `visitor`) filters the guide pages **before** the search: a patient never receives a page
  written for staff (front matter `audience`).
* The model is told to answer only from the pages given, never to give medical advice, never to compute dates, and to
  quote screen names exactly.
* Screen names in the guide are written as `{{menu.myAppointments}}` and replaced by the label of the chosen language
  from `assistant/ui-labels_{fr,en,de}.properties` (the same texts as the frontend). `GuidePagesTest` fails if a page uses
  a label that does not exist.

### Editing the guide

One Markdown file per topic under `assistant/kb/<module>/`, with front matter:

```
---
id: patient.cancel
title: Cancel an appointment
module: patient
audience: [patient]
status: implemented
---
```

Write only what the application really does. A change of screen or rule must be reflected in the guide page, otherwise
the assistant will describe the old behaviour.

## Statistics assistant (G-33)

Request `{ "question": "Quel a été le taux d'absence du cabinet le mois dernier, par jour de la semaine ?", "language": "fr" }`.

The question is **never turned into SQL**. It is read into three values, each from a closed list:

* function: `APPOINTMENTS`, `NO_SHOW_RATE`, `CANCELLATIONS`, `OCCUPANCY`, `LEAD_TIME`, `REVENUE`;
* period: `THIS_WEEK`, `LAST_WEEK`, `THIS_MONTH`, `LAST_MONTH`, `LAST_3_MONTHS` (default), `LAST_6_MONTHS`, `THIS_YEAR`,
  `LAST_12_MONTHS` (Africa/Tunis calendar);
* breakdown: `MONTH`, `WEEKDAY`, `WEEK`, `STATUS`.

The model proposes them (JSON); anything outside the lists is rejected and the keyword rules (FR/EN/DE) decide instead
(`method`: `MODEL` or `RULES`). Each function is one fixed, parameterised query on `reporting.appointments_daily`,
`reporting.doctor_workload_weekly`, `reporting.booking_lead_time_monthly` or `reporting.invoicing_monthly`.

Response (figures only, never names, identifiers or medical content):

```json
{ "function": "NO_SHOW_RATE", "breakdown": "WEEKDAY",
  "period": { "key": "LAST_MONTH", "from": "2026-10-01", "to": "2026-10-31" },
  "scope": "PRACTICE", "unit": "PERCENT",
  "summary": { "rate": 0.0769, "noShow": 11, "seen": 143 },
  "series": [ { "label": "1", "value": 0.1154, "extra": { "noShow": 3, "seen": 26 } } ],
  "method": "MODEL", "refused": null }
```

* `DOCTOR`: only their own figures (`scope: "ME"`), and no amounts: `REVENUE` returns `refused: "AMOUNTS_ADMIN_ONLY"`
  (same rule as the doctor dashboard). `ADMIN`: the whole practice. `SECRETARY` and `PATIENT`: `403`.
* Every question is audited: `READ ANALYTICS_ASSISTANT` in `audit_log` (the question text is not stored).
* The service has no surrounding transaction: the model call does not hold a database connection, and the audit entry is
  written in its own transaction.

## Tests

`AnalyticsRulesTest` (question reading, periods, rounding), `HelpAssistantRulesTest` (emergencies, languages, labels) and
`GuidePagesTest` (front matter, audiences, labels) need neither Ollama nor a database.
