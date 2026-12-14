import { useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { toast } from "sonner";
import {
  AlertTriangle, CalendarRange, CheckCircle2, Download, FileJson, Sparkles, Upload, Wand2, XCircle,
} from "lucide-react";
import {
  generateAiPlan, importPlan, previewImport, type ImportPlan, type ImportPreview, type Settings,
} from "../lib/api";
import AiConfigSheet from "./AiConfigSheet";
import DatePicker from "./DatePicker";
import { dayKey } from "../lib/events";
import { downloadJson, slug, templatePlan } from "../lib/plan-files";
import { difficultyColor, platformName, plural, titleCase } from "../lib/format";
import { cn } from "../lib/utils";
import { Badge, Button, Card, Sheet, Spinner, TextArea } from "./mac";

/* ─── Preview ─── */

function formatDate(iso: string, opts: Intl.DateTimeFormatOptions = { weekday: "short", month: "short", day: "numeric" }) {
  return new Date(`${iso}T00:00:00`).toLocaleDateString(undefined, opts);
}

/** Read-only summary of a plan before it's created. */
export function PlanPreview({ preview }: { preview: ImportPreview }) {
  const days = preview.days.length;
  return (
    <div className="space-y-3">
      <div className="grid grid-cols-3 gap-2">
        <Card className="p-3">
          <p className="text-[11px] text-muted-foreground">Problems</p>
          <p className="text-xl font-semibold tabular-nums">{preview.resolvedProblems}</p>
        </Card>
        <Card className="p-3">
          <p className="text-[11px] text-muted-foreground">Study days</p>
          <p className="text-xl font-semibold tabular-nums">{days}</p>
        </Card>
        <Card className="p-3">
          <p className="text-[11px] text-muted-foreground">Dates</p>
          <p className="text-[13px] font-semibold leading-7 truncate">
            {preview.firstDate ? `${formatDate(preview.firstDate, { month: "short", day: "numeric" })} – ${formatDate(preview.lastDate!, { month: "short", day: "numeric", year: "numeric" })}` : "—"}
          </p>
        </Card>
      </div>

      <p className="text-xs text-muted-foreground px-0.5">
        Revisions after {preview.revisionIntervals.map((d) => plural(d, "day")).join(", ")}
        {preview.reminderTime && <> · reminders at {preview.reminderTime}</>}
      </p>

      {preview.errors.map((e) => (
        <div key={e} className="flex gap-2 text-xs text-[var(--sys-red)] bg-[color-mix(in_srgb,var(--sys-red)_10%,transparent)] rounded-lg px-3 py-2">
          <XCircle className="w-4 h-4 shrink-0" />{e}
        </div>
      ))}
      {preview.unresolvedProblems > 0 && (
        <div className="flex gap-2 text-xs text-[var(--sys-orange)] bg-[color-mix(in_srgb,var(--sys-orange)_10%,transparent)] rounded-lg px-3 py-2">
          <AlertTriangle className="w-4 h-4 shrink-0" />
          {plural(preview.unresolvedProblems, "problem")} couldn't be matched to the catalog and will be skipped.
        </div>
      )}
      {preview.warnings.map((w) => (
        <div key={w} className="flex gap-2 text-xs text-muted-foreground bg-muted rounded-lg px-3 py-2">
          <AlertTriangle className="w-4 h-4 shrink-0" />{w}
        </div>
      ))}

      <Card className="max-h-[280px] overflow-auto divide-y divide-border">
        {preview.days.map((day) => (
          <div key={day.date} className="px-3 py-2">
            <p className="text-xs font-semibold text-muted-foreground mb-1">{formatDate(day.date)}</p>
            {day.problems.map((p, i) => (
              <div key={i} className="flex items-center gap-2 py-0.5 min-w-0">
                {p.duplicate ? (
                  <>
                    <AlertTriangle className="w-3.5 h-3.5 text-muted-foreground shrink-0" />
                    <span className="text-sm truncate flex-1 text-muted-foreground">{p.problem?.title ?? JSON.stringify(p.ref)}</span>
                    <span className="text-[11px] text-muted-foreground shrink-0">Duplicate — skipped</span>
                  </>
                ) : p.problem ? (
                  <>
                    <CheckCircle2 className="w-3.5 h-3.5 text-[var(--sys-green)] shrink-0" />
                    <span className="text-sm truncate flex-1">{p.problem.title}</span>
                    <span className="text-[11px] text-muted-foreground shrink-0">{platformName(p.problem.platform)}</span>
                    <Badge color={difficultyColor(p.problem.difficulty)}>{titleCase(p.problem.difficulty)}</Badge>
                  </>
                ) : (
                  <>
                    <XCircle className="w-3.5 h-3.5 text-[var(--sys-red)] shrink-0" />
                    <span className="text-sm truncate flex-1 text-muted-foreground font-mono text-[11px]">{JSON.stringify(p.ref)}</span>
                    <span className="text-[11px] text-[var(--sys-red)] shrink-0">{p.error || "Not found"}</span>
                  </>
                )}
              </div>
            ))}
          </div>
        ))}
      </Card>
    </div>
  );
}

/** Creates the plan from a validated preview; shared by import and AI. */
function useCreatePlan(onClose: () => void) {
  const navigate = useNavigate();
  const [creating, setCreating] = useState(false);
  const create = async (plan: unknown, preview: ImportPreview) => {
    setCreating(true);
    try {
      const created = await importPlan(plan, preview.unresolvedProblems > 0);
      toast.success(`Created “${created.name}” with ${plural(preview.resolvedProblems, "problem")}`);
      onClose();
      navigate(`/library?plan=${created.id}`);
    } catch (e) {
      toast.error((e as Error).message || "Couldn't create the plan");
    } finally {
      setCreating(false);
    }
  };
  return { creating, create };
}

/* ─── Import sheet ─── */

const FORMAT_ROWS: [string, string][] = [
  ["name", "Plan name (required)"],
  ["description", "Optional text"],
  ["reminderTime", "\"HH:mm\", optional"],
  ["revisionIntervals", "Days after each problem's date to revise it, e.g. [1, 3, 7, 14, 30]"],
  ["schedule", "List of { \"date\": \"YYYY-MM-DD\", \"problems\": [...] } — any dates from today on, across a month or a whole year"],
];

const REF_ROWS: [string, string][] = [
  ['{ "platform": "LEETCODE", "number": 70 }', "LeetCode problem number"],
  ['{ "url": "https://leetcode.com/problems/…/" }', "Problem URL (LeetCode or GeeksforGeeks)"],
  ['{ "title": "0 - 1 Knapsack Problem" }', "Exact title, optionally with \"platform\""],
  ['{ "id": 123 }', "AlgoRecall catalog ID"],
];

export function ImportSheet({ onClose }: { onClose: () => void }) {
  const fileRef = useRef<HTMLInputElement>(null);
  const [plan, setPlan] = useState<unknown>(null);
  const [fileName, setFileName] = useState("");
  const [preview, setPreview] = useState<ImportPreview | null>(null);
  const [checking, setChecking] = useState(false);
  const [dragging, setDragging] = useState(false);
  const { creating, create } = useCreatePlan(onClose);

  const load = async (file: File) => {
    setFileName(file.name);
    setPreview(null);
    let parsed: unknown;
    try {
      parsed = JSON.parse(await file.text());
    } catch {
      toast.error(`“${file.name}” isn't valid JSON`);
      return;
    }
    setPlan(parsed);
    setChecking(true);
    try {
      setPreview(await previewImport(parsed));
    } catch (e) {
      toast.error((e as Error).message || "Couldn't read that plan");
    } finally {
      setChecking(false);
    }
  };

  const canCreate = !!preview && preview.errors.length === 0 && preview.resolvedProblems > 0;

  return (
    <Sheet
      title="Import Study Plan"
      onClose={onClose}
      width={620}
      footer={
        <>
          <Button icon={Download} onClick={() => downloadJson(templatePlan(), "algorecall-plan-template.json")} className="mr-auto">
            Download Template
          </Button>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" disabled={!canCreate || creating} onClick={() => preview && create(plan, preview)} className="min-w-[96px]">
            {creating ? <Spinner size={13} className="text-primary-foreground" /> : "Create Plan"}
          </Button>
        </>
      }
    >
      <input ref={fileRef} type="file" accept="application/json,.json" hidden
        onChange={(e) => { const f = e.target.files?.[0]; if (f) load(f); e.target.value = ""; }} />

      {!preview ? (
        <div className="space-y-4">
          <p className="text-sm text-muted-foreground">
            Plan a month or a whole year at once: list the problems you want to solve on each date, and AlgoRecall
            schedules every revision after it.
          </p>
          <button
            onClick={() => fileRef.current?.click()}
            onDragOver={(e) => { e.preventDefault(); setDragging(true); }}
            onDragLeave={() => setDragging(false)}
            onDrop={(e) => { e.preventDefault(); setDragging(false); const f = e.dataTransfer.files[0]; if (f) load(f); }}
            className={cn(
              "w-full rounded-xl border-2 border-dashed py-8 flex flex-col items-center gap-2 transition-colors",
              dragging ? "border-primary bg-accent" : "border-black/15 dark:border-white/15 hover:border-primary/50",
            )}
          >
            {checking ? <Spinner size={22} /> : <Upload className="w-7 h-7 text-primary" />}
            <span className="text-sm font-medium">{checking ? `Checking ${fileName}…` : "Choose a JSON file or drop it here"}</span>
            <span className="text-xs text-muted-foreground">Start from the template below if you're new to the format</span>
          </button>


          <div>
            <p className="text-xs font-semibold mb-1.5 flex items-center gap-1.5"><FileJson className="w-3.5 h-3.5" /> File format</p>
            <Card className="divide-y divide-border text-xs">
              {FORMAT_ROWS.map(([k, v]) => (
                <div key={k} className="flex gap-3 px-3 py-1.5">
                  <code className="w-32 shrink-0 font-mono text-primary">{k}</code>
                  <span className="text-muted-foreground">{v}</span>
                </div>
              ))}
            </Card>
            <p className="text-xs font-semibold mt-3 mb-1.5">Each problem can be referenced by</p>
            <Card className="divide-y divide-border text-xs">
              {REF_ROWS.map(([k, v]) => (
                <div key={k} className="flex gap-3 px-3 py-1.5">
                  <code className="w-[300px] shrink-0 font-mono text-[11px] break-all">{k}</code>
                  <span className="text-muted-foreground">{v}</span>
                </div>
              ))}
            </Card>
          </div>
        </div>
      ) : (
        <div className="space-y-3">
          <div className="flex items-center gap-2">
            <FileJson className="w-4 h-4 text-primary" />
            <span className="text-sm font-semibold flex-1 truncate">{preview.name}</span>
            <span className="text-xs text-muted-foreground truncate">{fileName}</span>
            <Button size="sm" onClick={() => fileRef.current?.click()}>Choose Another…</Button>
          </div>
          <PlanPreview preview={preview} />
        </div>
      )}
    </Sheet>
  );
}

/* ─── AI sheet ─── */

const EXAMPLES = [
  "A 30-day dynamic programming plan, 2 problems a day, mostly medium, weekends off",
  "Prepare for interviews in 6 weeks: arrays, strings, graphs and trees. 3 problems a day, 20% easy, 60% medium, 20% hard",
  "A relaxed year-long plan covering all major topics, 1 problem a day, revise after 3, 10, 30 and 90 days",
];

export function AiPlanSheet({ onClose, settings, onSettingsChange }: {
  onClose: () => void; settings: Settings | null; onSettingsChange: (s: Settings) => void;
}) {
  const [prompt, setPrompt] = useState("");
  const [startDate, setStartDate] = useState(dayKey(new Date()));
  const [generating, setGenerating] = useState(false);
  const [result, setResult] = useState<{ plan: ImportPlan; summary: string; warnings: string[]; preview: ImportPreview } | null>(null);
  const { creating, create } = useCreatePlan(onClose);

  const generate = async () => {
    if (!prompt.trim()) { toast.error("Describe the plan you want"); return; }
    setGenerating(true);
    try {
      const r = await generateAiPlan(prompt.trim(), startDate);
      const preview = await previewImport(r.plan);
      setResult({ ...r, preview: { ...preview, warnings: [...r.warnings, ...preview.warnings] } });
    } catch (e) {
      toast.error((e as Error).message || "The AI couldn't create a plan");
    } finally {
      setGenerating(false);
    }
  };

  if (!settings) return null;
  if (!settings.aiConfigured) {
    // Set up a provider first, then continue straight into the generator.
    return <AiConfigSheet settings={settings} onSaved={onSettingsChange} onClose={() => { if (!settings.aiConfigured) onClose(); }} />;
  }

  return (
    <Sheet
      title={<span className="flex items-center gap-2"><Sparkles className="w-4 h-4 text-[var(--sys-purple)]" /> Generate a Plan with AI</span>}
      onClose={onClose}
      width={620}
      footer={result ? (
        <>
          <Button icon={Download} className="mr-auto" onClick={() => downloadJson(result.plan, `${slug(result.plan.name)}.json`)}>Download JSON</Button>
          <Button onClick={() => setResult(null)}>Adjust Request</Button>
          <Button variant="primary" disabled={creating || result.preview.errors.length > 0 || result.preview.resolvedProblems === 0}
            onClick={() => create(result.plan, result.preview)} className="min-w-[96px]">
            {creating ? <Spinner size={13} className="text-primary-foreground" /> : "Create Plan"}
          </Button>
        </>
      ) : (
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" icon={generating ? undefined : Wand2} disabled={generating} onClick={generate} className="min-w-[110px]">
            {generating ? <><Spinner size={13} className="text-primary-foreground" /> Planning…</> : "Generate"}
          </Button>
        </>
      )}
    >
      {result ? (
        <div className="space-y-3">
          <div className="rounded-xl p-3 text-sm bg-[color-mix(in_srgb,var(--sys-purple)_8%,transparent)] border border-[color-mix(in_srgb,var(--sys-purple)_20%,transparent)]">
            <p className="font-semibold">{result.plan.name}</p>
            <p className="text-muted-foreground mt-0.5">{result.summary}</p>
          </div>
          <PlanPreview preview={result.preview} />
        </div>
      ) : (
        <div className="space-y-3">
          <p className="text-sm text-muted-foreground">
            Describe what you want to practise — topics, how long, how many problems, the difficulty mix and when to revise.
            The AI picks real problems from your catalog and spreads them across the dates.
          </p>
          <TextArea value={prompt} onChange={(e) => setPrompt(e.target.value)} rows={5} maxLength={4000} autoFocus
            placeholder="e.g. A 30-day plan for graphs and trees, 2 problems a day, mostly medium, weekends off" />
          <div className="flex flex-wrap gap-1.5">
            {EXAMPLES.map((ex) => (
              <button key={ex} onClick={() => setPrompt(ex)}
                className="text-left text-xs px-2.5 py-1 rounded-full bg-muted hover:bg-selection text-foreground/80 max-w-full truncate">
                {ex}
              </button>
            ))}
          </div>
          <div className="flex items-center gap-3 pt-1">
            <CalendarRange className="w-4 h-4 text-muted-foreground" />
            <span className="text-sm">Start on</span>
            <DatePicker value={startDate} min={dayKey(new Date())} onChange={setStartDate} label="Start date" />
          </div>
          {generating && (
            <p className="text-xs text-muted-foreground flex items-center gap-2">
              <Spinner size={12} /> Choosing problems and building your schedule — this can take up to a minute.
            </p>
          )}
        </div>
      )}
    </Sheet>
  );
}
