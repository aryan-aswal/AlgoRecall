import { useState, useEffect, useCallback } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import {
  addProblemsToPlan, browseProblems, deleteStudyPlan, getSettings, getStudyPlans, moveProblemDate, removeProblemFromPlan, updateStudyPlan,
  type BrowseProblem, type Settings, type StudyPlan, type StudyPlanProblemResponse,
} from "../lib/api";
import { toast } from "sonner";
import {
  BookOpen, Clock, ChevronLeft, ArrowUpRight, Plus, Repeat, Layers, Pencil, Trash2, Upload, Sparkles, CalendarDays, Check, ListPlus,
} from "lucide-react";
import {
  Alert, AlertIcon, Badge, Button, Card, EmptyState, PageSkeleton, SectionHeader, SearchField, Sheet, Spinner, TextArea, TextField, Toolbar,
} from "../components/mac";
import IntervalEditor from "../components/IntervalEditor";
import DatePicker from "../components/DatePicker";
import { AiPlanSheet, ImportSheet } from "../components/PlanImport";
import { difficultyColor, platformMonogram, platformName, plural, sysColor, titleCase, type SystemColor } from "../lib/format";
import { fromDays, normalizeDays } from "../lib/intervals";
import { dayKey } from "../lib/events";
import { cn } from "../lib/utils";

const PLAN_COLORS: SystemColor[] = ["blue", "purple", "orange", "green", "pink", "teal", "indigo", "red"];

const planColor = (plan: StudyPlan): SystemColor => PLAN_COLORS[plan.id % PLAN_COLORS.length];

function planGradient(color: SystemColor) {
  const c = sysColor(color);
  return `linear-gradient(150deg, color-mix(in srgb, ${c} 72%, white) 0%, ${c} 55%, color-mix(in srgb, ${c} 80%, black) 100%)`;
}

function formatInterval(days: number) {
  if (days % 30 === 0) return `${days / 30} mo`;
  if (days % 7 === 0) return `${days / 7} wk`;
  return `${days} d`;
}

const problemDate = (p: StudyPlanProblemResponse) => p.scheduledDate || p.dateAdded || null;

function relativeDay(iso: string) {
  const today = dayKey(new Date());
  const tomorrow = dayKey(new Date(Date.now() + 86400000));
  if (iso === today) return "Today";
  if (iso === tomorrow) return "Tomorrow";
  const d = new Date(`${iso}T00:00:00`);
  const sameYear = d.getFullYear() === new Date().getFullYear();
  return d.toLocaleDateString(undefined, { weekday: "short", month: "short", day: "numeric", ...(sameYear ? {} : { year: "numeric" }) });
}

function difficultyCounts(problems: StudyPlanProblemResponse[]) {
  const counts = { EASY: 0, MEDIUM: 0, HARD: 0 };
  for (const p of problems) {
    const d = (p.difficulty || "").toUpperCase() as keyof typeof counts;
    if (d in counts) counts[d]++;
  }
  return counts;
}

/** Thin stacked bar showing the easy / medium / hard mix. */
function MixBar({ problems }: { problems: StudyPlanProblemResponse[] }) {
  const c = difficultyCounts(problems);
  const total = c.EASY + c.MEDIUM + c.HARD || 1;
  return (
    <div className="flex h-1.5 rounded-full overflow-hidden gap-[2px]">
      {(["EASY", "MEDIUM", "HARD"] as const).map((d) => c[d] > 0 && (
        <span key={d} style={{ width: `${(c[d] / total) * 100}%`, backgroundColor: `rgba(255,255,255,${d === "EASY" ? 0.95 : d === "MEDIUM" ? 0.65 : 0.4})` }} />
      ))}
    </div>
  );
}

