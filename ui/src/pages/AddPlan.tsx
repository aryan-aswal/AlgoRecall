import { useState, useEffect } from "react";
import { useNavigate } from "react-router-dom";
import { browseProblems, getTopics, createStudyPlan, type BrowseProblem } from "../lib/api";
import { toast } from "sonner";
import { cn } from "../lib/utils";
import { Check, ChevronLeft, ChevronRight, ListChecks, X, Zap, Gauge, Leaf, Sparkles, type LucideIcon } from "lucide-react";
import {
  Badge, Button, Card, EmptyState, PopUpButton, SearchField, Spinner, TextArea, TextField, Toolbar,
} from "../components/mac";
import IntervalEditor from "../components/IntervalEditor";
import { fromDays, normalizeDays, toDays, type RevisionInterval } from "../lib/intervals";
import { difficultyColor, platformMonogram, platformName, plural, sysColor, titleCase } from "../lib/format";

const STEPS = ["Details", "Schedule", "Problems"];

const PRESETS: { id: string; label: string; icon: LucideIcon; description: string; days: number[] }[] = [
  { id: "intensive", label: "Intensive", icon: Zap, description: "Interview in a few weeks", days: [1, 2, 4, 7, 14] },
  { id: "standard", label: "Standard", icon: Gauge, description: "Proven spaced repetition", days: [1, 3, 7, 14, 30] },
  { id: "relaxed", label: "Relaxed", icon: Leaf, description: "Long-term retention", days: [3, 7, 21, 45, 90] },
];

function formatOffset(days: number) {
  if (days === 0) return "Today";
  if (days === 1) return "Tomorrow";
  if (days % 30 === 0) return `${days / 30} mo`;
  if (days % 7 === 0) return `${days / 7} wk`;
  return `${days} days`;
}

/** Compact form for preset cards: 1d, 2w, 3mo. */
function shortOffset(days: number) {
  if (days % 30 === 0) return `${days / 30}mo`;
  if (days % 7 === 0) return `${days / 7}w`;
  return `${days}d`;
}

