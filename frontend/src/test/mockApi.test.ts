import { beforeEach, describe, expect, it } from "vitest";
import { mockApi as api } from "../services/mock/mockApi";
import { getDb, setTestDb } from "../services/mock/db";
import { DEMO, seedDb } from "../services/mock/seed";
import { setSession } from "../services/session";
import { ApiError } from "../services/http";
import { askAnalyticsMock } from "../services/mock/analyticsAssistant";
import { noShowRate } from "../services/analytics";
import { addDays, todayKey } from "../utils/format";
import { toE164 } from "../services/phoneAuth";

/** The mock backend must enforce the same rules as the real one: these tests are the acceptance criteria. */
async function as(email: string) {
  setSession(null);
  return api.login(email, "demo");
}

async function rejects(p: Promise<unknown>, status: number, code?: string) {
  const err = await p.then(() => null, (e) => e);
  expect(err).toBeInstanceOf(ApiError);
  expect((err as ApiError).status).toBe(status);
  if (code) expect((err as ApiError).code).toBe(code);
}

beforeEach(() => {
  setTestDb(seedDb());
  setSession(null);
});

describe("medical content (FR-2.4, AC-4, AC-7)", () => {
  it("a secretary gets 403 on a medical record and the attempt is audited", async () => {
    await as(DEMO.secretary);
    await rejects(api.getMedicalRecord("p-1"), 403, "ACCESS_DENIED");
    const entry = getDb().audit[0];
    expect(entry).toMatchObject({ action: "ACCESS_DENIED", actorRole: "SECRETARY", patientId: "p-1", success: false });
  });
  it("the administrator gets 403 too, and cannot open patient files", async () => {
    await as(DEMO.admin);
    await rejects(api.getMedicalRecord("p-1"), 403);
    await rejects(api.getPatient("p-1"), 403);
  });
  it("a doctor reads the record of their own patient, and the read is audited", async () => {
    await as(DEMO.doctor1);
    const record = await api.getMedicalRecord("p-1");
    expect(record.patientId).toBe("p-1");
    expect(getDb().audit[0]).toMatchObject({ action: "READ", entityType: "MedicalRecord", patientId: "p-1", success: true });
  });
  it("a doctor cannot read the record of another doctor's patient", async () => {
    const db = getDb();
    const foreign = db.patients.find((p) => !db.appointments.some((a) => a.doctorId === "d-1" && a.patientId === p.id))!;
    await as(DEMO.doctor1);
    await rejects(api.getMedicalRecord(foreign.id), 403);
  });
});

describe("patients only see their own data (AC-5)", () => {
  it("lists only the patient's own appointments and invoices", async () => {
    await as(DEMO.patient);
    const appts = await api.myAppointments();
    const invoices = await api.myInvoices();
    expect(appts.length).toBeGreaterThan(0);
    expect(appts.every((a) => a.patientId === "p-1")).toBe(true);
    expect(invoices.every((i) => i.patientId === "p-1" && i.status !== "DRAFT")).toBe(true);
  });
  it("a patient cannot read the back-office agenda or another file", async () => {
    await as(DEMO.patient);
    await rejects(api.agenda({ from: todayKey(), to: todayKey() }), 403);
    await rejects(api.getPatient("p-2"), 403);
  });
  it("the administrator sees the agenda without patient names", async () => {
    await as(DEMO.admin);
    const list = await api.agenda({ from: addDays(todayKey(), -7), to: todayKey() });
    expect(list.length).toBeGreaterThan(0);
    expect(list.every((a) => a.patientName === "Patient" && a.patientId === "")).toBe(true);
  });
});

