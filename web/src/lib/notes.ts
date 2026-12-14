// Shared settings for problem notes.

export const LANGUAGES = [
  ["C++", "cpp"], ["Java", "java"], ["Python", "python"], ["JavaScript", "javascript"], ["TypeScript", "typescript"],
  ["Go", "go"], ["C#", "csharp"], ["Kotlin", "kotlin"], ["Rust", "rust"], ["Swift", "swift"], ["C", "c"],
] as const;

const LANGS_KEY = "notes.languages";
const NAMES = new Set<string>(LANGUAGES.map(([n]) => n));

/** The languages last chosen for AI-written code, in order (a per-viewer convenience). */
export function savedLanguages(): string[] {
  try {
    const list = JSON.parse(localStorage.getItem(LANGS_KEY) || "[]");
    const valid = Array.isArray(list) ? list.filter((l) => NAMES.has(l)) : [];
    return valid.length ? valid : ["C++"];
  } catch {
    return ["C++"];
  }
}

export function rememberLanguages(languages: string[]) {
  try { localStorage.setItem(LANGS_KEY, JSON.stringify(languages)); } catch { /* per-viewer convenience only */ }
}

/** The Markdown code-fence name of a language. */
export function fenceOf(language: string) {
  return LANGUAGES.find(([n]) => n === language)?.[1] ?? "cpp";
}

export const NOTES_TEMPLATE = (lang = "cpp") =>
  `# Intuition\n\n\n# Approach\n1. \n\n# Complexity\n- **Time:** \`O()\`\n- **Space:** \`O()\`\n\n# Code\n\`\`\`${lang}\n\n\`\`\`\n`;
