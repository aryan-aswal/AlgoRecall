import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate, useParams } from "react-router-dom";
import { toast } from "sonner";
import {
  ArrowUpRight, Building2, Check, ChevronLeft, ChevronRight, CircleAlert, Clock, FileText, Lightbulb, Minus, NotebookPen,
  RefreshCw, Sparkles, ThumbsDown, ThumbsUp, Timer, type LucideIcon,
} from "lucide-react";
import {
  getProblemDetail, getProblemNote, saveProblemNote, type ProblemAttempt, type ProblemContent, type ProblemDetail as Detail,
} from "../lib/api";
import { sanitizeProblemHtml } from "../lib/markdown";
import { cn } from "../lib/utils";
import { difficultyColor, platformMonogram, platformName, sysColor, titleCase } from "../lib/format";
import { Badge, Button, Card, EmptyState, Skeleton, Spinner, Toolbar } from "../components/mac";
import MarkdownEditor, { type EditorMode } from "../components/MarkdownEditor";
import AiNotesSheet from "../components/AiNotesSheet";
import { NOTES_TEMPLATE, fenceOf, savedLanguages } from "../lib/notes";

const compact = new Intl.NumberFormat(undefined, { notation: "compact", maximumFractionDigits: 1 });
const MODE_KEY = "notes.editorMode";

function shortDate(iso: string) {
  const d = new Date(iso.length === 10 ? `${iso}T00:00:00` : iso);
  const sameYear = d.getFullYear() === new Date().getFullYear();
  return d.toLocaleDateString(undefined, { month: "short", day: "numeric", ...(sameYear ? {} : { year: "numeric" }) });
}

type SaveState = "idle" | "dirty" | "saving" | "saved" | "error";

/** Remounts per problem so moving between problems starts from a clean state. */
export default function ProblemDetailPage() {
  const { id } = useParams();
  return <ProblemDetail key={id} id={Number(id)} />;
}

function ProblemDetail({ id }: { id: number }) {
  const navigate = useNavigate();
  const [detail, setDetail] = useState<Detail | null>(null);
  const [failed, setFailed] = useState<string | null>(null);
  const [refreshing, setRefreshing] = useState(false);

  const load = useCallback(async (refresh = false) => {
    try {
      setDetail(await getProblemDetail(id, refresh));
      setFailed(null);
    } catch (e) {
      setFailed((e as Error).message || "Couldn't load this problem");
    }
  }, [id]);

  useEffect(() => {
    let cancelled = false;
    getProblemDetail(id)
      .then((d) => { if (!cancelled) setDetail(d); })
      .catch((e) => { if (!cancelled) setFailed((e as Error).message || "Couldn't load this problem"); });
    return () => { cancelled = true; };
  }, [id]);

  const refresh = async () => {
    setRefreshing(true);
    await load(true);
    setRefreshing(false);
  };

  const back = () => (window.history.length > 1 ? navigate(-1) : navigate("/"));
  const backButton = <Button variant="toolbar" aria-label="Back" onClick={back}><ChevronLeft className="w-5 h-5" /></Button>;

  if (failed && !detail) {
    return (
      <>
        <Toolbar title="Problem" leading={backButton} />
        <EmptyState icon={CircleAlert} title="Couldn't Load This Problem" message={failed}>
          <Button onClick={() => load()}>Try Again</Button>
        </EmptyState>
      </>
    );
  }

  const p = detail?.problem;
  const c = detail?.content ?? null;
  const number = p?.problemNumber ?? (c?.source === "LEETCODE" ? c.number : null);
  const title = p ? `${number ? `${number}. ` : ""}${p.title}` : "Problem";

  return (
    <div className="@container">
      <Toolbar title={title} subtitle={p ? platformName(p.platform) : undefined} leading={backButton}>
        {p && (p.platform === "LEETCODE" || p.platform === "GFG") && (
          <Button variant="toolbar" aria-label="Reload from site" title="Reload the statement from the site" onClick={refresh} disabled={refreshing}>
            {refreshing ? <Spinner size={14} /> : <RefreshCw className="w-4 h-4" />}
          </Button>
        )}
        {p?.url && (
          <a href={p.url} target="_blank" rel="noopener noreferrer" draggable={false}
            title={`Solve on ${platformName(p.platform)}`}
            className="inline-flex items-center gap-1 h-7 px-3 text-sm font-medium whitespace-nowrap rounded-md bg-primary text-primary-foreground shadow-[0_0.5px_1.5px_rgba(0,0,0,0.2)] active:brightness-90">
            <span className="label-long">Solve on {platformName(p.platform)}</span><span className="label-short">Solve</span>
            <ArrowUpRight className="w-3.5 h-3.5 shrink-0" />
          </a>
        )}
      </Toolbar>

      <div className="grid grid-cols-1 gap-4 @min-[860px]:grid-cols-2 @min-[860px]:h-[calc(100vh-112px)]">
        <Card className="min-h-0 overflow-auto">
          {!detail ? <StatementSkeleton /> : <Statement detail={detail} />}
        </Card>
        <NotesPane problemId={id} problemTitle={p?.title ?? ""} />
      </div>
    </div>
  );
}