export default function Library() {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [plans, setPlans] = useState<StudyPlan[]>([]);
  const [loading, setLoading] = useState(true);
  const [settings, setSettings] = useState<Settings | null>(null);
  const [sheet, setSheet] = useState<"import" | "ai" | null>(null);

  const load = useCallback(() => getStudyPlans()
    .then(setPlans)
    .catch(() => toast.error("Couldn't load study plans"))
    .finally(() => setLoading(false)), []);

  useEffect(() => {
    load();
    getSettings().then(setSettings).catch(() => {});
  }, [load]);

  const selectedId = Number(params.get("plan")) || null;
  const select = (id: number | null) => setParams(id ? { plan: String(id) } : {});

  if (loading) return <><Toolbar title="Study Plans" /><PageSkeleton /></>;

  const selected = plans.find((p) => p.id === selectedId) || null;
  if (selected) {
    return (
      <PlanDetail
        plan={selected}
        onBack={() => select(null)}
        onChange={(updated) => setPlans((prev) => prev.map((p) => (p.id === updated.id ? updated : p)))}
        onReload={load}
        onDeleted={() => { setPlans((prev) => prev.filter((p) => p.id !== selected.id)); select(null); }}
      />
    );
  }

  const totalProblems = plans.reduce((n, p) => n + p.problems.length, 0);

  return (
    <div className="space-y-6">
      <Toolbar title="Study Plans" subtitle={plans.length ? `${plural(plans.length, "plan")} · ${plural(totalProblems, "problem")}` : undefined}>
        <Button icon={Sparkles} onClick={() => setSheet("ai")}>Generate with AI</Button>
        <Button icon={Upload} onClick={() => setSheet("import")}>Import…</Button>
        <Button icon={Plus} variant="primary" onClick={() => navigate("/add")}>New Plan</Button>
      </Toolbar>

      {plans.length === 0 ? (
        <Card>
          <EmptyState icon={Layers} title="No Study Plans" message="Build one step by step, import a dated schedule from a JSON file, or describe what you want and let AI plan it.">
            <div className="flex gap-2">
              <Button variant="primary" onClick={() => navigate("/add")}>Create a Plan</Button>
              <Button icon={Sparkles} onClick={() => setSheet("ai")}>Generate with AI</Button>
            </div>
          </EmptyState>
        </Card>
      ) : (
        <div className="grid grid-cols-[repeat(auto-fill,minmax(250px,1fr))] gap-4">
          {plans.map((plan) => {
            const dates = plan.problems.map(problemDate).filter(Boolean).sort() as string[];
            const span = dates.length > 1 && dates[0] !== dates[dates.length - 1]
              ? `${relativeDay(dates[0])} – ${relativeDay(dates[dates.length - 1])}` : null;
            return (
              <button
                key={plan.id}
                onClick={() => select(plan.id)}
                className="group relative overflow-hidden h-[164px] rounded-2xl p-4 text-left text-white flex flex-col shadow-[0_2px_10px_rgba(0,0,0,0.1),inset_0_0.5px_0_rgba(255,255,255,0.35)] hover:shadow-[0_6px_22px_rgba(0,0,0,0.16)] hover:-translate-y-px active:translate-y-0 active:brightness-95 transition-all duration-200"
                style={{ background: planGradient(planColor(plan)) }}
              >
                <BookOpen className="absolute -right-4 -bottom-6 w-32 h-32 opacity-[0.12] group-hover:opacity-[0.18] transition-opacity" strokeWidth={1.2} />
                <div className="w-9 h-9 rounded-[10px] bg-white/20 backdrop-blur flex items-center justify-center">
                  <BookOpen className="w-[18px] h-[18px]" />
                </div>
                <div className="mt-auto relative min-w-0 w-full">
                  <p className="text-[17px] font-semibold leading-6 truncate">{plan.name}</p>
                  <p className="text-xs text-white/80 truncate mb-2.5">
                    {plural(plan.problems.length, "problem")}
                    {span ? <> · {span}</> : plan.reminderTime && <> · {plan.reminderTime}</>}
                  </p>
                  <MixBar problems={plan.problems} />
                </div>
              </button>
            );
          })}
          <button onClick={() => navigate("/add")}
            className="h-[164px] rounded-2xl border-2 border-dashed border-black/10 dark:border-white/10 flex flex-col items-center justify-center gap-2 text-muted-foreground hover:text-primary hover:border-primary/40 transition-colors">
            <Plus className="w-6 h-6" />
            <span className="text-sm font-medium">New Plan</span>
          </button>
        </div>
      )}

      {sheet === "import" && <ImportSheet onClose={() => { setSheet(null); load(); }} />}
      {sheet === "ai" && <AiPlanSheet settings={settings} onSettingsChange={setSettings} onClose={() => { setSheet(null); load(); }} />}
    </div>
  );
}

/* ─── Plan detail ─── */