describe("booking (FR-1.3, AC-1, FR-1.6)", () => {
  it("two bookings of the same slot: exactly one succeeds, the other gets 409", async () => {
    await as(DEMO.patient);
    const [slot] = await api.getSlots("d-1", "t-consult", addDays(todayKey(), 3), 7);
    const results = await Promise.allSettled([api.book({ doctorId: "d-1", typeId: "t-consult", start: slot.start }), api.book({ doctorId: "d-1", typeId: "t-consult", start: slot.start })]);
    expect(results.filter((r) => r.status === "fulfilled")).toHaveLength(1);
    const failure = results.find((r) => r.status === "rejected") as PromiseRejectedResult;
    expect((failure.reason as ApiError).status).toBe(409);
  });
  it("a booked slot disappears from the free slots (AC-2)", async () => {
    await as(DEMO.patient);
    const from = addDays(todayKey(), 3);
    const [slot] = await api.getSlots("d-1", "t-consult", from, 7);
    await api.book({ doctorId: "d-1", typeId: "t-consult", start: slot.start });
    const after = await api.getSlots("d-1", "t-consult", from, 7);
    expect(after.some((s) => s.start === slot.start)).toBe(false);
  });
  it("a patient cannot cancel after the deadline, staff can", async () => {
    const db = getDb();
    const soon = db.appointments.find((a) => a.status === "CONFIRMED" && Date.parse(a.start) > Date.now() && Date.parse(a.start) - Date.now() < 20 * 3_600_000);
    if (!soon) return; // not every day of the demo data has one
    soon.patientId = "p-1";
    await as(DEMO.patient);
    await rejects(api.cancelAppointment(soon.id), 422, "DEADLINE_PASSED");
    await as(DEMO.secretary);
    expect((await api.cancelAppointment(soon.id, "Phone call")).status).toBe("CANCELLED");
  });
});

describe("billing and administration", () => {
  it("a payment above the balance is refused, a partial one updates the status", async () => {
    await as(DEMO.secretary);
    const inv = getDb().invoices.find((i) => i.status === "SENT" || i.status === "OVERDUE")!;
    await rejects(api.recordPayment(inv.id, inv.total + 1, "CASH"), 400);
    const r = await api.recordPayment(inv.id, inv.total / 2, "CARD");
    expect(r.status).toBe("PARTIALLY_PAID");
  });
  it("issuing gives the next sequential number", async () => {
    await as(DEMO.secretary);
    const before = getDb().invoiceCounter;
    const draft = await api.createInvoice({ patientId: "p-2", doctorId: "d-1", lines: [{ description: "Consultation", quantity: 1, unitPrice: 50 }], dueInDays: 15 });
    expect(draft.number).toBeNull();
    const issued = await api.issueInvoice(draft.id);
    expect(issued.number).toBe(`INV-${todayKey().slice(0, 4)}-${String(before + 1).padStart(6, "0")}`);
  });
  it("the last administrator cannot be disabled or demoted (FR-5.5)", async () => {
    await as(DEMO.admin);
    await rejects(api.updateUser("u-admin", { enabled: false }), 422, "LAST_ADMIN");
    await rejects(api.updateUser("u-admin", { role: "DOCTOR" }), 422, "LAST_ADMIN");
  });
  it("registration requires the privacy notice consent (AC-14)", async () => {
    await rejects(api.register({ firstName: "A", lastName: "B", email: "new@example.test", password: "Long-pass-1", dateOfBirth: "1990-01-01", consentAccepted: false }), 400);
  });
});

describe("analytics assistant rules (FR-6, AC-12)", () => {
  it("refuses patients and secretaries", async () => {
    await as(DEMO.patient);
    await rejects(askAnalyticsMock("no-show rate last month"), 403);
    await as(DEMO.secretary);
    await rejects(askAnalyticsMock("no-show rate last month"), 403);
  });
  it("a doctor gets their own figures only, even when asking about a colleague", async () => {
    await as(DEMO.doctor1);
    const a = await askAnalyticsMock("What was Dr. Trabelsi's no-show rate over the last 30 days?");
    const own = getDb().appointments.filter((x) => x.doctorId === "d-1");
    const expected = noShowRate(own, { from: addDays(todayKey(), -29), to: todayKey(), label: "" });
    expect(a.tool).toBe("noShowRate");
    expect(a.answer).toContain(`(${expected.noShows} of ${expected.attendedOrMissed} appointments)`);
    expect(a.answer).toContain("only see your own figures");
    expect(a.aiGenerated).toBe(false);
  });
  it("answers only whitelisted questions and audits each one (FR-6.5)", async () => {
    await as(DEMO.admin);
    const refused = await askAnalyticsMock("Give me the diagnosis of Amine Gharbi");
    expect(refused.refused).toBe(true);
    await askAnalyticsMock("revenue this year");
    expect(getDb().audit[0]).toMatchObject({ action: "ANALYTICS_QUERY", details: { tool: "revenueByPeriod" } });
  });
});

