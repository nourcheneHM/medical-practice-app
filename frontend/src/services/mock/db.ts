import { DB_VERSION, seedDb, type MockDb } from "./seed";
import { addDays, todayKey } from "../../utils/format";

/** The mock database lives in localStorage so changes survive a reload. "Reset demo data" regenerates it. */
const KEY = "cabinet-mock-db";
let db: MockDb | null = null;

export function getDb(): MockDb {
  if (db) return db;
  try {
    const saved = localStorage.getItem(KEY);
    if (saved) {
      const parsed = JSON.parse(saved) as MockDb;
      // Regenerate when the format changed or the data is a week old (appointments are relative to "today").
      if (parsed.version === DB_VERSION && parsed.generatedOn >= addDays(todayKey(), -6)) db = parsed;
    }
  } catch {
    db = null;
  }
  db ??= seedDb();
  persist();
  return db;
}

export function persist() {
  if (!db) return;
  try {
    localStorage.setItem(KEY, JSON.stringify(db));
  } catch {
    /* quota or private mode: data stays in memory */
  }
}

export function resetDb() {
  db = seedDb();
  persist();
}

/** Tests use a fresh database for each case. */
export function setTestDb(fresh: MockDb) {
  db = fresh;
}