function PlanDetail({ plan, onBack, onChange, onReload, onDeleted }: {
  plan: StudyPlan; onBack: () => void; onChange: (p: StudyPlan) => void; onReload: () => void; onDeleted: () => void;
}) {
  const [filter, setFilter] = useState("");
  const [editing, setEditing] = useState(false);
  const [adding, setAdding] = useState(false);
  const [confirmDelete, setConfirmDelete] = useState(false);
  const [removing, setRemoving] = useState<StudyPlanProblemResponse | null>(null);
  const today = dayKey(new Date());

  const color = planColor(plan);
  const counts = difficultyCounts(plan.problems);
  const problems = plan.problems.filter((p) => p.title.toLowerCase().includes(filter.toLowerCase()));

  // Group problems by their scheduled date.
  const groups = new Map<string, StudyPlanProblemResponse[]>();
  for (const p of [...problems].sort((a, b) => (problemDate(a) || "").localeCompare(problemDate(b) || ""))) {
    const key = problemDate(p) || "Unscheduled";
    groups.set(key, [...(groups.get(key) || []), p]);
  }

  const move = async (p: StudyPlanProblemResponse, date: string) => {
    if (!p.studyPlanProblemId) return;
    try {
      onChange(await moveProblemDate(plan.id, p.studyPlanProblemId, date));
      toast.success(`Moved “${p.title}” to ${relativeDay(date)}`);
    } catch (e) { toast.error((e as Error).message || "Couldn't move that problem"); }
  };

  const remove = async () => {
    const p = removing;
    setRemoving(null);
    if (!p) return;
    try {
      await removeProblemFromPlan(plan.id, p.id);
      toast.success(`Removed “${p.title}”`);
      onReload();
    } catch (e) { toast.error((e as Error).message || "Couldn't remove that problem"); }
  };

  const destroy = async () => {
    setConfirmDelete(false);
    try {
      await deleteStudyPlan(plan.id);
      toast.success(`Deleted “${plan.name}”`);
      onDeleted();
    } catch (e) { toast.error((e as Error).message || "Couldn't delete the plan"); }
  };

  return (
    <div className="space-y-6">
      <Toolbar
        title={plan.name}
        subtitle={plural(plan.problems.length, "problem")}
        leading={<Button variant="toolbar" aria-label="Back to Study Plans" onClick={onBack}><ChevronLeft className="w-5 h-5" /></Button>}
      >
        <Button icon={ListPlus} onClick={() => setAdding(true)}>Add Problems</Button>
        <Button icon={Pencil} onClick={() => setEditing(true)}>Edit</Button>
        <Button variant="toolbar" aria-label="Delete plan" onClick={() => setConfirmDelete(true)}><Trash2 className="w-4 h-4" /></Button>
      </Toolbar>

      {/* Banner */}
      <div className="relative overflow-hidden rounded-2xl p-6 text-white shadow-[0_4px_20px_rgba(0,0,0,0.12)]" style={{ background: planGradient(color) }}>
        <BookOpen className="absolute -right-6 -bottom-8 w-48 h-48 opacity-[0.12]" strokeWidth={1.2} />
        <div className="relative">
          <p className="text-xs font-semibold uppercase tracking-wider text-white/75">Study Plan</p>
          <h2 className="text-2xl font-bold tracking-tight mt-1">{plan.name}</h2>
          {plan.description && <p className="text-sm text-white/85 mt-1 max-w-xl selectable">{plan.description}</p>}
          <div className="flex flex-wrap items-center gap-x-5 gap-y-1.5 mt-4 text-[13px] text-white/90">
            {plan.reminderTime && <span className="flex items-center gap-1.5"><Clock className="w-4 h-4" /> Reminders at {plan.reminderTime}</span>}
            {plan.revisionIntervals && plan.revisionIntervals.length > 0 && (
              <span className="flex items-center gap-1.5"><Repeat className="w-4 h-4" /> Revise after {plan.revisionIntervals.map(formatInterval).join(" · ")}</span>
            )}
          </div>
        </div>
      </div>

      <div className="grid grid-cols-4 gap-3">
        {([["Problems", plan.problems.length, "blue"], ["Easy", counts.EASY, "green"], ["Medium", counts.MEDIUM, "orange"], ["Hard", counts.HARD, "red"]] as [string, number, SystemColor][]).map(([label, value, c]) => (
          <Card key={label} className="p-3.5">
            <p className="text-xs font-medium text-muted-foreground flex items-center gap-1.5">
              <span className="w-2 h-2 rounded-full" style={{ backgroundColor: sysColor(c) }} />{label}
            </p>
            <p className="text-2xl font-semibold tabular-nums mt-1">{value}</p>
          </Card>
        ))}
      </div>

      <section>
        <SectionHeader title="Schedule" subtitle="Problems you haven't started yet can be moved to another day.">
          <SearchField value={filter} onChange={setFilter} placeholder="Filter problems" className="w-56" />
        </SectionHeader>
        {plan.problems.length === 0 ? (
          <Card><EmptyState icon={BookOpen} title="No Problems" message="Add problems to start revising."><Button onClick={() => setAdding(true)}>Add Problems…</Button></EmptyState></Card>
        ) : problems.length === 0 ? (
          <Card><EmptyState icon={BookOpen} title="No Matches" message={`No problems match “${filter}”.`} /></Card>
        ) : (
          <div className="space-y-4">
            {[...groups.entries()].map(([date, items]) => (
              <div key={date}>
                <p className={cn("text-xs font-semibold mb-1.5 px-1 flex items-center gap-1.5", date === today ? "text-primary" : "text-muted-foreground")}>
                  <CalendarDays className="w-3.5 h-3.5" />
                  {date === "Unscheduled" ? date : relativeDay(date)}
                  <span className="font-normal">· {plural(items.length, "problem")}</span>
                </p>
                <Card className="divide-y divide-border overflow-hidden">
                  {items.map((p) => (
                    <ProblemRow key={p.studyPlanProblemId ?? p.id} p={p} today={today}
                      onMove={(d) => move(p, d)} onRemove={() => setRemoving(p)} />
                  ))}
                </Card>
              </div>
            ))}
          </div>
        )}
      </section>

      {editing && <EditPlanSheet plan={plan} onClose={() => setEditing(false)} onSaved={(p) => { onChange(p); onReload(); }} />}
      {adding && <AddProblemsSheet plan={plan} onClose={() => setAdding(false)} onAdded={(p) => onChange(p)} />}
      {confirmDelete && (
        <Alert icon={<AlertIcon icon={Trash2} color="red" />} title={`Delete “${plan.name}”?`} message="Its problems, revisions and history will be removed. This can't be undone."
          confirmLabel="Delete" destructive onConfirm={destroy} onCancel={() => setConfirmDelete(false)} />
      )}
      {removing && (
        <Alert icon={<AlertIcon icon={Trash2} color="red" />} title={`Remove “${removing.title}”?`} message="Its upcoming revisions will be removed from this plan."
          confirmLabel="Remove" destructive onConfirm={remove} onCancel={() => setRemoving(null)} />
      )}
    </div>
  );
}

