import { Marked } from "marked";
import DOMPurify from "dompurify";
import hljs from "highlight.js/lib/common";

const escapeHtml = (s: string) => s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;");

const marked = new Marked({
  gfm: true,
  breaks: false,
  renderer: {
    code({ text, lang }) {
      const language = (lang || "").trim().split(/\s+/)[0].toLowerCase();
      const known = language && hljs.getLanguage(language);
      const body = known ? hljs.highlight(text, { language, ignoreIllegals: true }).value : escapeHtml(text);
      const label = language ? `<div class="md-code-lang">${escapeHtml(hljs.getLanguage(language)?.name ?? language)}</div>` : "";
      return `<div class="md-code">${label}<pre><code class="hljs">${body}</code></pre></div>`;
    },
  },
});

// Links open in the system browser, never inside the app window.
DOMPurify.addHook("afterSanitizeAttributes", (node) => {
  if (node.tagName === "A") {
    node.setAttribute("target", "_blank");
    node.setAttribute("rel", "noopener noreferrer");
  }
});

/** Markdown (the user's or the AI's notes) to sanitized HTML. */
export function renderMarkdown(md: string): string {
  const html = marked.parse(md || "", { async: false }) as string;
  return DOMPurify.sanitize(html, { FORBID_TAGS: ["style", "form", "input"], FORBID_ATTR: ["style"] });
}

/** A site's problem statement HTML, sanitized and stripped of its inline styling so it follows the app theme. */
export function sanitizeProblemHtml(html: string): string {
  return DOMPurify.sanitize(html || "", {
    FORBID_TAGS: ["style", "form", "input", "iframe", "script"],
    FORBID_ATTR: ["style", "class", "id", "width", "height"],
  });
}
