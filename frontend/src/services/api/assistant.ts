import { http } from "../http";
import { getLanguage } from "../../i18n";

/** Optional AI assistant (G-33). Backend: com.cabinet.assistant; both endpoints answer in the interface language. */

export interface HelpSource {
  id: string;
  title: string;
  section: string;
  score: number;
}

/** ANSWER (from the user guide), NOT_COVERED (the guide is silent) or EMERGENCY (fixed safety message). */
export interface HelpAnswer {
  kind: "ANSWER" | "NOT_COVERED" | "EMERGENCY";
  answer: string;
  aiGenerated: boolean;
  sources: HelpSource[];
}

export type AnalyticsFunction = "APPOINTMENTS" | "NO_SHOW_RATE" | "CANCELLATIONS" | "OCCUPANCY" | "LEAD_TIME" | "REVENUE";
export type AnalyticsBreakdown = "MONTH" | "WEEKDAY" | "WEEK" | "STATUS";
export type AnalyticsPeriodKey = "THIS_WEEK" | "LAST_WEEK" | "THIS_MONTH" | "LAST_MONTH" | "LAST_3_MONTHS" | "LAST_6_MONTHS" | "THIS_YEAR" | "LAST_12_MONTHS";

/**
 * Figures of a statistics question: predefined function, period and aggregates from the reporting views. The model only
 * chose the function and the period (method MODEL) or keyword rules did (RULES); the sentence is written by the screen.
 */
export interface AnalyticsAnswer {
  function: AnalyticsFunction;
  breakdown: AnalyticsBreakdown;
  period: { key: AnalyticsPeriodKey; from: string; to: string };
  scope: "ME" | "PRACTICE";
  unit: "COUNT" | "PERCENT" | "MINUTES" | "HOURS" | "TND";
  summary: Record<string, number | string | null>;
  series: { label: string; value: number | string | null; extra: Record<string, number | string | null> }[];
  method: "MODEL" | "RULES";
  refused: string | null;
}

/** Open to visitors: the token is sent when there is a session, so the guide is filtered by the user's role. */
export const askHelp = (question: string) => http<HelpAnswer>("/assistant/help", { body: { question, language: getLanguage() } });

/** DOCTOR (own figures) and ADMIN (the practice). */
export const askAnalytics = (question: string) => http<AnalyticsAnswer>("/assistant/analytics", { body: { question, language: getLanguage() } });