describe("new CDC: patient's own medical information, profile and phone (3.1, 3.4, AC-02, AC-07, AC-08)", () => {
  it("a patient reads their own consultations and record, and each read is audited", async () => {
    await as(DEMO.patient);
    const list = await api.listConsultations("p-1");
    expect(list.every((c) => c.patientId === "p-1")).toBe(true);
    expect(getDb().audit[0]).toMatchObject({ action: "READ", entityType: "Consultation", actorRole: "PATIENT", patientId: "p-1", success: true });
    await api.getMedicalRecord("p-1");
    expect(getDb().audit[0]).toMatchObject({ action: "READ", entityType: "MedicalRecord", patientId: "p-1" });
  });
  it("a patient gets 403 on another patient's consultations, and cannot write medical content", async () => {
    await as(DEMO.patient);
    await rejects(api.listConsultations("p-2"), 403, "ACCESS_DENIED");
    expect(getDb().audit[0]).toMatchObject({ action: "ACCESS_DENIED", patientId: "p-2", success: false });
    await rejects(api.addConsultation("p-1", { reason: "x" }), 403);
    await rejects(api.updateMedicalRecord("p-1", {}), 403);
  });
  it("a patient edits their contact details but not their identity; a new phone must be verified again", async () => {
    await as(DEMO.patient);
    const before = await api.myPatientFile();
    await api.verifyPhone(`demo:${toE164(before.phone!)}`);
    expect((await api.myPatientFile()).phoneVerified).toBe(true);
    const after = await api.updatePatient("p-1", { ...before, firstName: "Changed", phone: "+216 20 111 222", address: "1 Rue du Lac, Tunis" });
    expect(after.firstName).toBe(before.firstName);
    expect(after.address).toBe("1 Rue du Lac, Tunis");
    expect(after.phoneVerified).toBe(false);
  });
  it("phone verification needs a token for the patient's own number and our Firebase project", async () => {
    await as(DEMO.patient);
    await rejects(api.verifyPhone("demo:+21620000000"), 422, "PHONE_MISMATCH");
    const b64 = (o: object) => btoa(JSON.stringify(o)).replace(/=+$/, "");
    const foreign = `${b64({ alg: "RS256" })}.${b64({ aud: "another-project", phone_number: "+21693939393" })}.sig`;
    await rejects(api.verifyPhone(foreign), 401, "INVALID_PHONE_TOKEN");
    expect((await api.myPatientFile()).phoneVerified).toBe(false);
  });
});

describe("new CDC: payment tracking (3.6, AC-09)", () => {
  it("a declined online payment is kept as failed and the balance stays due; a later success pays the invoice", async () => {
    await as(DEMO.patient);
    const inv = (await api.myInvoices()).find((i) => i.total - i.paid > 0)!;
    const failed = await api.confirmDemoPayment(inv.id, "FAILED");
    expect(failed.payments.at(-1)).toMatchObject({ status: "FAILED", method: "ONLINE" });
    expect(failed.status).not.toBe("PAID");
    expect(failed.paid).toBe(inv.paid);
    const paid = await api.confirmDemoPayment(inv.id, "SUCCEEDED");
    expect(paid.status).toBe("PAID");
  });
});