function ProblemRow({ p, today, onMove, onRemove }: {
  p: StudyPlanProblemResponse; today: string; onMove: (date: string) => void; onRemove: () => void;
}) {
  const navigate = useNavigate();
  const mono = platformMonogram(p.platform);
  const total = p.totalRevisions ?? 0;
  const done = p.completedRevisions ?? 0;
  const date = problemDate(p);
  const canMove = p.started === false && !!p.studyPlanProblemId && !!date;
  const next = p.nextRevisionDate && done < total ? (p.nextRevisionDate <= today ? "Due now" : `Next ${relativeDay(p.nextRevisionDate)}`) : null;

  // Fixed column widths keep every row aligned, whatever optional controls it shows.
  return (
    <div className="group grid grid-cols-[32px_minmax(0,1fr)_76px_172px] lg:grid-cols-[32px_minmax(0,1fr)_168px_76px_196px] items-center gap-3 px-4 py-2.5 hover:bg-black/[0.015] dark:hover:bg-white/[0.02]">
      <span className="w-8 h-8 rounded-lg flex items-center justify-center text-[10px] font-bold"
        style={{ color: sysColor(mono.color), backgroundColor: `color-mix(in srgb, ${sysColor(mono.color)} 14%, transparent)` }}>
        {mono.text}
      </span>
      <div className="min-w-0">
        <button type="button" onClick={() => navigate(`/problems/${p.id}`)} title="Open details and notes"
          className="block max-w-full text-sm font-medium truncate text-left hover:text-primary">{p.title}</button>
        <p className="text-xs text-muted-foreground truncate">
          {platformName(p.platform)}
          {p.topicTags && <> · {p.topicTags.split(",").slice(0, 3).join(", ")}</>}
        </p>
      </div>
      <div className="min-w-0 hidden lg:block">
        {total > 0 && (
          <>
            <div className="flex items-center justify-between gap-2 text-[11px] text-muted-foreground mb-1 whitespace-nowrap">
              {done === total
                ? <span className="text-[var(--sys-green)] font-medium flex items-center gap-0.5"><Check className="w-3 h-3" />All done</span>
                : <span className="tabular-nums">{done}/{total} done</span>}
              {next && <span className={cn("truncate", next === "Due now" && "text-primary font-medium")}>{next}</span>}
            </div>
            <div className="h-1 rounded-full bg-black/[0.08] dark:bg-white/[0.1] overflow-hidden">
              <div className="h-full rounded-full bg-[var(--sys-green)]" style={{ width: `${(done / total) * 100}%` }} />
            </div>
          </>
        )}
      </div>
      <div><Badge color={difficultyColor(p.difficulty)}>{titleCase(p.difficulty)}</Badge></div>
      <div className="flex items-center justify-end gap-1.5">
        {canMove && (
          <span className="opacity-0 group-hover:opacity-100 focus-within:opacity-100 transition-opacity">
            <DatePicker compact value={date!} min={today} label={`Move ${p.title}`}
              onChange={(d) => { if (d !== date) onMove(d); }} />
          </span>
        )}
        {p.url && (
          <a href={p.url} target="_blank" rel="noopener noreferrer" draggable={false}
            className="inline-flex items-center gap-1 h-6 px-2.5 text-xs font-medium rounded-full text-primary bg-accent hover:brightness-95 shrink-0">
            Solve <ArrowUpRight className="w-3 h-3" />
          </a>
        )}
        <button onClick={onRemove} aria-label={`Remove ${p.title}`}
          className="w-6 h-6 rounded-md flex items-center justify-center text-muted-foreground hover:text-[var(--sys-red)] hover:bg-muted opacity-0 group-hover:opacity-100 focus:opacity-100 shrink-0">
          <Trash2 className="w-3.5 h-3.5" />
        </button>
      </div>
    </div>
  );
}

