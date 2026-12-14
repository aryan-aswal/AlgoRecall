import { useState, useEffect, useCallback } from "react";
import { useNavigate, useSearchParams } from "react-router-dom";
import {
  getDashboard, completeRevision, skipRevision,
  completeByStudyPlanProblem, skipByStudyPlanProblem,
  type CalendarEvent, type DashboardData, type DashboardProblem, type DashboardRevision,
} from "../lib/api";
import { toast } from "sonner";
import {
  ArrowUpRight, SkipForward, Flame, NotebookPen, Target, TrendingUp, BookOpen, RotateCcw, Clock, Check, Minus, CircleCheckBig, Plus, type LucideIcon,
} from "lucide-react";
import { cn } from "../lib/utils";
import { useAuth } from "../lib/auth-context";
import { addDays, dayKey, getEventsBetween } from "../lib/events";
import {
  Alert, AlertIcon, Badge, Button, Card, EmptyState, IconTile, MenuButton, PageSkeleton, Ring, SectionHeader, SegmentedControl, Toolbar,
} from "../components/mac";
import {
  difficultyColor, displayNameOf, greeting, platformMonogram, platformName, plural, revisionLabelFromText, sysColor, titleCase, type SystemColor,
} from "../lib/format";

type Item = { kind: "problem"; data: DashboardProblem } | { kind: "revision"; data: DashboardRevision };

