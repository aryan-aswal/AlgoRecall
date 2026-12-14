import { useEffect, useMemo, useState } from "react";
import { toast } from "sonner";
import { Sparkles } from "lucide-react";
import { generateProblemNote, getSettings, type Settings } from "../lib/api";
import { renderMarkdown } from "../lib/markdown";
import { LANGUAGES, rememberLanguages, savedLanguages } from "../lib/notes";
import { cn } from "../lib/utils";
import { Button, Sheet, Spinner, TextArea } from "./mac";
import AiConfigSheet from "./AiConfigSheet";

const PROVIDER_NAMES: Record<string, string> = { claude: "Claude", openai: "OpenAI", gemini: "Gemini", "claude-code": "Claude Code" };
/**
 * The learner explains their approach (and may paste code); the AI writes structured notes with correct code.
 * Nothing is saved until the learner adds the result to their notes.
 */
export default function AiNotesSheet({ problemId, problemTitle, currentNotes, onClose, onInsert }: {
  problemId: number; problemTitle: string; currentNotes: string; onClose: () => void;
  onInsert: (markdown: string, mode: "replace" | "append") => void;
}) {
  const [settings, setSettings] = useState<Settings | null>(null);
  const [configuring, setConfiguring] = useState(false);
  const [explanation, setExplanation] = useState("");
  const [languages, setLanguages] = useState<string[]>(savedLanguages);
  const [busy, setBusy] = useState(false);
  const [result, setResult] = useState<string | null>(null);
  const html = useMemo(() => (result ? renderMarkdown(result) : ""), [result]);

  useEffect(() => { getSettings().then(setSettings).catch(() => toast.error("Couldn't load AI settings")); }, []);
  useEffect(() => { rememberLanguages(languages); }, [languages]);

  // Keeps the order in which languages were picked; at least one stays selected.
  const toggleLanguage = (name: string) => setLanguages((cur) =>
    cur.includes(name) ? (cur.length > 1 ? cur.filter((l) => l !== name) : cur) : [...cur, name]);

  const generate = async () => {
    setBusy(true);
    try {
      const r = await generateProblemNote(problemId, {
        // Existing notes always go along, so the AI keeps the learner's remarks instead of discarding them.
        explanation: explanation.trim(), languages, currentNotes: currentNotes.trim() ? currentNotes : undefined,
      });
      setResult(r.markdown);
    } catch (e) {
      toast.error((e as Error).message || "The AI couldn't write notes");
    } finally {
      setBusy(false);
    }
  };

  if (configuring && settings) {
    return <AiConfigSheet settings={settings} onSaved={(s) => setSettings(s)} onClose={() => setConfiguring(false)} />;
  }

  const ready = !!settings?.aiConfigured;
  const provider = settings?.aiProvider ? PROVIDER_NAMES[settings.aiProvider] ?? settings.aiProvider : null;

  return (
    <Sheet width={result ? 760 : 560} onClose={() => !busy && onClose()}
      title={<span className="flex items-center gap-2"><Sparkles className="w-4 h-4 text-[var(--sys-purple)]" /> Write Notes with AI</span>}
      footer={result ? (
        <>
          <Button className="mr-auto" onClick={() => setResult(null)}>Back</Button>
          <Button onClick={() => { onInsert(result, "append"); onClose(); }} disabled={!currentNotes.trim()}>Add Below My Notes</Button>
          <Button variant="primary" onClick={() => { onInsert(result, "replace"); onClose(); }}>
            {currentNotes.trim() ? "Replace My Notes" : "Use These Notes"}
          </Button>
        </>
      ) : (
        <>
          <Button onClick={onClose} disabled={busy}>Cancel</Button>
          <Button variant="primary" onClick={generate} disabled={!ready || busy} className="min-w-[110px]">
            {busy ? <><Spinner size={12} className="text-primary-foreground" /> Writing…</> : "Write Notes"}
          </Button>
        </>
      )}>
      {!settings ? (
        <div className="h-40 flex items-center justify-center"><Spinner /></div>
      ) : !ready ? (
        <div className="text-center py-6">
          <p className="text-sm font-medium">Set up an AI provider first</p>
          <p className="text-xs text-muted-foreground mt-1">Use Claude, OpenAI, Gemini or Claude Code with your own key or sign-in.</p>
          <Button variant="primary" className="mt-4" onClick={() => setConfiguring(true)}>Set Up AI…</Button>
        </div>
      ) : result ? (
        <div className="prose-md max-h-[52vh] overflow-auto pr-1" dangerouslySetInnerHTML={{ __html: html }} />
      ) : (
        <div className="space-y-4">
          <p className="text-xs text-muted-foreground">
            Explain how you solved <span className="font-medium text-foreground">{problemTitle}</span>: the idea, the steps,
            and any code or snippets you wrote. The AI turns it into notes with Intuition, Approach, Complexity, correct
            Code and Key Takeaways. It also gets the problem statement and the site's function signature.
          </p>
          <div>
            <label htmlFor="ai-explain" className="text-sm font-medium">Your approach</label>
            <TextArea id="ai-explain" rows={9} autoFocus value={explanation} onChange={(e) => setExplanation(e.target.value)}
              onKeyDown={(e) => { if (e.key === "Enter" && (e.metaKey || e.ctrlKey) && !busy) generate(); }}
              placeholder={"e.g. Sort the array, then for each i use two pointers l and r to find pairs that sum to -nums[i]. Skip duplicates for i, l and r.\n\nYou can paste your code here too. Leave it empty to get notes for the standard optimal approach."}
              className="mt-1.5 w-full font-mono text-[12px] leading-5" />
          </div>
          <div>
            <div className="flex items-baseline justify-between">
              <span className="text-sm font-medium">Code in</span>
              <span className="text-xs text-tertiary-foreground">Pick one or more · {provider} · ⌘↩ to write</span>
            </div>
            <div className="flex flex-wrap gap-1.5 mt-1.5" role="group" aria-label="Languages">
              {LANGUAGES.map(([name]) => {
                const on = languages.includes(name);
                return (
                  <button key={name} type="button" aria-pressed={on} onClick={() => toggleLanguage(name)}
                    className={cn(
                      "h-[26px] px-3 rounded-full text-xs font-medium border transition-colors",
                      on ? "bg-primary text-primary-foreground border-transparent"
                        : "bg-control border-black/10 dark:border-white/10 text-foreground hover:bg-muted",
                    )}>
                    {name}
                  </button>
                );
              })}
            </div>
            {currentNotes.trim() && (
              <p className="text-xs text-muted-foreground mt-2.5">Your current notes are included, so anything you wrote yourself is kept.</p>
            )}
          </div>
          {busy && <p className="text-xs text-muted-foreground">Writing your notes. This can take up to a minute.</p>}
        </div>
      )}
    </Sheet>
  );
}