/* ─── Edit sheet ─── */

function EditPlanSheet({ plan, onClose, onSaved }: { plan: StudyPlan; onClose: () => void; onSaved: (p: StudyPlan) => void }) {
  const [name, setName] = useState(plan.name);
  const [description, setDescription] = useState(plan.description || "");
  const [reminderTime, setReminderTime] = useState(plan.reminderTime || "");
  const [intervals, setIntervals] = useState(fromDays(plan.revisionIntervals?.length ? plan.revisionIntervals : [1, 3, 7, 30]));
  const [saving, setSaving] = useState(false);

  const original = (plan.revisionIntervals || []).join();
  const days = normalizeDays(intervals);
  const scheduleChanged = days.join() !== original;

  const save = async () => {
    if (!name.trim()) { toast.error("Plan name is required"); return; }
    setSaving(true);
    try {
      const updated = await updateStudyPlan(plan.id, {
        name: name.trim(),
        description: description.trim(),
        reminderTime,
        ...(scheduleChanged ? { revisionIntervals: days } : {}),
      });
      toast.success(scheduleChanged ? "Plan updated — upcoming revisions were rescheduled" : "Plan updated");
      onSaved(updated);
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't save the plan");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Sheet title="Edit Study Plan" onClose={onClose} width={600} footer={
      <>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" onClick={save} disabled={saving} className="min-w-[72px]">
          {saving ? <Spinner size={13} className="text-primary-foreground" /> : "Save"}
        </Button>
      </>
    }>
      <div className="space-y-4">
        <div className="grid grid-cols-[96px_1fr] items-start gap-x-3 gap-y-2.5">
          <label htmlFor="ep-name" className="text-sm text-right pt-1">Name</label>
          <TextField id="ep-name" value={name} onChange={(e) => setName(e.target.value)} maxLength={100} />
          <label htmlFor="ep-desc" className="text-sm text-right pt-1">Description</label>
          <TextArea id="ep-desc" value={description} onChange={(e) => setDescription(e.target.value)} rows={2} maxLength={500} />
          <label htmlFor="ep-time" className="text-sm text-right pt-1">Reminders</label>
          <TextField id="ep-time" type="time" value={reminderTime} onChange={(e) => setReminderTime(e.target.value)} className="w-32" />
        </div>
        <div>
          <p className="text-sm font-semibold mb-1.5">Revision Schedule</p>
          <IntervalEditor intervals={intervals} onChange={setIntervals} />
          {scheduleChanged && (
            <p className="text-xs text-muted-foreground mt-2 flex gap-1.5">
              <Repeat className="w-3.5 h-3.5 shrink-0 mt-px" />
              Upcoming revisions for every problem in this plan will be rescheduled. Completed and skipped revisions are kept.
            </p>
          )}
        </div>
      </div>
    </Sheet>
  );
}