export default function Dashboard() {
  const navigate = useNavigate();
  const { user } = useAuth();
  const [data, setData] = useState<DashboardData | null>(null);
  const [week, setWeek] = useState<Record<string, CalendarEvent[]>>({});
  // The tab lives in the URL so reminders can open "/?tab=revisions" directly.
  const [params, setParams] = useSearchParams();
  const tab: "problems" | "revisions" = params.get("tab") === "revisions" ? "revisions" : "problems";
  const setTab = (t: "problems" | "revisions") => setParams(t === "problems" ? {} : { tab: t }, { replace: true });
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState<{ type: "complete" | "skip"; item: Item } | null>(null);

  const fetchData = useCallback(() => {
    const today = new Date();
    return Promise.all([
      getDashboard().then(setData),
      getEventsBetween(today, addDays(today, 6)).then(setWeek).catch(() => {}),
    ])
      .catch(() => toast.error("Couldn't load today's tasks"))
      .finally(() => setLoading(false));
  }, []);

  useEffect(() => { fetchData(); }, [fetchData]);

  const handleAction = async () => {
    if (!confirm || busy) return;
    const { type, item } = confirm;
    setConfirm(null);
    setBusy(true);
    try {
      if (item.kind === "revision") {
        const id = item.data.revisionScheduleId;
        await (type === "complete" ? completeRevision(id) : skipRevision(id));
      } else if (item.data.studyPlanProblemId) {
        const id = item.data.studyPlanProblemId;
        await (type === "complete" ? completeByStudyPlanProblem(id) : skipByStudyPlanProblem(id));
      }
      toast.success(type === "complete" ? `Completed “${item.data.name}”` : `Skipped “${item.data.name}”`);
      await fetchData();
    } catch (e) {
      toast.error((e as Error).message || "Action failed");
    } finally {
      setBusy(false);
    }
  };

  const todayLabel = new Date().toLocaleDateString(undefined, { weekday: "long", month: "long", day: "numeric" });

  if (loading) return <><Toolbar title="Today" subtitle={todayLabel} /><PageSkeleton /></>;
  if (!data) {
    return (
      <>
        <Toolbar title="Today" subtitle={todayLabel} />
        <EmptyState icon={CircleCheckBig} title="Couldn't Load Today" message="Check that AlgoRecall is running, then try again.">
          <Button onClick={() => { setLoading(true); fetchData(); }}>Try Again</Button>
        </EmptyState>
      </>
    );
  }

  const problemsDone = data.todayProblems.filter((p) => p.solved).length;
  const revisionsDone = data.revisionTasks.filter((r) => r.solved).length;
  const problemsLeft = data.todayProblems.filter((p) => !p.solved && !p.skipped).length;
  const revisionsLeft = data.revisionTasks.filter((r) => !r.solved && !r.skipped).length;
  const overdue = data.revisionTasks.filter((r) => r.overdue && !r.solved && !r.skipped).length;

  const items: Item[] = tab === "problems"
    ? data.todayProblems.map((d) => ({ kind: "problem" as const, data: d }))
    : [...data.revisionTasks]
        .sort((a, b) => Number(b.overdue) - Number(a.overdue))
        .map((d) => ({ kind: "revision" as const, data: d }));

  const summary = problemsLeft + revisionsLeft === 0
    ? (data.todayProblems.length + data.revisionTasks.length > 0 ? "You're all done for today. Nice work!" : "Nothing is scheduled for today.")
    : `You have ${[problemsLeft && plural(problemsLeft, "problem"), revisionsLeft && plural(revisionsLeft, "revision")].filter(Boolean).join(" and ")} left today${overdue ? `, including ${overdue} overdue` : ""}.`;

  return (
    <div className="space-y-7">
      <Toolbar title="Today" subtitle={todayLabel}>
        <Button icon={Plus} onClick={() => navigate("/add")}>New Plan</Button>
      </Toolbar>

      {/* Hero */}
      <Card className="relative overflow-hidden p-6 flex items-center gap-8">
        <div className="absolute inset-0 pointer-events-none opacity-70 dark:opacity-40"
          style={{ background: "radial-gradient(120% 140% at 0% 0%, color-mix(in srgb, var(--primary) 14%, transparent), transparent 55%)" }} />
        <div className="relative flex-1 min-w-0">
          <p className="text-sm font-medium text-primary">{todayLabel}</p>
          <h2 className="text-2xl font-bold tracking-tight mt-0.5">
            {greeting()}{user ? `, ${displayNameOf(user).split(" ")[0]}` : ""}
          </h2>
          <p className="text-sm text-muted-foreground mt-1.5 max-w-md">{summary}</p>
          <div className="flex items-center gap-5 mt-5">
            <RingLegend color="red" label="Problems" value={`${problemsDone}/${data.todayProblems.length}`} />
            <RingLegend color="green" label="Revisions" value={`${revisionsDone}/${data.revisionTasks.length}`} />
            <RingLegend color="orange" label="Streak" value={plural(data.revisionStreak, "day")} />
          </div>
        </div>
        <div className="relative">
          <Ring value={data.todayProblems.length ? problemsDone / data.todayProblems.length : 0} size={132} stroke={15} color="red">
            <Ring value={data.revisionTasks.length ? revisionsDone / data.revisionTasks.length : 0} size={96} stroke={15} color="green" />
          </Ring>
        </div>
      </Card>

      {/* Stats */}
      <div className="grid grid-cols-3 gap-3">
        <StatTile icon={Target} color="blue" label="Problems Solved" value={data.problemsSolved} />
        <StatTile icon={Flame} color="orange" label="Revision Streak" value={data.revisionStreak} unit={data.revisionStreak === 1 ? "day" : "days"} />
        <StatTile icon={TrendingUp} color="green" label="Completion Rate" value={data.completionRate} unit="%" />
      </div>

      {/* Week ahead */}
      <section>
        <SectionHeader title="Coming Up" subtitle="The next seven days">
          <Button variant="plain" size="sm" onClick={() => navigate("/calendar")}>Open Calendar</Button>
        </SectionHeader>
        <div className="grid grid-cols-7 gap-2">
          {Array.from({ length: 7 }).map((_, i) => {
            const d = addDays(new Date(), i);
            const events = week[dayKey(d)] || [];
            return (
              <button key={i} onClick={() => navigate("/calendar")}
                className={cn(
                  "rounded-xl p-2.5 text-left border transition-colors",
                  i === 0 ? "bg-primary text-primary-foreground border-transparent shadow-[0_2px_8px_color-mix(in_srgb,var(--primary)_35%,transparent)]"
                    : "bg-card border-black/[0.07] dark:border-white/[0.06] hover:bg-black/[0.02] dark:hover:bg-white/[0.03]",
                )}>
                <p className={cn("text-[11px] font-medium uppercase tracking-wide", i === 0 ? "text-primary-foreground/80" : "text-muted-foreground")}>
                  {i === 0 ? "Today" : d.toLocaleDateString(undefined, { weekday: "short" })}
                </p>
                <p className="text-xl font-semibold tabular-nums leading-7">{d.getDate()}</p>
                <div className="flex items-center gap-[3px] h-2 mt-1">
                  {events.slice(0, 5).map((e, j) => (
                    <span key={j} className="w-1.5 h-1.5 rounded-full"
                      style={{ backgroundColor: i === 0 ? "rgba(255,255,255,0.9)" : sysColor(difficultyColor(e.difficulty)) }} />
                  ))}
                </div>
                <p className={cn("text-[11px] mt-1", i === 0 ? "text-primary-foreground/80" : "text-muted-foreground")}>
                  {events.length ? plural(events.length, "task") : "Free"}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* Tasks */}
      <section>
        <SectionHeader title="Today's Tasks">
          <SegmentedControl
            value={tab}
            onChange={setTab}
            options={[
              { value: "problems", label: `Problems · ${data.todayProblems.length}`, icon: BookOpen },
              { value: "revisions", label: `Revisions · ${data.revisionTasks.length}`, icon: RotateCcw },
            ]}
          />
        </SectionHeader>
        {items.length === 0 ? (
          <Card>
            <EmptyState
              icon={CircleCheckBig}
              title={tab === "problems" ? "Nothing Scheduled Today" : "All Caught Up"}
              message={tab === "problems" ? "Problems from your study plans appear here on their scheduled day." : "No revisions are due right now."}
            >
              {tab === "problems" && <Button variant="primary" onClick={() => navigate("/add")}>Create a Study Plan</Button>}
            </EmptyState>
          </Card>
        ) : (
          <Card className="divide-y divide-border overflow-hidden">
            {items.map((item) => (
              <TaskRow
                key={item.kind === "revision" ? `r-${item.data.revisionScheduleId}` : `p-${item.data.studyPlanProblemId ?? item.data.id}`}
                item={item}
                disabled={busy}
                onComplete={() => setConfirm({ type: "complete", item })}
                onSkip={() => setConfirm({ type: "skip", item })}
              />
            ))}
          </Card>
        )}
      </section>

      {confirm && (
        <Alert
          icon={confirm.type === "complete" ? <AlertIcon icon={Check} color="green" /> : <AlertIcon icon={SkipForward} color="gray" />}
          title={`${confirm.type === "complete" ? "Complete" : "Skip"} “${confirm.item.data.name}”?`}
          message={confirm.type === "complete"
            ? `This ${confirm.item.kind} will be marked as completed.`
            : `This ${confirm.item.kind} will be skipped for now.`}
          confirmLabel={confirm.type === "complete" ? "Complete" : "Skip"}
          onConfirm={handleAction}
          onCancel={() => setConfirm(null)}
        />
      )}
    </div>
  );
}

function RingLegend({ color, label, value }: { color: SystemColor; label: string; value: string }) {
  return (
    <div>
      <p className="flex items-center gap-1.5 text-xs text-muted-foreground">
        <span className="w-2 h-2 rounded-full" style={{ backgroundColor: sysColor(color) }} />{label}
      </p>
      <p className="text-[17px] font-semibold tabular-nums mt-0.5" style={{ color: sysColor(color) }}>{value}</p>
    </div>
  );
}

function StatTile({ icon, color, label, value, unit }: {
  icon: LucideIcon; color: SystemColor; label: string; value: number; unit?: string;
}) {
  return (
    <Card className="p-4">
      <div className="flex items-center justify-between gap-2">
        <span className="text-xs font-medium text-muted-foreground truncate">{label}</span>
        <IconTile icon={icon} color={color} size={22} />
      </div>
      <p className="mt-2 text-[28px] leading-8 font-semibold tabular-nums tracking-tight">
        {value}
        {unit && <span className="text-[15px] font-medium text-muted-foreground ml-1">{unit}</span>}
      </p>
    </Card>
  );
}

function TaskRow({ item, disabled, onComplete, onSkip }: { item: Item; disabled: boolean; onComplete: () => void; onSkip: () => void }) {
  const navigate = useNavigate();
  const d = item.data;
  const done = d.solved;
  const skipped = d.skipped;
  const actionable = !done && !skipped && (item.kind === "revision" || !!item.data.studyPlanProblemId);
  const mono = platformMonogram(d.platform);
  const openDetails = () => navigate(`/problems/${d.id}`);

  // Fixed columns keep the time and menu aligned on every row.
  return (
    <div className="group grid grid-cols-[20px_32px_minmax(0,1fr)_76px_28px] items-center gap-3 px-4 py-3 hover:bg-black/[0.015] dark:hover:bg-white/[0.02]">
      {/* Reminders-style completion circle */}
      <button
        onClick={actionable ? onComplete : undefined}
        disabled={!actionable || disabled}
        aria-label={done ? "Completed" : skipped ? "Skipped" : "Mark as completed"}
        className={cn(
          "w-5 h-5 rounded-full shrink-0 flex items-center justify-center border-[1.5px] transition-colors",
          done && "bg-[var(--sys-green)] border-[var(--sys-green)] text-white",
          skipped && "bg-muted-foreground/40 border-transparent text-white",
          actionable && "border-tertiary-foreground hover:border-[var(--sys-green)] hover:bg-[color-mix(in_srgb,var(--sys-green)_12%,transparent)]",
        )}
      >
        {done && <Check className="w-3 h-3" strokeWidth={3} />}
        {skipped && <Minus className="w-3 h-3" strokeWidth={3} />}
      </button>

      <span className="w-8 h-8 rounded-lg flex items-center justify-center text-[10px] font-bold shrink-0"
        style={{ color: sysColor(mono.color), backgroundColor: `color-mix(in srgb, ${sysColor(mono.color)} 14%, transparent)` }}>
        {mono.text}
      </span>

      <button type="button" onClick={openDetails} className="min-w-0 text-left" title="Open details and notes">
        <div className="flex items-center gap-1.5 min-w-0">
          <p className={cn("text-sm font-medium truncate group-hover:text-primary", (done || skipped) && "text-muted-foreground line-through decoration-muted-foreground/40")}>{d.name}</p>
          {item.kind === "problem" && item.data.isNew && <Badge color="blue">New</Badge>}
          {item.kind === "revision" && <Badge color="purple">{revisionLabelFromText(item.data.revision)}</Badge>}
          {item.kind === "revision" && item.data.overdue && !done && !skipped && <Badge color="red">Overdue</Badge>}
        </div>
        <div className="flex items-center gap-1.5 mt-0.5 text-xs text-muted-foreground min-w-0">
          <span className="shrink-0">{platformName(d.platform)}</span>
          <span>·</span>
          <span className="shrink-0" style={{ color: sysColor(difficultyColor(d.difficulty)) }}>{titleCase(d.difficulty)}</span>
          {d.tags.length > 0 && <><span>·</span><span className="truncate">{d.tags.slice(0, 3).join(", ")}</span></>}
        </div>
      </button>

      <span className="flex items-center justify-end gap-1 text-xs text-muted-foreground tabular-nums whitespace-nowrap">
        <Clock className="w-3 h-3 shrink-0" />{d.time}
      </span>

      <MenuButton label={`Actions for ${d.name}`} items={[
        { label: "Details & Notes", icon: NotebookPen, onSelect: openDetails },
        { label: d.url ? `Solve on ${platformName(d.platform)}` : "Solve", icon: ArrowUpRight, disabled: !d.url,
          onSelect: () => { if (d.url) window.open(d.url, "_blank", "noopener"); } },
        "separator",
        { label: "Mark as Complete", icon: Check, disabled: !actionable || disabled, onSelect: onComplete },
        { label: "Skip", icon: SkipForward, disabled: !actionable || disabled, onSelect: onSkip },
      ]} />
    </div>
  );
}