export default function AddPlan() {
  const navigate = useNavigate();
  const [step, setStep] = useState(1);

  // Step 1
  const [name, setName] = useState("");
  const [description, setDescription] = useState("");

  // Step 2
  const [intervals, setIntervals] = useState<RevisionInterval[]>(fromDays(PRESETS[1].days));
  const [reminderTime, setReminderTime] = useState("09:00");

  // Step 3
  const [problems, setProblems] = useState<BrowseProblem[]>([]);
  const [totalPages, setTotalPages] = useState(0);
  const [totalElements, setTotalElements] = useState(0);
  const [page, setPage] = useState(0);
  const [search, setSearch] = useState("");
  const [query, setQuery] = useState("");
  const [platform, setPlatform] = useState("");
  const [difficulty, setDifficulty] = useState("");
  const [topic, setTopic] = useState("");
  const [topics, setTopics] = useState<string[]>([]);
  const [selected, setSelected] = useState<Map<number, BrowseProblem>>(new Map());
  const [submitting, setSubmitting] = useState(false);
  const [browsing, setBrowsing] = useState(true);

  useEffect(() => {
    getTopics().then(setTopics).catch(() => {});
  }, []);

  // Debounce typing so we don't fire a request per keystroke.
  useEffect(() => {
    const t = setTimeout(() => { setQuery(search.trim()); setPage(0); }, 250);
    return () => clearTimeout(t);
  }, [search]);

  useEffect(() => {
    let cancelled = false; // ignore responses for superseded searches
    const params: Record<string, string> = { page: String(page), size: "20" };
    if (query) params.search = query;
    if (platform) params.platform = platform;
    if (difficulty) params.difficulty = difficulty;
    if (topic) params.topic = topic;
    setBrowsing(true);
    browseProblems(params)
      .then((d) => {
        if (cancelled) return;
        setProblems(d.content ?? []);
        setTotalPages(d.page?.totalPages ?? 0);
        setTotalElements(d.page?.totalElements ?? 0);
      })
      .catch(() => { if (!cancelled) toast.error("Couldn't load problems"); })
      .finally(() => { if (!cancelled) setBrowsing(false); });
    return () => { cancelled = true; };
  }, [page, query, platform, difficulty, topic]);

  const toggleProblem = (p: BrowseProblem) => {
    setSelected((prev) => {
      const next = new Map(prev);
      if (next.has(p.id)) next.delete(p.id);
      else next.set(p.id, p);
      return next;
    });
  };

  const scheduleDays = normalizeDays(intervals);
  const activePreset = PRESETS.find((p) => p.days.join() === intervals.map(toDays).join())?.id;

  const handleSubmit = async () => {
    if (!name.trim()) { setStep(1); toast.error("Plan name is required"); return; }
    if (selected.size === 0) { toast.error("Select at least one problem"); return; }
    setSubmitting(true);
    try {
      await createStudyPlan({
        name: name.trim(),
        description: description.trim() || undefined,
        problemIds: Array.from(selected.keys()),
        revisionIntervals: scheduleDays,
        reminderTime: reminderTime || undefined,
      });
      toast.success(`Created “${name.trim()}” with ${plural(selected.size, "problem")}`);
      navigate("/library");
    } catch (err) {
      toast.error((err as Error).message || "Failed to create plan");
    } finally {
      setSubmitting(false);
    }
  };

  const next = () => {
    if (step === 1 && !name.trim()) { toast.error("Plan name is required"); return; }
    setStep(step + 1);
  };

  return (
    <div className="space-y-6 pb-4">
      <Toolbar title="New Study Plan" subtitle={`Step ${step} of 3 — ${STEPS[step - 1]}`} />

      {/* Step indicator */}
      <div className="flex items-center justify-center">
        {STEPS.map((label, i) => {
          const s = i + 1;
          return (
            <div key={label} className="flex items-center">
              <button onClick={() => (s < step ? setStep(s) : undefined)} disabled={s >= step} className="flex items-center gap-2">
                <span className={cn(
                  "w-6 h-6 rounded-full flex items-center justify-center text-xs font-semibold transition-all",
                  step > s && "bg-primary text-primary-foreground",
                  step === s && "bg-primary text-primary-foreground ring-4 ring-accent",
                  step < s && "bg-muted text-muted-foreground",
                )}>
                  {step > s ? <Check className="w-3.5 h-3.5" strokeWidth={3} /> : s}
                </span>
                <span className={cn("text-sm", step === s ? "font-semibold" : "text-muted-foreground")}>{label}</span>
              </button>
              {s < 3 && <div className={cn("w-14 h-[2px] mx-3 rounded-full", step > s ? "bg-primary" : "bg-border")} />}
            </div>
          );
        })}
      </div>

      {/* Step 1: Details */}
      {step === 1 && (
        <div className="max-w-xl mx-auto">
          <Card className="p-6">
            <div className="flex items-center gap-3 mb-5">
              <span className="w-11 h-11 rounded-xl flex items-center justify-center text-white"
                style={{ background: "linear-gradient(150deg, color-mix(in srgb, var(--primary) 70%, white), var(--primary))" }}>
                <Sparkles className="w-5 h-5" />
              </span>
              <div>
                <p className="text-[15px] font-semibold">Name your plan</p>
                <p className="text-xs text-muted-foreground">Group the problems you want to master together.</p>
              </div>
            </div>
            <label htmlFor="plan-name" className="text-xs font-medium text-muted-foreground">Name</label>
            <TextField id="plan-name" value={name} onChange={(e) => setName(e.target.value)} maxLength={100}
              placeholder="e.g. Binary Search Mastery" autoFocus className="h-8 mt-1 mb-4 text-[15px]"
              onKeyDown={(e) => { if (e.key === "Enter") next(); }} />
            <label htmlFor="plan-desc" className="text-xs font-medium text-muted-foreground">Description <span className="font-normal">(optional)</span></label>
            <TextArea id="plan-desc" value={description} onChange={(e) => setDescription(e.target.value)}
              placeholder="What's this plan about?" rows={3} maxLength={500} className="mt-1" />
            <p className="text-xs text-muted-foreground mt-4 mb-1.5">Suggestions</p>
            <div className="flex flex-wrap gap-1.5">
              {["Blind 75", "Dynamic Programming", "Graphs", "Interview Prep"].map((s) => (
                <button key={s} onClick={() => setName(s)}
                  className="h-6 px-2.5 rounded-full text-xs bg-muted hover:bg-selection text-foreground/80">{s}</button>
              ))}
            </div>
          </Card>
        </div>
      )}

      {/* Step 2: Schedule */}
      {step === 2 && (
        <div className="max-w-2xl mx-auto space-y-6">
          <div className="grid grid-cols-3 gap-3">
            {PRESETS.map((p) => (
              <button key={p.id} onClick={() => setIntervals(fromDays(p.days))}
                className={cn(
                  "text-left rounded-xl p-3.5 border transition-all bg-card",
                  activePreset === p.id
                    ? "border-primary ring-[3px] ring-ring"
                    : "border-black/[0.07] dark:border-white/[0.06] hover:border-black/15 dark:hover:border-white/15",
                )}>
                <p.icon className={cn("w-5 h-5", activePreset === p.id ? "text-primary" : "text-muted-foreground")} />
                <p className="text-sm font-semibold mt-2">{p.label}</p>
                <p className="text-xs text-muted-foreground">{p.description}</p>
                <p className="text-[11px] text-muted-foreground/80 mt-1.5 tabular-nums whitespace-nowrap">{p.days.map(shortOffset).join(" · ")}</p>
              </button>
            ))}
          </div>

          <section>
            <div className="flex items-end justify-between mb-2 px-0.5">
              <div>
                <h2 className="text-[15px] font-semibold">Revision Schedule</h2>
                <p className="text-xs text-muted-foreground">Each revision is counted from the day a problem is added.</p>
              </div>
              {!activePreset && <Badge color="purple">Custom</Badge>}
            </div>
            <IntervalEditor intervals={intervals} onChange={setIntervals} />
          </section>

          <Card className="p-4 flex items-center gap-4">
            <div className="flex-1">
              <p className="text-sm font-medium">Reminder time</p>
              <p className="text-xs text-muted-foreground">When reminders for this plan's revisions arrive</p>
            </div>
            <TextField type="time" value={reminderTime} onChange={(e) => setReminderTime(e.target.value)} className="w-32" />
          </Card>

          <ScheduleTimeline days={scheduleDays} reminderTime={reminderTime} />
        </div>
      )}

      {/* Step 3: Browse & Select Problems */}
      {step === 3 && (
        <div className="space-y-3">
          <div className="flex flex-wrap items-center gap-2">
            <SearchField value={search} onChange={setSearch} placeholder="Search problems" className="flex-1 min-w-[200px]" />
            <PopUpButton value={platform} aria-label="Platform" onChange={(e) => { setPlatform(e.target.value); setPage(0); }} className="w-[140px]">
              <option value="">All Platforms</option>
              <option value="LEETCODE">LeetCode</option>
              <option value="GFG">GeeksforGeeks</option>
            </PopUpButton>
            <PopUpButton value={difficulty} aria-label="Difficulty" onChange={(e) => { setDifficulty(e.target.value); setPage(0); }} className="w-[130px]">
              <option value="">All Difficulties</option>
              <option value="EASY">Easy</option>
              <option value="MEDIUM">Medium</option>
              <option value="HARD">Hard</option>
            </PopUpButton>
            <PopUpButton value={topic} aria-label="Topic" onChange={(e) => { setTopic(e.target.value); setPage(0); }} className="w-[160px]">
              <option value="">All Topics</option>
              {topics.map((t) => <option key={t} value={t}>{t}</option>)}
            </PopUpButton>
          </div>

          <Card className="overflow-hidden">
            {problems.length === 0 && !browsing ? (
              <EmptyState icon={ListChecks} title="No Problems Found"
                message="Try a different search or filter. The problem catalog downloads when the app starts, so it may still be loading." />
            ) : (
              <table className="w-full text-sm">
                <thead>
                  <tr className="text-xs text-muted-foreground border-b border-border">
                    <th className="w-10 py-2" />
                    <th className="py-2 px-2 text-left font-medium">Title</th>
                    <th className="py-2 px-2 text-left font-medium w-40">Platform</th>
                    <th className="py-2 px-2 text-left font-medium w-24">Difficulty</th>
                    <th className="py-2 px-2 text-left font-medium">Topics</th>
                  </tr>
                </thead>
                <tbody className={cn("transition-opacity", browsing && "opacity-50")}>
                  {problems.map((p) => {
                    const isSel = selected.has(p.id);
                    const mono = platformMonogram(p.platform);
                    return (
                      <tr key={p.id} onClick={() => toggleProblem(p)}
                        className={cn("even:bg-black/[0.02] dark:even:bg-white/[0.025]", isSel && "!bg-accent")}>
                        <td className="py-2 pl-4">
                          <span className={cn(
                            "w-4 h-4 rounded-[4px] flex items-center justify-center transition-colors",
                            isSel ? "bg-primary text-primary-foreground" : "bg-control border border-black/20 dark:border-white/20 shadow-[0_0.5px_1px_rgba(0,0,0,0.1)]",
                          )}>
                            {isSel && <Check className="w-3 h-3" strokeWidth={3.5} />}
                          </span>
                        </td>
                        <td className="py-2 px-2 font-medium">
                          {p.problemNumber ? <span className="text-muted-foreground font-normal tabular-nums mr-1.5">{p.problemNumber}.</span> : null}
                          {p.title}
                        </td>
                        <td className="py-2 px-2">
                          <span className="inline-flex items-center gap-1.5 text-muted-foreground">
                            <span className="w-5 h-4 rounded-[4px] text-[7px] font-bold flex items-center justify-center"
                              style={{ color: sysColor(mono.color), backgroundColor: `color-mix(in srgb, ${sysColor(mono.color)} 16%, transparent)` }}>
                              {mono.text}
                            </span>
                            {platformName(p.platform)}
                          </span>
                        </td>
                        <td className="py-2 px-2"><Badge color={difficultyColor(p.difficulty)}>{titleCase(p.difficulty)}</Badge></td>
                        <td className="py-2 px-2 text-muted-foreground text-xs max-w-[240px] truncate">{p.topicTags?.split(",").join(", ") || "—"}</td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            )}
          </Card>

          <div className="flex items-center justify-between text-xs text-muted-foreground px-0.5">
            <span>{totalElements.toLocaleString()} problems</span>
            {totalPages > 1 && (
              <div className="flex items-center gap-1">
                <Button variant="toolbar" size="sm" aria-label="Previous page" onClick={() => setPage(Math.max(0, page - 1))} disabled={page === 0}>
                  <ChevronLeft className="w-4 h-4" />
                </Button>
                <span className="tabular-nums">Page {page + 1} of {totalPages}</span>
                <Button variant="toolbar" size="sm" aria-label="Next page" onClick={() => setPage(Math.min(totalPages - 1, page + 1))} disabled={page >= totalPages - 1}>
                  <ChevronRight className="w-4 h-4" />
                </Button>
              </div>
            )}
          </div>
        </div>
      )}

      {/* Floating action bar */}
      <div className="sticky bottom-4 z-10 flex justify-center pointer-events-none">
        <div className="pointer-events-auto flex items-center gap-3 pl-4 pr-2 py-2 rounded-2xl bg-popover backdrop-blur-2xl backdrop-saturate-150 shadow-[0_8px_30px_rgba(0,0,0,0.16),0_0_0_0.5px_rgba(0,0,0,0.12)] dark:shadow-[0_8px_30px_rgba(0,0,0,0.5),0_0_0_0.5px_rgba(255,255,255,0.14)] max-w-full">
          {step === 3 ? (
            <div className="flex items-center gap-1.5 min-w-0 max-w-[520px] overflow-x-auto">
              {selected.size === 0 ? (
                <span className="text-sm text-muted-foreground whitespace-nowrap">Select problems to add to “{name.trim()}”</span>
              ) : (
                <>
                  <span className="text-sm font-semibold whitespace-nowrap mr-1">{selected.size} selected</span>
                  {[...selected.values()].slice(0, 4).map((p) => (
                    <span key={p.id} className="inline-flex items-center gap-1 h-6 pl-2 pr-1 rounded-full bg-accent text-primary text-xs whitespace-nowrap max-w-[150px]">
                      <span className="truncate">{p.title}</span>
                      <button aria-label={`Remove ${p.title}`} onClick={() => toggleProblem(p)} className="rounded-full hover:bg-primary/15 p-0.5"><X className="w-3 h-3" /></button>
                    </span>
                  ))}
                  {selected.size > 4 && <span className="text-xs text-muted-foreground whitespace-nowrap">+{selected.size - 4} more</span>}
                </>
              )}
            </div>
          ) : (
            <span className="text-sm text-muted-foreground whitespace-nowrap">
              {step === 1 ? (name.trim() ? `“${name.trim()}”` : "Give your plan a name to continue") : `${plural(scheduleDays.length + 1, "session")} per problem`}
            </span>
          )}
          <div className="flex gap-2 shrink-0">
            {step > 1 && <Button onClick={() => setStep(step - 1)}>Back</Button>}
            {step < 3 ? (
              <Button variant="primary" onClick={next} className="min-w-[88px]">Continue</Button>
            ) : (
              <Button variant="primary" onClick={handleSubmit} disabled={submitting || selected.size === 0} className="min-w-[100px]">
                {submitting ? <Spinner size={13} className="text-primary-foreground" /> : "Create Plan"}
              </Button>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}

/** Proportional timeline of when each revision lands. */
function ScheduleTimeline({ days, reminderTime }: { days: number[]; reminderTime: string }) {
  const points = [0, ...days];
  const max = Math.max(...points, 1);
  // Square-root scale keeps early revisions from bunching up against "today".
  const pos = (d: number) => (Math.sqrt(d) / Math.sqrt(max)) * 100;
  const today = new Date();
  const dateFor = (d: number) =>
    new Date(today.getFullYear(), today.getMonth(), today.getDate() + d).toLocaleDateString(undefined, { month: "short", day: "numeric" });
  return (
    <Card className="p-5">
      <div className="flex items-baseline justify-between">
        <p className="text-[15px] font-semibold">Preview</p>
        <p className="text-xs text-muted-foreground">For a problem added today · reminders at {reminderTime || "09:00"}</p>
      </div>
      <div className="relative h-[104px] mt-6 mx-8">
        <div className="absolute left-0 right-0 top-[9px] h-[3px] rounded-full"
          style={{ background: "linear-gradient(90deg, var(--sys-green), var(--primary))" }} />
        {points.map((d, i) => (
          <div key={d} className="absolute top-0 -translate-x-1/2 flex flex-col items-center" style={{ left: `${pos(d)}%` }}>
            <span className={cn(
              "w-[21px] h-[21px] rounded-full border-[3px] border-card flex items-center justify-center text-[9px] font-bold shadow-[0_1px_3px_rgba(0,0,0,0.2)]",
              i === 0 ? "bg-[var(--sys-green)] text-white" : "bg-primary text-primary-foreground",
            )}>
              {i}
            </span>
            {/* Alternate labels above/below the track so close dates don't overlap */}
            <div className={cn("flex flex-col items-center", i % 2 === 1 ? "mt-9" : "mt-1.5")}>
              <span className="text-[11px] font-semibold whitespace-nowrap">{dateFor(d)}</span>
              <span className="text-[10px] text-muted-foreground whitespace-nowrap">{i === 0 ? "First attempt" : formatOffset(d)}</span>
            </div>
          </div>
        ))}
      </div>
    </Card>
  );
}
