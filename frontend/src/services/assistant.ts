import { config, devToken, isMock } from "../config";
import { ApiError, http } from "./http";
import { getUser } from "./session";
import { askAnalyticsMock } from "./mock/analyticsAssistant";

/** Answer of the help assistant (backend: com.cabinet.assistant.help, RAG over the application guide). */
export interface HelpAnswer {
  kind: "ANSWER" | "NOT_COVERED" | "EMERGENCY";
  answer: string;
  aiGenerated: boolean;
  sources: { id: string; title: string; section: string; status: string; score: number }[];
}

/**
 * Asks the help assistant. It always calls the real backend when VITE_ASSISTANT_LIVE is true (the RAG module exists).
 * - live mode: the real session token, so the backend knows the role;
 * - mock mode: a DEV test token for the role being played (written by the launcher), or no token = visitor.
 */
export async function askHelp(question: string): Promise<HelpAnswer> {
  if (isMock && !config.assistantLive) {
    throw new ApiError(503, "ASSISTANT_OFFLINE", "The help assistant needs the backend. Start it with \"Start app.bat\".");
  }
  const role = getUser()?.role;
  const token = isMock ? (role ? devToken(role) : undefined) : undefined;
  return http<HelpAnswer>("/api/assistant/help", { body: { question }, auth: !isMock, token });
}

export interface ChartSpec {
  title: string;
  unit: "%" | "count" | "TND";
  labels: string[];
  values: number[];
  /** Optional reference line, e.g. the overall rate. */
  reference?: { value: number; label: string };
  highlightMax?: boolean;
}

/** Answer of the analytics assistant (FR-6): aggregated figures only, never names or medical content. */
export interface AnalyticsAnswer {
  answer: string;
  chart?: ChartSpec;
  table?: { columns: string[]; rows: (string | number)[][] };
  /** Whitelisted function used, e.g. noShowRate. */
  tool?: string;
  period?: string;
  source: string;
  /** true when a language model wrote the text; false for the rule-based demo engine. */
  aiGenerated: boolean;
  refused?: boolean;
}

/**
 * Analytics assistant. Live: POST /api/assistant/ask (FR-6, sequence diagram 5: the LLM picks a whitelisted function,
 * the backend computes aggregates). Mock: a rule-based engine over the demo data with the same functions and rules.
 */
export async function askAnalytics(question: string): Promise<AnalyticsAnswer> {
  if (isMock) return askAnalyticsMock(question);
  return http<AnalyticsAnswer>("/api/assistant/ask", { body: { question } });
}

export const ANALYTICS_SUGGESTIONS = [
  "What was my no-show rate last month, by weekday?",
  "How full was my agenda this week?",
  "Which days have the most cancellations?",
  "How many appointments did I have this month?",
  "What was my revenue this year?",
];
