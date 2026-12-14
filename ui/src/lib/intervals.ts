// Revision intervals as the UI edits them (value + unit) and as the server stores them (day offsets).
export type Unit = "Days" | "Weeks" | "Months";
export interface RevisionInterval { value: number; type: Unit }

export const UNITS: Unit[] = ["Days", "Weeks", "Months"];
export const UNIT_MAX: Record<Unit, number> = { Days: 365, Weeks: 52, Months: 12 };

// The server schedules each revision this many days after the problem's date (not after the previous revision).
const UNIT_DAYS: Record<Unit, number> = { Days: 1, Weeks: 7, Months: 30 };
export const toDays = (iv: RevisionInterval) => iv.value * UNIT_DAYS[iv.type];

export function fromDays(days: number[]): RevisionInterval[] {
  return days.map((d) =>
    d % 30 === 0 ? { value: d / 30, type: "Months" as Unit }
      : d % 7 === 0 ? { value: d / 7, type: "Weeks" as Unit }
        : { value: d, type: "Days" as Unit });
}

/** Sorted, de-duplicated day offsets — exactly what the server stores. */
export const normalizeDays = (intervals: RevisionInterval[]) => [...new Set(intervals.map(toDays))].sort((a, b) => a - b);

export const isOutOfOrder = (intervals: RevisionInterval[]) =>
  intervals.some((iv, i) => i > 0 && toDays(iv) <= toDays(intervals[i - 1]));