/* ─── Add problems sheet ─── */

function AddProblemsSheet({ plan, onClose, onAdded }: { plan: StudyPlan; onClose: () => void; onAdded: (p: StudyPlan) => void }) {
  const [search, setSearch] = useState("");
  const [results, setResults] = useState<BrowseProblem[]>([]);
  const [searching, setSearching] = useState(false);
  const [picked, setPicked] = useState<Map<number, BrowseProblem>>(new Map());
  const [date, setDate] = useState(dayKey(new Date()));
  const [saving, setSaving] = useState(false);
  const inPlan = new Set(plan.problems.map((p) => p.title));

  useEffect(() => {
    let cancelled = false;
    const t = setTimeout(() => {
      setSearching(true);
      browseProblems({ page: "0", size: "30", ...(search.trim() ? { search: search.trim() } : {}) })
        .then((d) => { if (!cancelled) setResults(d.content ?? []); })
        .catch(() => {})
        .finally(() => { if (!cancelled) setSearching(false); });
    }, 250);
    return () => { cancelled = true; clearTimeout(t); };
  }, [search]);

  const toggle = (p: BrowseProblem) => setPicked((prev) => {
    const next = new Map(prev);
    if (next.has(p.id)) next.delete(p.id); else next.set(p.id, p);
    return next;
  });

  const add = async () => {
    setSaving(true);
    try {
      const r = await addProblemsToPlan(plan.id, [...picked.keys()].map((problemId) => ({ problemId, date })));
      onAdded(r.plan);
      const added = picked.size - r.skipped.length;
      toast.success(`Added ${plural(added, "problem")} on ${relativeDay(date)}${r.skipped.length ? ` · ${r.skipped.length} already in the plan` : ""}`);
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't add problems");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Sheet title={`Add Problems to “${plan.name}”`} onClose={onClose} width={600} footer={
      <>
        <div className="mr-auto flex items-center gap-2">
          <span className="text-sm">Schedule for</span>
          <DatePicker value={date} min={dayKey(new Date())} onChange={setDate} label="Schedule for" />
        </div>
        <Button onClick={onClose}>Cancel</Button>
        <Button variant="primary" onClick={add} disabled={saving || picked.size === 0 || !date} className="min-w-[90px]">
          {saving ? <Spinner size={13} className="text-primary-foreground" /> : picked.size ? `Add ${picked.size}` : "Add"}
        </Button>
      </>
    }>
      <SearchField value={search} onChange={setSearch} placeholder="Search the problem catalog" className="mb-3" />
      <Card className="h-[320px] overflow-auto divide-y divide-border">
        {searching && results.length === 0 ? (
          <div className="h-full flex items-center justify-center"><Spinner /></div>
        ) : results.map((p) => {
          const isSel = picked.has(p.id);
          const already = inPlan.has(p.title);
          return (
            <button key={p.id} disabled={already} onClick={() => toggle(p)}
              className={cn("w-full flex items-center gap-2.5 px-3 py-2 text-left disabled:opacity-40", isSel && "bg-accent")}>
              <span className={cn("w-4 h-4 rounded-[4px] flex items-center justify-center shrink-0",
                isSel ? "bg-primary text-primary-foreground" : "bg-control border border-black/20 dark:border-white/20")}>
                {isSel && <Check className="w-3 h-3" strokeWidth={3.5} />}
              </span>
              <span className="text-sm flex-1 truncate">{p.title}</span>
              {already && <span className="text-[11px] text-muted-foreground">In plan</span>}
              <span className="text-[11px] text-muted-foreground">{platformName(p.platform)}</span>
              <Badge color={difficultyColor(p.difficulty)}>{titleCase(p.difficulty)}</Badge>
            </button>
          );
        })}
      </Card>
    </Sheet>
  );
}
