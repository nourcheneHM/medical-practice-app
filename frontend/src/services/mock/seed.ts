import type {
  Appointment, AppointmentStatus, AppointmentType, AuditEntry, Availability, Consent, Consultation, DataSubjectRequest,
  Doctor, Invoice, MedicalDocument, MedicalRecord, NotificationItem, Patient, PracticeSettings, ReminderRule, StaffAccount,
  TimeOff,
} from "../../types/domain";
import { addDays, isoWeekday, localDateKey, tunisInstant } from "../../utils/format";

/** Everything the mock backend stores. Synthetic data only (CO-3): every name below is invented. */
export interface MockDb {
  version: number;
  generatedOn: string;
  users: StaffAccount[];
  doctors: Doctor[];
  types: AppointmentType[];
  availability: Availability[];
  timeOff: TimeOff[];
  patients: Patient[];
  appointments: Appointment[];
  records: MedicalRecord[];
  consultations: Consultation[];
  documents: MedicalDocument[];
  invoices: Invoice[];
  invoiceCounter: number;
  notifications: NotificationItem[];
  audit: AuditEntry[];
  consents: Record<string, Consent[]>;
  requests: DataSubjectRequest[];
  settings: PracticeSettings;
  reminderRules: ReminderRule[];
  pendingRegistrations: { email: string; token: string }[];
}

export const DB_VERSION = 4;

/** Same e-mail addresses as the backend dev seeder (auth/dev/DemoAccounts.java). */
export const DEMO = {
  admin: "admin@demo.test",
  doctor1: "salma.benali@demo.test",
  doctor2: "karim.trabelsi@demo.test",
  secretary: "rim.ouertani@demo.test",
  patient: "amine.gharbi@demo.test",
};

