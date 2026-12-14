import { getCalendarRevisions, type CalendarEvent } from "./api";

const pad = (n: number) => String(n).padStart(2, "0");

/** Local YYYY-MM-DD key, matching the keys the calendar API returns. */
export function dayKey(d: Date) {
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

export function addDays(d: Date, n: number) {
  const copy = new Date(d.getFullYear(), d.getMonth(), d.getDate());
  copy.setDate(copy.getDate() + n);
  return copy;
}

/** Fetches calendar events for every month touching [from, to] and merges them by day. */
export async function getEventsBetween(from: Date, to: Date): Promise<Record<string, CalendarEvent[]>> {
  const months: { month: number; year: number }[] = [];
  const cursor = new Date(from.getFullYear(), from.getMonth(), 1);
  while (cursor <= to) {
    months.push({ month: cursor.getMonth() + 1, year: cursor.getFullYear() });
    cursor.setMonth(cursor.getMonth() + 1);
  }
  const results = await Promise.all(months.map((m) => getCalendarRevisions(m.month, m.year)));
  return Object.assign({}, ...results.map((r) => r.events || {}));
}
