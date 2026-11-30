import { describe, expect, it } from "vitest";
import {
  canPatientCancel, cancellableUntil, compareAmounts, fmtTnd, isValidE164, nameProblem, normalizeAmount, passwordProblem, toE164, toInstantParam,
} from "../utils/format";
import { validateRegistration } from "../pages/public/Register";
import { passwordRules } from "../components/forms";

describe("instants for the API (G-39)", () => {
  it("sends Tunis wall-clock times with their +01:00 offset (no daylight saving time)", () => {
    expect(toInstantParam("2026-11-20")).toBe("2026-11-20T00:00:00+01:00");
    expect(toInstantParam("2026-07-01", "09:30")).toBe("2026-07-01T09:30:00+01:00");
    expect(new Date(toInstantParam("2026-07-01", "09:30")).toISOString()).toBe("2026-07-01T08:30:00.000Z");
  });
});

describe("money is a decimal string (G-30)", () => {
  it("formats the string without converting it to a floating-point number", () => {
    expect(fmtTnd("120.500")).toBe("120,500 TND");
    expect(fmtTnd("1234567.5")).toBe("1 234 567,500 TND");
    expect(fmtTnd("0.100")).toBe("0,100 TND");
    expect(fmtTnd("120.00", "USD")).toBe("120,00 USD");
    expect(fmtTnd(null)).toBe("-");
  });
  it("accepts at most three decimals, with a dot or a comma, and sends the string as typed", () => {
    expect(normalizeAmount("45")).toBe("45");
    expect(normalizeAmount("45,5")).toBe("45.5");
    expect(normalizeAmount("45.500")).toBe("45.500");
    expect(normalizeAmount("45.5001")).toBeNull();
    expect(normalizeAmount("-3")).toBeNull();
    expect(normalizeAmount("1e3")).toBeNull();
  });
  it("compares amounts exactly in millimes (0.1 + 0.2 style values never drift)", () => {
    expect(compareAmounts("0.300", "0.3")).toBe(0);
    expect(compareAmounts("20.501", "20.500")).toBe(1);
    expect(compareAmounts("9999999999999.999", "10000000000000")).toBe(-1);
  });
});

describe("patient cancellation until 24 hours before (G-18)", () => {
  const start = "2026-12-10T08:00:00Z";
  const limit = Date.parse("2026-12-09T08:00:00Z");
  it("allows exactly 24 hours before and refuses one millisecond later", () => {
    expect(cancellableUntil(start)).toBe(limit);
    expect(canPatientCancel({ start, status: "CONFIRME" }, limit)).toBe(true);
    expect(canPatientCancel({ start, status: "CONFIRME" }, limit + 1)).toBe(false);
    expect(canPatientCancel({ start, status: "CONFIRME" }, limit - 3_600_000)).toBe(true); // 25 h before
  });
  it("only for a confirmed appointment", () => {
    expect(canPatientCancel({ start, status: "ANNULE" }, limit - 1)).toBe(false);
    expect(canPatientCancel({ start, status: "TERMINE" }, limit - 1)).toBe(false);
  });
  it("gives the same answer whatever the computer's time zone (computed on instants)", () => {
    const before = process.env.TZ;
    const results: boolean[] = [];
    for (const tz of ["Africa/Tunis", "America/Los_Angeles", "Asia/Tokyo"]) {
      process.env.TZ = tz;
      results.push(canPatientCancel({ start, status: "CONFIRME" }, limit), canPatientCancel({ start, status: "CONFIRME" }, limit + 1));
    }
    process.env.TZ = before;
    expect(results).toEqual([true, false, true, false, true, false]);
  });
});

describe("input rules mirror the backend (api-phase1.md)", () => {
  it("password: 10–128 characters with a letter and a digit", () => {
    expect(passwordProblem("Abcdefghi1")).toBeNull();
    expect(passwordProblem("password1")).not.toBeNull(); // 9 characters
    expect(passwordProblem("abcdefghijk")).not.toBeNull(); // no digit
    expect(passwordProblem("12345678901")).not.toBeNull(); // no letter
  });
  it("password rules count Unicode code points and accept any decimal digit, like the backend (review L2)", () => {
    const arabicIndic = "Abcdefghi١";            // ١ (U+0661): a decimal digit for the backend (Character.isDigit)
    expect(passwordProblem(arabicIndic)).toBeNull();
    expect(passwordRules(arabicIndic).every((r) => r.ok)).toBe(true);
    const nineWithEmoji = "Abcdefg1\u{1F600}";        // 9 code points, 10 UTF-16 units
    expect(nineWithEmoji.length).toBe(10);
    expect([...nineWithEmoji].length).toBe(9);
    expect(passwordProblem(nineWithEmoji)).toBe("Au moins 10 caractères.");
    expect(passwordRules(nineWithEmoji)[0].ok).toBe(false);
    const tenWithEmoji = "Abcdefgh1\u{1F600}";        // 10 code points
    expect(passwordProblem(tenWithEmoji)).toBeNull();
    expect(passwordRules(tenWithEmoji)[0].ok).toBe(true);
    const max = "a1" + "\u{1F600}".repeat(126);       // 128 code points, 254 UTF-16 units
    expect(passwordProblem(max)).toBeNull();
    expect(passwordRules(max)[0].ok).toBe(true);
    expect(passwordProblem(max + "x")).toBe("128 caractères au maximum.");
    expect(passwordRules(max + "x")[0].ok).toBe(false);
    expect(passwordProblem("Abcdefghij")).toBe("Au moins une lettre et un chiffre.");   // still no digit
  });
  it("names and E.164 phones", () => {
    expect(nameProblem("Ben Ali")).toBeNull();
    expect(nameProblem("O’Neil-Ä.")).toBeNull();
    expect(nameProblem("R2D2")).not.toBeNull();
    expect(toE164("+216 93 939 393")).toBe("+21693939393");
    expect(toE164("0021612345678")).toBe("+21612345678");
    expect(isValidE164("+21612345678")).toBe(true);
    expect(isValidE164("+216 12")).toBe(false);
  });
  it("registration needs the consent box and a valid password", () => {
    const ok = { firstName: "Amine", lastName: "Gharbi", email: "a@b.tn", birthDate: "1992-03-14", phone: "", password: "Abcdefghi1", consent: true };
    expect(validateRegistration(ok)).toEqual({});
    expect(Object.keys(validateRegistration({ ...ok, consent: false, password: "password1" })).sort()).toEqual(["consent", "password"]);
  });
});