function rng(seed: number) {
  let a = seed >>> 0;
  return () => {
    a = (a + 0x6d2b79f5) >>> 0;
    let t = a;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

const PATIENTS: [string, string, "FEMALE" | "MALE", string][] = [
  ["Amine", "Gharbi", "MALE", "1992-03-14"], ["Yassine", "Belhadj", "MALE", "1988-07-02"], ["Salma", "Jlassi", "FEMALE", "1995-11-20"],
  ["Mehdi", "Gharbi", "MALE", "1979-01-09"], ["Nour", "Chaabane", "FEMALE", "2001-05-30"], ["Karim", "Bouaziz", "MALE", "1966-09-12"],
  ["Amel", "Kefi", "FEMALE", "1990-02-17"], ["Hedi", "Sassi", "MALE", "1958-12-03"], ["Rim", "Mabrouk", "FEMALE", "1999-08-25"],
  ["Ines", "Mansour", "FEMALE", "1985-04-11"], ["Omar", "Zribi", "MALE", "1993-10-06"], ["Leila", "Ferchichi", "FEMALE", "1972-06-19"],
  ["Sami", "Ayari", "MALE", "2004-01-28"], ["Fatma", "Ben Salem", "FEMALE", "1961-03-07"], ["Walid", "Khelifi", "MALE", "1983-12-15"],
  ["Hiba", "Dridi", "FEMALE", "1997-09-02"], ["Anis", "Mejri", "MALE", "1975-02-23"], ["Sarra", "Toumi", "FEMALE", "1989-06-08"],
  ["Bilel", "Saidi", "MALE", "2010-04-16"], ["Mariem", "Chebbi", "FEMALE", "2015-11-01"], ["Firas", "Abidi", "MALE", "1981-08-29"],
  ["Asma", "Riahi", "FEMALE", "1970-10-10"], ["Zied", "Mrad", "MALE", "1968-05-05"], ["Olfa", "Jaziri", "FEMALE", "1994-07-21"],
];

const REASONS = ["Persistent cough", "Seasonal allergy", "Blood pressure check", "Back pain", "Headaches", "Fever and sore throat", "Annual check-up", "Fatigue", "Skin rash", "Follow-up of treatment"];
const DIAGNOSES = ["Acute bronchitis", "Allergic rhinitis", "Essential hypertension, controlled", "Lumbar strain", "Tension headache", "Viral pharyngitis", "No abnormality found", "Iron deficiency suspected", "Contact dermatitis", "Stable, continue treatment"];
const MEDS = [["Amoxicillin 500 mg", "1 capsule", "3 times a day", 7], ["Cetirizine 10 mg", "1 tablet", "once a day", 14], ["Paracetamol 1 g", "1 tablet", "up to 3 times a day", 5], ["Ibuprofen 400 mg", "1 tablet", "twice a day", 5], ["Amlodipine 5 mg", "1 tablet", "once a day", 30]] as const;

export function seedDb(now = new Date()): MockDb {
  const r = rng(20261117);
  const pick = <T,>(list: readonly T[]) => list[Math.floor(r() * list.length)];
  const today = localDateKey(now);
  const iso = (d: Date) => d.toISOString();
  const daysAgo = (n: number, h = 9) => iso(new Date(tunisInstant(addDays(today, -n), `${String(h).padStart(2, "0")}:00`).getTime()));
  let seq = 0;
  const id = (p: string) => `${p}-${(++seq).toString(36).padStart(5, "0")}`;

  const staff = (uid: string, email: string, firstName: string, lastName: string, role: StaffAccount["role"], phone?: string): StaffAccount => ({
    id: uid, email, firstName, lastName, role, phone, enabled: true, emailVerified: true, lockedUntil: null,
    lastLoginAt: daysAgo(Math.floor(r() * 3)), createdAt: daysAgo(120),
  });
  const users: StaffAccount[] = [
    staff("u-admin", DEMO.admin, "Admin", "User", "ADMIN"),
    staff("u-doc-1", DEMO.doctor1, "Salma", "Ben Ali", "DOCTOR", "+216 20 000 001"),
    staff("u-doc-2", DEMO.doctor2, "Karim", "Trabelsi", "DOCTOR", "+216 20 000 002"),
    staff("u-sec", DEMO.secretary, "Rim", "Ouertani", "SECRETARY", "+216 20 000 003"),
  ];
  const doctors: Doctor[] = [
    { id: "d-1", userId: "u-doc-1", firstName: "Salma", lastName: "Ben Ali", specialty: "General practitioner", defaultFee: 50, active: true },
    { id: "d-2", userId: "u-doc-2", firstName: "Karim", lastName: "Trabelsi", specialty: "Pediatrician", defaultFee: 60, active: true },
  ];
  const types: AppointmentType[] = [
    { id: "t-consult", name: "Consultation", durationMinutes: 30, price: 50, color: "#0E7C86", active: true },
    { id: "t-follow", name: "Follow-up", durationMinutes: 20, price: 35, color: "#1D5FA8", active: true },
    { id: "t-vacc", name: "Vaccination", durationMinutes: 20, price: 30, color: "#B7791F", active: true },
    { id: "t-first", name: "First visit", durationMinutes: 45, price: 70, color: "#6D4CC2", active: true },
  ];
  const availability: Availability[] = [];
  for (let day = 1; day <= 5; day++) availability.push({ id: id("av"), doctorId: "d-1", dayOfWeek: day, startTime: "08:30", endTime: "17:00", breakStart: "12:30", breakEnd: "14:00" });
  availability.push({ id: id("av"), doctorId: "d-1", dayOfWeek: 6, startTime: "09:00", endTime: "12:00" });
  for (const day of [1, 2, 4, 5]) availability.push({ id: id("av"), doctorId: "d-2", dayOfWeek: day, startTime: "09:00", endTime: "16:00", breakStart: "12:00", breakEnd: "13:00" });
  const holiday = addDays(today, 16);
  const timeOff: TimeOff[] = [{ id: id("off"), doctorId: "d-2", start: iso(tunisInstant(holiday, "00:00")), end: iso(tunisInstant(addDays(holiday, 2), "23:59")), reason: "Medical conference" }];

  const patients: Patient[] = PATIENTS.map(([firstName, lastName, gender, dob], i) => ({
    id: `p-${i + 1}`,
    userId: i === 0 ? "u-pat-1" : i < 4 ? `u-pat-${i + 1}` : null,
    firstName, lastName, gender, dateOfBirth: dob,
    phone: `+216 ${20 + (i % 9)} ${String(100 + i * 37).padStart(3, "0")} ${String(400 + i * 13).padStart(3, "0")}`,
    phoneVerified: i < 3,
    email: `${firstName}.${lastName}`.toLowerCase().replace(/\s+/g, "") + "@example.test",
    address: `${10 + i} Rue de la Liberté, Tunis`,
    emergencyContact: i % 3 === 0 ? `Family member, +216 98 ${String(200 + i).padStart(3, "0")} 000` : undefined,
    nationalIdMasked: `•••• ${String(1000 + i * 271).slice(-4)}`,
    anonymized: false,
    createdAt: daysAgo(90 + i),
  }));
  patients[0].email = DEMO.patient;
  // The demo patient uses the Firebase TEST number (no real SMS, code 123456) and starts unverified.
  patients[0].phone = "+216 93 939 393";
  patients[0].phoneVerified = false;
  users.push({ ...staff("u-pat-1", DEMO.patient, "Amine", "Gharbi", "PATIENT", patients[0].phone) });
  for (let i = 1; i < 4; i++) users.push({ ...staff(`u-pat-${i + 1}`, patients[i].email!, patients[i].firstName, patients[i].lastName, "PATIENT", patients[i].phone) });

  // Each doctor follows part of the patients ("own patients").
  const pool: Record<string, Patient[]> = { "d-1": patients.slice(0, 18), "d-2": patients.slice(10).concat(patients.slice(0, 2)) };
  const docName = (d: Doctor) => `Dr. ${d.firstName} ${d.lastName}`;
  const appointments: Appointment[] = [];
  const nowMs = now.getTime();
  for (let offset = -42; offset <= 21; offset++) {
    const day = addDays(today, offset);
    for (const doctor of doctors) {
      for (const row of availability.filter((a) => a.doctorId === doctor.id && a.dayOfWeek === isoWeekday(day))) {
        let t = tunisInstant(day, row.startTime).getTime();
        const end = tunisInstant(day, row.endTime).getTime();
        const br = row.breakStart ? [tunisInstant(day, row.breakStart).getTime(), tunisInstant(day, row.breakEnd!).getTime()] : null;
        while (t < end) {
          const type = doctor.id === "d-2" && r() < 0.3 ? types[2] : r() < 0.55 ? types[0] : r() < 0.75 ? types[1] : types[3];
          const tEnd = t + type.durationMinutes * 60_000;
          if (tEnd > end) break;
          if (br && t < br[1] && br[0] < tEnd) { t = br[1]; continue; }
          const fill = offset <= 0 ? 0.72 : Math.max(0.25, 0.8 - offset * 0.025);
          if (r() < fill) {
            const p = pick(pool[doctor.id]);
            const monday = isoWeekday(day) === 1;
            let status: AppointmentStatus;
            const x = r();
            if (tEnd <= nowMs) status = x < (monday ? 0.13 : 0.06) ? "NO_SHOW" : x < 0.14 ? "CANCELLED" : "COMPLETED";
            else status = x < 0.05 ? "CANCELLED" : x < 0.15 ? "SCHEDULED" : "CONFIRMED";
            appointments.push({
              id: id("a"), patientId: p.id, patientName: `${p.firstName} ${p.lastName}`, doctorId: doctor.id, doctorName: docName(doctor),
              typeId: type.id, typeName: type.name, start: iso(new Date(t)), end: iso(new Date(tEnd)), status,
              channel: status === "SCHEDULED" || r() < 0.4 ? "STAFF" : "ONLINE",
              cancellationReason: status === "CANCELLED" ? pick(["Patient unavailable", "Feeling better", "Rescheduled by phone"]) : undefined,
              tags: type.id === "t-first" ? ["1st visit"] : undefined,
            });
          }
          t = tEnd;
        }
      }
    }
  }
  // Make sure the demo patient has an upcoming and a past appointment.
  const nextFree = appointments.find((a) => a.doctorId === "d-1" && Date.parse(a.start) > nowMs + 2 * 86_400_000 && a.status === "CONFIRMED");
  if (nextFree) Object.assign(nextFree, { patientId: "p-1", patientName: "Amine Gharbi", channel: "ONLINE" });

  const records: MedicalRecord[] = patients.map((p) => ({
    patientId: p.id,
    bloodType: pick(["A+", "A-", "B+", "O+", "O-", "AB+"]),
    allergies: r() < 0.3 ? pick(["Penicillin", "Pollen", "Nuts", "Latex"]) : "None known",
    medicalHistory: pick(["Appendectomy (2015)", "No significant history", "Childhood asthma", "Fracture of the left wrist (2019)"]),
    chronicConditions: r() < 0.25 ? pick(["Hypertension", "Type 2 diabetes", "Asthma"]) : "None",
    updatedAt: daysAgo(Math.floor(r() * 40)),
  }));
  const allergic = new Set(records.filter((x) => x.allergies !== "None known").map((x) => x.patientId));
  appointments.forEach((a) => { if (allergic.has(a.patientId) && a.status !== "CANCELLED") a.tags = [...(a.tags ?? []), "Allergies"]; });

  const consultations: Consultation[] = [];
  const invoices: Invoice[] = [];
  const notifications: NotificationItem[] = [];
  const done = appointments.filter((a) => a.status === "COMPLETED").sort((a, b) => a.start.localeCompare(b.start));
  let counter = 0;
  for (const a of done) {
    const c: Consultation = {
      id: id("c"), patientId: a.patientId, doctorId: a.doctorId, doctorName: a.doctorName, appointmentId: a.id, date: a.start,
      reason: pick(REASONS), notes: "Examination performed. Patient informed of the plan.", diagnosis: pick(DIAGNOSES),
      prescription: r() < 0.5 ? { instructions: "Take with water after meals.", items: [0, 1].slice(0, r() < 0.7 ? 1 : 2).map(() => { const m = pick(MEDS); return { medication: m[0], dosage: m[1], frequency: m[2], durationDays: m[3] }; }) } : null,
    };
    consultations.push(c);
    const type = types.find((x) => x.id === a.typeId)!;
    const age = (nowMs - Date.parse(a.start)) / 86_400_000;
    const x = r();
    let status: Invoice["status"] = age > 25 ? (x < 0.86 ? "PAID" : x < 0.92 ? "PARTIALLY_PAID" : "OVERDUE") : age > 7 ? (x < 0.7 ? "PAID" : x < 0.85 ? "SENT" : "PARTIALLY_PAID") : x < 0.6 ? "PAID" : x < 0.88 ? "SENT" : "DRAFT";
    const issued = status !== "DRAFT";
    const issueDate = localDateKey(a.start);
    const due = addDays(issueDate, 15);
    if (status === "SENT" && due < today) status = "OVERDUE";
    const paidAmount = status === "PAID" ? type.price : status === "PARTIALLY_PAID" ? Math.round(type.price * 0.4) : 0;
    const paidAt = iso(new Date(Date.parse(a.end) + Math.floor(r() * 3) * 86_400_000));
    invoices.push({
      id: id("inv"), number: issued ? `INV-${issueDate.slice(0, 4)}-${String(++counter).padStart(6, "0")}` : null,
      patientId: a.patientId, patientName: a.patientName, doctorId: a.doctorId, doctorName: a.doctorName, consultationId: c.id,
      issueDate: issued ? issueDate : null, dueDate: issued ? due : null, status,
      lines: [{ description: type.name, quantity: 1, unitPrice: type.price }], total: type.price, paid: paidAmount, currency: "TND",
      payments: [
        // Some online attempts are declined first (Stripe test mode): the history keeps them as failed.
        ...(issued && r() < 0.12 ? [{ id: id("pay"), amount: type.price - paidAmount > 0 ? type.price - paidAmount : type.price, method: "ONLINE" as const, status: "FAILED" as const, paidAt: iso(new Date(Date.parse(a.end) + 3_600_000)) }] : []),
        ...(paidAmount ? [{ id: id("pay"), amount: paidAmount, method: pick(["CASH", "CARD", "CASH", "TRANSFER", "ONLINE"] as const), status: "SUCCEEDED" as const, paidAt }] : []),
      ],
    });
  }

  for (const a of appointments.filter((x) => x.status === "CONFIRMED" || x.status === "COMPLETED" || x.status === "NO_SHOW")) {
    const p = patients.find((x) => x.id === a.patientId)!;
    const start = Date.parse(a.start);
    if (a.channel === "ONLINE" && start > nowMs - 7 * 86_400_000) {
      notifications.push({ id: id("n"), patientId: p.id, patientName: a.patientName, appointmentId: a.id, type: "CONFIRMATION", channel: "EMAIL", status: "SENT", recipient: p.email!, scheduledAt: iso(new Date(start - 5 * 86_400_000)), sentAt: iso(new Date(start - 5 * 86_400_000 + 30_000)), retryCount: 0 });
    }
    if (start > nowMs - 3 * 86_400_000 && start < nowMs + 3 * 86_400_000) {
      for (const [offset, channel] of [[1440, "EMAIL"], [120, "SMS"]] as const) {
        const at = start - offset * 60_000;
        const failed = r() < 0.04;
        const sent = at <= nowMs;
        notifications.push({
          id: id("n"), patientId: p.id, patientName: a.patientName, appointmentId: a.id, type: "REMINDER", channel,
          status: sent ? (failed ? "FAILED" : "SENT") : "PENDING", recipient: channel === "EMAIL" ? p.email! : p.phone!, scheduledAt: iso(new Date(at)),
          sentAt: sent && !failed ? iso(new Date(at + 40_000)) : null, retryCount: sent && failed ? 3 : 0,
          lastError: sent && failed ? (channel === "SMS" ? "Invalid phone number" : "Mailbox unavailable") : null,
        });
      }
    }
  }

  const documents: MedicalDocument[] = [];
  patients.forEach((p, i) => {
    for (let k = 0; k < (i % 3) + (i === 0 ? 2 : 0); k++) {
      const category = pick(["LAB_RESULT", "SCAN", "REPORT", "OTHER"] as const);
      documents.push({ id: id("doc"), patientId: p.id, fileName: `${category.toLowerCase()}-${p.lastName.toLowerCase().replace(/\s/g, "")}-${k + 1}.pdf`, contentType: "application/pdf", sizeBytes: 80_000 + Math.floor(r() * 900_000), category, uploadedBy: "Dr. Salma Ben Ali", uploadedAt: daysAgo(5 + k * 9 + i), sharedWithPatient: k % 2 === 0 });
    }
  });

  const audit: AuditEntry[] = [];
  const actors = [["u-doc-1", "Dr. Salma Ben Ali", "DOCTOR"], ["u-doc-2", "Dr. Karim Trabelsi", "DOCTOR"], ["u-sec", "Rim Ouertani", "SECRETARY"], ["u-admin", "Admin User", "ADMIN"]] as const;
  for (let k = 0; k < 60; k++) {
    const [actorId, actorName, actorRole] = pick(actors);
    const p = pick(patients);
    const read = actorRole === "DOCTOR" && r() < 0.6;
    const action = read ? "READ" : actorRole === "SECRETARY" && r() < 0.08 ? "ACCESS_DENIED" : r() < 0.7 ? "LOGIN" : r() < 0.85 ? "LOGIN_FAILED" : "UPDATE";
    audit.push({ id: id("au"), occurredAt: iso(new Date(nowMs - Math.floor(r() * 14 * 86_400_000))), actorId, actorName, actorRole, action, entityType: read ? "MedicalRecord" : action === "ACCESS_DENIED" ? "HTTP" : "User", entityId: read ? p.id : actorId, patientId: read || action === "ACCESS_DENIED" ? p.id : null, success: action !== "LOGIN_FAILED" && action !== "ACCESS_DENIED", details: action === "LOGIN_FAILED" ? { reason: "bad_password" } : action === "ACCESS_DENIED" ? { method: "GET", path: `/api/patients/${p.id}/medical-record` } : undefined });
  }
  audit.sort((a, b) => b.occurredAt.localeCompare(a.occurredAt));

  const consentsOf = (sms: boolean): Consent[] => [
    { type: "DATA_PROCESSING", granted: true, policyVersion: "v1", at: daysAgo(90) },
    { type: "EMAIL_REMINDERS", granted: true, policyVersion: "v1", at: daysAgo(90) },
    { type: "SMS_REMINDERS", granted: sms, policyVersion: "v1", at: daysAgo(90) },
  ];

  return {
    version: DB_VERSION, generatedOn: today, users, doctors, types, availability, timeOff, patients, appointments, records,
    consultations, documents, invoices, invoiceCounter: counter, notifications, audit,
    consents: { "p-1": consentsOf(true), "p-2": consentsOf(false), "p-3": consentsOf(true), "p-4": consentsOf(false) },
    requests: [
      { id: id("dsr"), patientId: "p-3", patientName: "Salma Jlassi", type: "EXPORT", status: "PENDING", requestedAt: daysAgo(2) },
      { id: id("dsr"), patientId: "p-4", patientName: "Mehdi Gharbi", type: "EXPORT", status: "COMPLETED", requestedAt: daysAgo(20), completedAt: daysAgo(18) },
    ],
    settings: { practiceName: "CabinetCare", timezone: "Africa/Tunis", cancellationDeadlineHours: 24, retentionYears: 10, sessionTimeoutMinutes: 15 },
    reminderRules: [{ id: "rr-1", offsetMinutes: 1440, channel: "EMAIL", active: true }, { id: "rr-2", offsetMinutes: 120, channel: "SMS", active: true }],
    pendingRegistrations: [],
  };
}
