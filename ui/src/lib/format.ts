// Shared color and formatting helpers for the macOS-style UI.

export const SYSTEM_COLORS = ["blue", "purple", "pink", "red", "orange", "yellow", "green", "teal", "graphite"] as const;
export type SystemColor = (typeof SYSTEM_COLORS)[number] | "indigo" | "gray";

export function sysColor(c: string | null | undefined) {
  const name = c === "graphite" ? "gray" : c || "blue";
  return `var(--sys-${name})`;
}

export function difficultyColor(d: string | null | undefined): SystemColor {
  const u = (d || "").toUpperCase();
  if (u === "EASY") return "green";
  if (u === "MEDIUM") return "orange";
  if (u === "HARD") return "red";
  return "gray";
}

export function titleCase(s: string | null | undefined) {
  if (!s) return "";
  return s.charAt(0).toUpperCase() + s.slice(1).toLowerCase();
}

export function platformName(p: string | null | undefined) {
  const u = (p || "").toUpperCase();
  if (u === "LEETCODE") return "LeetCode";
  if (u === "GFG") return "GeeksforGeeks";
  if (u === "CODEFORCES") return "Codeforces";
  if (u === "HACKERRANK") return "HackerRank";
  if (u === "CODECHEF") return "CodeChef";
  return p || "";
}

export function initials(name: string) {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return "?";
  return (parts[0][0] + (parts.length > 1 ? parts[parts.length - 1][0] : "")).toUpperCase();
}

export function displayNameOf(user: { displayName: string | null; username: string }) {
  return user.displayName || user.username;
}

/** Short monogram and color for a coding platform, used as a small app-style tile. */
export function platformMonogram(p: string | null | undefined): { text: string; color: SystemColor } {
  const u = (p || "").toUpperCase();
  if (u === "LEETCODE") return { text: "LC", color: "orange" };
  if (u === "GFG") return { text: "GfG", color: "green" };
  if (u === "CODEFORCES") return { text: "CF", color: "blue" };
  if (u === "HACKERRANK") return { text: "HR", color: "teal" };
  if (u === "CODECHEF") return { text: "CC", color: "indigo" };
  return { text: (p || "?").slice(0, 2).toUpperCase(), color: "gray" };
}

export function greeting(date = new Date()) {
  const h = date.getHours();
  if (h < 5) return "Good evening";
  if (h < 12) return "Good morning";
  if (h < 17) return "Good afternoon";
  return "Good evening";
}

export function plural(n: number, word: string) {
  return `${n} ${word}${n === 1 ? "" : "s"}`;
}

/** The server numbers the first attempt as revision 1; the UI calls it "First attempt" and counts revisions after it. */
export function revisionLabel(n: number, total?: number) {
  if (n <= 1) return "First attempt";
  return total && total > 1 ? `Revision ${n - 1} of ${total - 1}` : `Revision ${n - 1}`;
}

/** Parses the dashboard's "2 of 5" revision string. */
export function revisionLabelFromText(text: string) {
  const m = /^(\d+)\s+of\s+(\d+)$/.exec(text.trim());
  return m ? revisionLabel(Number(m[1]), Number(m[2])) : `Revision ${text}`;
}
