import { useMemo, useRef } from "react";
import {
  Bold, Code, Columns2, Eye, Heading, Italic, Link, List, ListOrdered, Minus, PenLine, Quote, SquareCode, type LucideIcon,
} from "lucide-react";
import { cn } from "../lib/utils";
import { renderMarkdown } from "../lib/markdown";
import { SegmentedControl } from "./mac";

export type EditorMode = "write" | "split" | "preview";

type Edit = { kind: "wrap"; before: string; after?: string; placeholder: string }
  | { kind: "prefix"; prefix: string | ((i: number) => string) }
  | { kind: "block"; text: string; caret?: number };

const TOOLS: ({ icon: LucideIcon; label: string; edit: Edit } | "sep")[] = [
  { icon: Heading, label: "Heading", edit: { kind: "prefix", prefix: "# " } },
  { icon: Bold, label: "Bold (⌘B)", edit: { kind: "wrap", before: "**", placeholder: "bold text" } },
  { icon: Italic, label: "Italic (⌘I)", edit: { kind: "wrap", before: "_", placeholder: "italic text" } },
  "sep",
  { icon: ListOrdered, label: "Numbered list", edit: { kind: "prefix", prefix: (i) => `${i + 1}. ` } },
  { icon: List, label: "Bulleted list", edit: { kind: "prefix", prefix: "- " } },
  { icon: Minus, label: "Divider", edit: { kind: "block", text: "\n---\n" } },
  "sep",
  { icon: SquareCode, label: "Code block", edit: { kind: "block", text: "\n```cpp\n\n```\n", caret: 8 } },
  { icon: Code, label: "Inline code", edit: { kind: "wrap", before: "`", placeholder: "code" } },
  "sep",
  { icon: Link, label: "Link", edit: { kind: "wrap", before: "[", after: "](https://)", placeholder: "link text" } },
  { icon: Quote, label: "Quote", edit: { kind: "prefix", prefix: "> " } },
];

/** Replaces the selection through the browser's editing commands so ⌘Z still works. */
function replaceRange(ta: HTMLTextAreaElement, start: number, end: number, text: string, selStart: number, selEnd: number) {
  ta.focus();
  ta.setSelectionRange(start, end);
  const ok = document.execCommand?.("insertText", false, text);
  if (!ok) {
    ta.setRangeText(text, start, end, "end");
    ta.dispatchEvent(new Event("input", { bubbles: true }));
  }
  ta.setSelectionRange(selStart, selEnd);
}

function apply(ta: HTMLTextAreaElement, edit: Edit) {
  const { selectionStart: s, selectionEnd: e, value } = ta;
  const selected = value.slice(s, e);
  if (edit.kind === "wrap") {
    const after = edit.after ?? edit.before;
    const inner = selected || edit.placeholder;
    replaceRange(ta, s, e, edit.before + inner + after, s + edit.before.length, s + edit.before.length + inner.length);
  } else if (edit.kind === "prefix") {
    const lineStart = value.lastIndexOf("\n", s - 1) + 1;
    const lines = value.slice(lineStart, e).split("\n");
    const out = lines.map((l, i) => (typeof edit.prefix === "function" ? edit.prefix(i) : edit.prefix) + l).join("\n");
    replaceRange(ta, lineStart, e, out, lineStart + out.length, lineStart + out.length);
  } else {
    const lead = s > 0 && value[s - 1] !== "\n" ? "\n" : "";
    const text = lead + edit.text;
    const caret = s + lead.length + (edit.caret ?? edit.text.length);
    replaceRange(ta, s, e, text, caret, caret);
  }
}

export default function MarkdownEditor({ value, onChange, mode, onModeChange, placeholder, header, toolbarEnd, className }: {
  value: string; onChange: (v: string) => void; mode: EditorMode; onModeChange: (m: EditorMode) => void;
  placeholder?: string; header?: React.ReactNode; toolbarEnd?: React.ReactNode; className?: string;
}) {
  const ta = useRef<HTMLTextAreaElement>(null);
  const html = useMemo(() => (mode === "write" ? "" : renderMarkdown(value)), [value, mode]);

  const onKeyDown = (e: React.KeyboardEvent<HTMLTextAreaElement>) => {
    const t = e.currentTarget;
    if (e.key === "Tab" && !e.metaKey && !e.ctrlKey) {
      e.preventDefault();
      const caret = t.selectionStart + 4;
      replaceRange(t, t.selectionStart, t.selectionEnd, "    ", caret, caret);
    } else if ((e.metaKey || e.ctrlKey) && (e.key === "b" || e.key === "i")) {
      e.preventDefault();
      apply(t, e.key === "b" ? { kind: "wrap", before: "**", placeholder: "bold text" } : { kind: "wrap", before: "_", placeholder: "italic text" });
    }
  };

  return (
    <div className={cn("flex flex-col min-h-0 rounded-xl border border-black/[0.07] dark:border-white/[0.06] bg-card overflow-hidden shadow-[0_1px_2px_rgba(0,0,0,0.04),0_1px_8px_rgba(0,0,0,0.03)]", className)}>
      {header}
      <div className="flex items-center gap-0.5 px-2 h-10 border-b border-border shrink-0">
        {mode !== "preview" && TOOLS.map((t, i) => t === "sep" ? (
          <span key={i} className="w-px h-4 bg-border mx-1" />
        ) : (
          <button key={i} type="button" title={t.label} aria-label={t.label}
            onMouseDown={(e) => e.preventDefault()}
            onClick={() => ta.current && apply(ta.current, t.edit)}
            className="w-7 h-7 rounded-md flex items-center justify-center text-muted-foreground hover:bg-muted hover:text-foreground">
            <t.icon className="w-[15px] h-[15px]" strokeWidth={2} />
          </button>
        ))}
        <div className="ml-auto flex items-center gap-2">
          {toolbarEnd}
          <SegmentedControl value={mode} onChange={onModeChange} options={[
            { value: "write", label: <PenLine className="w-3.5 h-3.5" aria-label="Write" /> },
            { value: "split", label: <Columns2 className="w-3.5 h-3.5" aria-label="Split" /> },
            { value: "preview", label: <Eye className="w-3.5 h-3.5" aria-label="Preview" /> },
          ]} />
        </div>
      </div>
      <div className={cn("flex-1 min-h-0 grid", mode === "split" ? "grid-cols-2" : "grid-cols-1")}>
        {mode !== "preview" && (
          <textarea ref={ta} value={value} onChange={(e) => onChange(e.target.value)} onKeyDown={onKeyDown}
            spellCheck={false} placeholder={placeholder}
            className="w-full h-full resize-none bg-transparent px-4 py-3 font-mono text-[12.5px] leading-[1.65] outline-none placeholder:text-tertiary-foreground" />
        )}
        {mode !== "write" && (
          <div className={cn("overflow-auto px-5 py-4", mode === "split" && "border-l border-border")}>
            {value.trim()
              ? <div className="prose-md" dangerouslySetInnerHTML={{ __html: html }} />
              : <p className="text-sm text-tertiary-foreground">Nothing to preview yet.</p>}
          </div>
        )}
      </div>
    </div>
  );
}