function StatementSkeleton() {
  return (
    <div className="p-6 space-y-3" aria-label="Loading">
      <Skeleton className="h-7 w-2/3" />
      <Skeleton className="h-5 w-1/3" />
      <Skeleton className="h-4 w-full mt-6" /><Skeleton className="h-4 w-full" /><Skeleton className="h-4 w-4/5" />
      <Skeleton className="h-24 w-full mt-4" />
    </div>
  );
}

/* ─── Left pane: everything the site publishes about the problem, plus the user's attempts ─── */

function Statement({ detail }: { detail: Detail }) {
  const navigate = useNavigate();
  const { problem: p, content: c, schedule } = detail;
  const html = useMemo(() => sanitizeProblemHtml(c?.html ?? ""), [c]);
  const inputFormat = useMemo(() => (c?.inputFormat ? sanitizeProblemHtml(c.inputFormat) : ""), [c]);
  const mono = platformMonogram(p.platform);
  const difficulty = p.difficulty || c?.difficulty;
  const topics = c?.topics?.length ? c.topics : (p.topicTags || "").split(",").map((t) => t.trim()).filter(Boolean);
  const solved = schedule.some((s) => s.status === "COMPLETED");

  return (
    <div className="p-6">
      <div className="flex items-start gap-3">
        <span className="w-9 h-9 rounded-[10px] flex items-center justify-center text-[11px] font-bold shrink-0 mt-0.5"
          style={{ color: sysColor(mono.color), backgroundColor: `color-mix(in srgb, ${sysColor(mono.color)} 14%, transparent)` }}>
          {mono.text}
        </span>
        <div className="min-w-0 flex-1">
          <h2 className="text-[21px] leading-7 font-bold tracking-tight selectable">
            {p.problemNumber ? `${p.problemNumber}. ` : ""}{p.title}
          </h2>
          <div className="flex items-center gap-1.5 mt-1.5 flex-wrap">
            {difficulty && <Badge color={difficultyColor(difficulty)}>{titleCase(difficulty)}</Badge>}
            {c?.problemType && <Badge>{c.problemType}</Badge>}
            {c?.paidOnly && <Badge color="yellow">Premium</Badge>}
            {solved && <Badge color="green"><Check className="w-3 h-3 inline -mt-px mr-0.5" strokeWidth={3} />Solved</Badge>}
          </div>
        </div>
      </div>

      {c && <Facts c={c} />}

      {topics.length > 0 && (
        <div className="flex flex-wrap gap-1.5 mt-4">
          {topics.map((t) => <span key={t} className="h-6 px-2.5 rounded-full bg-muted text-xs flex items-center">{t}</span>)}
        </div>
      )}
      {c && c.companies.length > 0 && (
        <div className="flex flex-wrap items-center gap-1.5 mt-2">
          <Building2 className="w-3.5 h-3.5 text-muted-foreground mr-0.5" />
          {c.companies.map((t) => <span key={t} className="h-6 px-2.5 rounded-full bg-[color-mix(in_srgb,var(--sys-orange)_12%,transparent)] text-[var(--sys-orange)] text-xs flex items-center">{t}</span>)}
        </div>
      )}

      <div className="h-px bg-border my-5" />

      {c?.html ? (
        <div className="prose-md statement" dangerouslySetInnerHTML={{ __html: html }} />
      ) : c?.paidOnly ? (
        <Notice icon={CircleAlert}>This is a LeetCode Premium problem, so its statement isn't public. Open it on LeetCode to read it.</Notice>
      ) : (
        <Notice icon={CircleAlert}>{detail.contentError || "The statement isn't available."}</Notice>
      )}

      {c && (c.inputFormat || c.constraints || c.expectedTime || c.expectedSpace) && (
        <div className="mt-6 space-y-4">
          {c.constraints && (
            <Section title="Constraints">
              <pre className="text-[12px] font-mono whitespace-pre-wrap bg-muted rounded-lg px-3 py-2 selectable">{c.constraints}</pre>
            </Section>
          )}
          {(c.expectedTime || c.expectedSpace) && (
            <Section title="Expected Complexity">
              <div className="flex gap-6 text-sm">
                {c.expectedTime && <span><span className="text-muted-foreground">Time</span> <code className="font-mono text-[12px] bg-muted rounded px-1.5 py-0.5 ml-1">{c.expectedTime}</code></span>}
                {c.expectedSpace && <span><span className="text-muted-foreground">Auxiliary space</span> <code className="font-mono text-[12px] bg-muted rounded px-1.5 py-0.5 ml-1">{c.expectedSpace}</code></span>}
              </div>
            </Section>
          )}
          {c.inputFormat && (
            <Disclosure title="Custom Input Format">
              <div className="prose-md statement text-[13px]" dangerouslySetInnerHTML={{ __html: inputFormat }} />
            </Disclosure>
          )}
        </div>
      )}

      {c && c.hints.length > 0 && (
        <div className="mt-6 space-y-1.5">
          {c.hints.map((h, i) => (
            <Disclosure key={i} title={`Hint ${i + 1}`} icon={Lightbulb}>
              <div className="prose-md text-[13px]" dangerouslySetInnerHTML={{ __html: sanitizeProblemHtml(h) }} />
            </Disclosure>
          ))}
        </div>
      )}

      {c && c.exampleTestcases.length > 0 && (
        <Disclosure title={`Example Test Cases (${c.exampleTestcases.length})`} className="mt-1.5">
          <div className="space-y-1.5">
            {c.exampleTestcases.map((t, i) => (
              <pre key={i} className="text-[12px] font-mono whitespace-pre-wrap bg-muted rounded-md px-2.5 py-1.5 selectable">{t}</pre>
            ))}
          </div>
        </Disclosure>
      )}

      {c && c.snippets.length > 0 && <StarterCode snippets={c.snippets} />}

      {c && c.similar.length > 0 && (
        <Section title="Similar Problems" className="mt-6">
          <div className="rounded-lg border border-border divide-y divide-border overflow-hidden">
            {c.similar.map((s) => {
              const inner = (
                <>
                  <span className="flex-1 truncate text-sm">{s.title}</span>
                  {s.difficulty && <span className="text-xs" style={{ color: sysColor(difficultyColor(s.difficulty)) }}>{titleCase(s.difficulty)}</span>}
                  {s.problemId ? <ChevronRight className="w-3.5 h-3.5 text-tertiary-foreground" /> : <ArrowUpRight className="w-3.5 h-3.5 text-tertiary-foreground" />}
                </>
              );
              return s.problemId ? (
                <button key={s.title} onClick={() => navigate(`/problems/${s.problemId}`)} className="w-full flex items-center gap-3 px-3 h-9 text-left hover:bg-muted">{inner}</button>
              ) : (
                <a key={s.title} href={s.url ?? undefined} target="_blank" rel="noopener noreferrer" draggable={false} className="flex items-center gap-3 px-3 h-9 hover:bg-muted">{inner}</a>
              );
            })}
          </div>
        </Section>
      )}

      {c && c.articles.length > 0 && (
        <Section title="Articles" className="mt-6">
          <ul className="space-y-1">
            {c.articles.map((a) => (
              <li key={a}>
                <a href={a} target="_blank" rel="noopener noreferrer" draggable={false} className="text-sm text-primary inline-flex items-center gap-1 hover:underline">
                  <FileText className="w-3.5 h-3.5" />{articleTitle(a)}
                </a>
              </li>
            ))}
          </ul>
        </Section>
      )}

      <Section title="Your Schedule" className="mt-6">
        {schedule.length === 0
          ? <p className="text-sm text-muted-foreground">This problem isn't in any of your study plans.</p>
          : <ScheduleList items={schedule} />}
      </Section>

      <p className="text-[11px] text-tertiary-foreground mt-6 flex items-center gap-1.5">
        {detail.fetchedAt && <>From {platformName(c?.source)} · saved {shortDate(detail.fetchedAt)}</>}
        {detail.stale && <span className="text-[var(--sys-orange)]">· couldn't refresh: {detail.contentError}</span>}
        {c?.author && <> · by {c.author}</>}
      </p>
    </div>
  );
}

function articleTitle(url: string) {
  const slug = url.replace(/\/+$/, "").split("/").pop() || url;
  return titleCase(slug.replace(/-/g, " "));
}

function Facts({ c }: { c: ProblemContent }) {
  const items: { icon: LucideIcon; label: string; value: string }[] = [];
  if (c.stats?.likes != null) items.push({ icon: ThumbsUp, label: "Likes", value: compact.format(c.stats.likes) });
  if (c.stats?.dislikes != null) items.push({ icon: ThumbsDown, label: "Dislikes", value: compact.format(c.stats.dislikes) });
  if (c.stats?.acceptanceRate) items.push({ icon: Check, label: c.source === "GFG" ? "Accuracy" : "Acceptance", value: c.stats.acceptanceRate });
  if (c.stats?.accepted) items.push({ icon: Check, label: "Accepted", value: c.stats.accepted });
  if (c.stats?.submissions) items.push({ icon: FileText, label: "Submissions", value: c.stats.submissions });
  if (c.minutesToSolve) items.push({ icon: Timer, label: "Time to solve", value: `${c.minutesToSolve} min` });
  if (!items.length) return null;
  return (
    <div className="grid grid-cols-[repeat(auto-fill,minmax(112px,1fr))] gap-2 mt-4">
      {items.map((it) => (
        <div key={it.label} className="rounded-lg bg-muted px-3 py-2">
          <p className="text-[11px] text-muted-foreground flex items-center gap-1"><it.icon className="w-3 h-3" />{it.label}</p>
          <p className="text-sm font-semibold tabular-nums mt-0.5">{it.value}</p>
        </div>
      ))}
    </div>
  );
}

function Section({ title, children, className }: { title: string; children: React.ReactNode; className?: string }) {
  return (
    <section className={className}>
      <h3 className="text-[13px] font-semibold mb-2">{title}</h3>
      {children}
    </section>
  );
}

function Disclosure({ title, icon: Icon, children, className }: { title: string; icon?: LucideIcon; children: React.ReactNode; className?: string }) {
  return (
    <details className={cn("group rounded-lg border border-border", className)}>
      <summary className="list-none flex items-center gap-2 h-9 px-3 text-sm font-medium select-none [&::-webkit-details-marker]:hidden">
        <ChevronRight className="w-3.5 h-3.5 text-muted-foreground transition-transform group-open:rotate-90" />
        {Icon && <Icon className="w-3.5 h-3.5 text-[var(--sys-yellow)]" />}
        {title}
      </summary>
      <div className="px-3 pb-3 pt-0.5">{children}</div>
    </details>
  );
}

function Notice({ icon: Icon, children }: { icon: LucideIcon; children: React.ReactNode }) {
  return (
    <div className="flex items-start gap-2 rounded-lg bg-muted px-3 py-2.5 text-sm text-muted-foreground">
      <Icon className="w-4 h-4 mt-0.5 shrink-0" />
      <p>{children}</p>
    </div>
  );
}

function StarterCode({ snippets }: { snippets: ProblemContent["snippets"] }) {
  const preferred = savedLanguages()[0].toLowerCase();
  const initial = snippets.find((s) => s.lang.toLowerCase() === preferred || s.lang.toLowerCase().startsWith(preferred)) ?? snippets[0];
  const [slug, setSlug] = useState(initial.langSlug);
  const current = snippets.find((s) => s.langSlug === slug) ?? snippets[0];
  return (
    <Disclosure title="Starter Code" className="mt-1.5">
      <select value={slug} onChange={(e) => setSlug(e.target.value)} aria-label="Language"
        className="h-6 px-1.5 mb-2 text-xs rounded-md bg-control border border-black/10 dark:border-white/10">
        {snippets.map((s) => <option key={s.langSlug} value={s.langSlug}>{s.lang}</option>)}
      </select>
      <pre className="text-[12px] leading-5 font-mono bg-muted rounded-md px-3 py-2 overflow-x-auto selectable">{current.code}</pre>
    </Disclosure>
  );
}

const STATUS: Record<ProblemAttempt["status"], { label: string; color: string; icon: LucideIcon }> = {
  COMPLETED: { label: "Completed", color: "var(--sys-green)", icon: Check },
  SKIPPED: { label: "Skipped", color: "var(--sys-gray)", icon: Minus },
  PENDING: { label: "Scheduled", color: "var(--primary)", icon: Clock },
};

function ScheduleList({ items }: { items: ProblemAttempt[] }) {
  return (
    <div className="rounded-lg border border-border divide-y divide-border">
      {items.map((s) => {
        const st = STATUS[s.status];
        return (
          <div key={s.id} className="grid grid-cols-[18px_minmax(0,1fr)_auto] items-center gap-2.5 px-3 h-10">
            <st.icon className="w-3.5 h-3.5" style={{ color: st.color }} strokeWidth={2.5} />
            <p className="text-sm truncate">
              {s.revisionNumber <= 1 ? "First attempt" : `Revision ${s.revisionNumber - 1}`}
              {s.planName && <span className="text-muted-foreground"> · {s.planName}</span>}
            </p>
            <span className="text-xs text-muted-foreground tabular-nums">
              {s.status === "COMPLETED" && s.completedAt ? `Done ${shortDate(s.completedAt)}` : `${st.label} ${shortDate(s.scheduledDate)}`}
            </span>
          </div>
        );
      })}
    </div>
  );
}

/* ─── Right pane: the user's notes ─── */

function NotesPane({ problemId, problemTitle }: { problemId: number; problemTitle: string }) {
  const [notes, setNotes] = useState<string | null>(null);
  const [state, setState] = useState<SaveState>("idle");
  const [updatedAt, setUpdatedAt] = useState<string | null>(null);
  const [mode, setMode] = useState<EditorMode>(() => {
    try { return (localStorage.getItem(MODE_KEY) as EditorMode) || "split"; } catch { return "split"; }
  });
  const [ai, setAi] = useState(false);
  const saved = useRef<string>("");
  const latest = useRef<string>("");

  useEffect(() => {
    getProblemNote(problemId)
      .then((n) => { saved.current = n.content; latest.current = n.content; setNotes(n.content); setUpdatedAt(n.updatedAt); setState("idle"); })
      .catch(() => { toast.error("Couldn't load your notes"); setNotes(""); });
  }, [problemId]);

  useEffect(() => { try { localStorage.setItem(MODE_KEY, mode); } catch { /* per-viewer convenience only */ } }, [mode]);

  const save = useCallback(async () => {
    const text = latest.current;
    if (text === saved.current) return;
    setState("saving");
    try {
      const n = await saveProblemNote(problemId, text);
      saved.current = text;
      setUpdatedAt(n.updatedAt);
      setState(latest.current === text ? "saved" : "dirty");
    } catch (e) {
      setState("error");
      toast.error((e as Error).message || "Couldn't save your notes");
    }
  }, [problemId]);

  // Autosave shortly after typing stops, and when leaving the page.
  useEffect(() => {
    if (notes === null || notes === saved.current) return;
    const t = setTimeout(save, 800);
    return () => clearTimeout(t);
  }, [notes, save]);
  useEffect(() => () => {
    if (latest.current !== saved.current) saveProblemNote(problemId, latest.current).catch(() => {});
  }, [problemId]);

  const change = (v: string) => { latest.current = v; setNotes(v); setState("dirty"); };

  const insert = (md: string, how: "replace" | "append") => {
    const current = latest.current.trim();
    change(how === "append" && current ? `${current}\n\n---\n\n${md}\n` : `${md}\n`);
    if (mode === "write") setMode("split");
    toast.success("Notes added. They save automatically.");
  };

  const lang = fenceOf(savedLanguages()[0]);
  const status = state === "saving" ? "Saving…" : state === "dirty" ? "Edited" : state === "error" ? "Not saved"
    : updatedAt ? `Saved ${new Date(updatedAt).toLocaleString(undefined, { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" })}` : "";

  // The header sits inside the editor's card so its top edge lines up with the statement card.
  const header = (
    <div className="flex items-center gap-2 px-3 h-11 border-b border-border shrink-0">
      <NotebookPen className="w-4 h-4 text-[var(--sys-orange)]" />
      <h2 className="text-[15px] font-semibold">Notes</h2>
      <span className={cn("text-xs truncate", state === "error" ? "text-[var(--sys-red)]" : "text-tertiary-foreground")}>{status}</span>
      <div className="ml-auto flex items-center gap-2">
        {notes !== null && !notes.trim() && (
          <Button size="sm" onClick={() => change(NOTES_TEMPLATE(lang))}>Use Template</Button>
        )}
        <Button size="sm" variant="primary" icon={Sparkles} onClick={() => setAi(true)} disabled={notes === null}>Write with AI</Button>
      </div>
    </div>
  );

  return (
    <div className="flex flex-col min-h-0 min-w-0 h-[640px] @min-[860px]:h-auto">
      {notes === null ? (
        <Card className="flex-1 flex flex-col overflow-hidden">{header}<div className="flex-1 flex items-center justify-center"><Spinner /></div></Card>
      ) : (
        <MarkdownEditor className="flex-1" header={header} value={notes} onChange={change} mode={mode} onModeChange={setMode}
          placeholder={"Write your notes in Markdown…\n\n# Intuition\n# Approach\n# Complexity\n# Code\n\nOr use “Write with AI” to explain your approach and let the AI write them."} />
      )}
      {ai && (
        <AiNotesSheet problemId={problemId} problemTitle={problemTitle} currentNotes={notes ?? ""}
          onClose={() => setAi(false)} onInsert={insert} />
      )}
    </div>
  );
}
