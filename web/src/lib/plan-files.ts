import type { ImportPlan } from "./api";
import { addDays, dayKey } from "./events";


export function templatePlan(): ImportPlan {
  const d = (n: number) => dayKey(addDays(new Date(), n));
  return {
    version: 1,
    name: "My 30-Day Plan",
    description: "Arrays and dynamic programming, easy to hard",
    reminderTime: "09:00",
    revisionIntervals: [1, 3, 7, 14, 30],
    schedule: [
      { date: d(1), problems: [{ platform: "LEETCODE", number: 1 }, { platform: "LEETCODE", number: 70 }] },
      { date: d(2), problems: [{ url: "https://leetcode.com/problems/house-robber/" }, { title: "0 - 1 Knapsack Problem" }] },
      { date: d(4), problems: [{ platform: "GFG", title: "1-D prefix sum" }] },
    ],
  };
}

export function downloadJson(data: unknown, filename: string) {
  const blob = new Blob([JSON.stringify(data, null, 2)], { type: "application/json" });
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = filename;
  a.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

export const slug = (s: string) => s.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "") || "study-plan";

