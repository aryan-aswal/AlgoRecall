import { useState, useEffect } from "react";
import {
  getAnalyticsProgress, getAnalyticsTopicMastery, getAnalyticsStreak,
  type AnalyticsProgress, type CalendarEvent, type TopicMastery, type StreakData,
} from "../lib/api";
import { toast } from "sonner";
import { PieChart, Pie, Cell, ResponsiveContainer, Tooltip } from "recharts";
import { Target, TrendingUp, Flame, Trophy, PieChart as PieIcon, Layers, type LucideIcon } from "lucide-react";
import { useTheme } from "../lib/use-theme";
import ProfileStatsCards from "../components/ProfileStatsCards";
import { dayKey, getEventsBetween } from "../lib/events";
import {
  Card, EmptyState, IconTile, PageSkeleton, ProgressBar, Ring, SectionHeader, Toolbar,
} from "../components/mac";
import { plural, sysColor, type SystemColor } from "../lib/format";

const MONTHS = 12;

/** First day of the month that starts the heatmap (12 months including this one). */
function heatmapStart(today = new Date()) {
  return new Date(today.getFullYear(), today.getMonth() - (MONTHS - 1), 1);
}

/** Resolves a CSS custom property, since SVG chart attributes can't use var(). */
function cssVar(name: string) {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim();
}

export default function Analytics() {
  useTheme(); // re-render (and re-resolve chart colors) when the appearance changes
  const [progress, setProgress] = useState<AnalyticsProgress | null>(null);
  const [mastery, setMastery] = useState<TopicMastery | null>(null);
  const [streak, setStreak] = useState<StreakData | null>(null);
  const [history, setHistory] = useState<Record<string, CalendarEvent[]>>({});
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    const end = new Date();
    const start = heatmapStart(end);
    Promise.all([
      getAnalyticsProgress(), getAnalyticsTopicMastery(), getAnalyticsStreak(),
      getEventsBetween(start, end).catch(() => ({})),
    ])
      .then(([p, m, s, h]) => { setProgress(p); setMastery(m); setStreak(s); setHistory(h); })
      .catch(() => toast.error("Couldn't load analytics"))
      .finally(() => setLoading(false));
  }, []);

  if (loading) return <><Toolbar title="Analytics" /><PageSkeleton /></>;
  if (!progress) return <Toolbar title="Analytics" />;

  const donutData = [
    { name: "Completed", value: progress.completedRevisions, color: cssVar("--sys-green") },
    { name: "Skipped", value: progress.skippedRevisions, color: cssVar("--sys-orange") },
    { name: "Pending", value: progress.pendingRevisions, color: cssVar("--sys-purple") },
  ].filter((d) => d.value > 0);
  const totalRevisions = donutData.reduce((n, d) => n + d.value, 0);
  const handled = progress.completedRevisions + progress.skippedRevisions;

  const current = streak?.currentStreak || 0;
  const best = streak?.longestStreak || 0;
  const sortedTopics = [...(mastery?.topics || [])].sort((a, b) => b.solvedCount - a.solvedCount);

  return (
    <div className="space-y-7">
      <Toolbar title="Analytics" subtitle="Your progress over time" />

      {/* Rings */}
      <Card className="p-6 flex items-center gap-10">
        <Ring value={progress.completionRate / 100} size={156} stroke={16} color="red">
          <Ring value={handled ? progress.completedRevisions / handled : 0} size={116} stroke={16} color="green">
            <Ring value={best ? current / best : 0} size={76} stroke={16} color="blue" />
          </Ring>
        </Ring>
        <div className="flex-1 grid grid-cols-3 gap-6">
          <RingStat color="red" label="Completion" value={`${progress.completionRate}%`} detail="of revisions due so far" />
          <RingStat color="green" label="Follow-through" value={`${progress.completedRevisions}/${handled}`} detail="done vs. skipped" />
          <RingStat color="blue" label="Streak" value={plural(current, "day")} detail={`Best: ${plural(best, "day")}`} />
        </div>
      </Card>

      <div className="grid grid-cols-4 gap-3">
        <Stat icon={Target} color="blue" label="Problems Solved" value={progress.totalProblemsSolved} />
        <Stat icon={TrendingUp} color="green" label="Completion Rate" value={progress.completionRate} unit="%" />
        <Stat icon={Flame} color="orange" label="Current Streak" value={current} unit={current === 1 ? "day" : "days"} />
        <Stat icon={Trophy} color="yellow" label="Best Streak" value={best} unit={best === 1 ? "day" : "days"} />
      </div>

      <ProfileStatsCards />

      <section>
        <SectionHeader title="Activity" subtitle="Completed work over the past year" />
        <Card className="p-5"><Heatmap history={history} /></Card>
      </section>

      <div className="grid grid-cols-2 gap-5 items-start">
        <section>
          <SectionHeader title="Revision Breakdown" />
          <Card>
            {donutData.length === 0 ? (
              <EmptyState icon={PieIcon} title="No Revisions Yet" message="Complete or skip revisions to see your breakdown." />
            ) : (
              <div className="p-5 flex flex-col items-center">
                <div className="w-52 h-52 relative">
                  <ResponsiveContainer width="100%" height="100%">
                    <PieChart>
                      <Pie data={donutData} cx="50%" cy="50%" innerRadius={70} outerRadius={98} paddingAngle={2} cornerRadius={4}
                        dataKey="value" stroke={cssVar("--card")} strokeWidth={2} isAnimationActive={false}>
                        {donutData.map((d) => <Cell key={d.name} fill={d.color} />)}
                      </Pie>
                      <Tooltip
                        contentStyle={{
                          backgroundColor: cssVar("--card"),
                          border: `0.5px solid ${cssVar("--border")}`,
                          borderRadius: 8, fontSize: 12, padding: "4px 8px",
                          boxShadow: "0 4px 16px rgba(0,0,0,0.12)",
                        }}
                        itemStyle={{ color: cssVar("--foreground") }}
                      />
                    </PieChart>
                  </ResponsiveContainer>
                  <div className="absolute inset-0 flex flex-col items-center justify-center pointer-events-none">
                    <span className="text-[28px] font-semibold tabular-nums leading-8">{totalRevisions}</span>
                    <span className="text-xs text-muted-foreground">Revisions</span>
                  </div>
                </div>
                <div className="w-full mt-4 divide-y divide-border">
                  {donutData.map((d) => (
                    <div key={d.name} className="flex items-center gap-2 py-2 text-sm">
                      <span className="w-2.5 h-2.5 rounded-full" style={{ backgroundColor: d.color }} />
                      <span className="flex-1">{d.name}</span>
                      <span className="font-medium tabular-nums">{d.value}</span>
                      <span className="w-10 text-right text-xs text-muted-foreground tabular-nums">
                        {Math.round((d.value / totalRevisions) * 100)}%
                      </span>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </Card>
        </section>

        <section>
          <SectionHeader title="Topic Mastery" subtitle={sortedTopics.length ? plural(sortedTopics.length, "topic") : undefined} />
          <Card>
            {sortedTopics.length === 0 ? (
              <EmptyState icon={Layers} title="No Topics Yet" message="Solve problems to see how you're doing in each topic." />
            ) : (
              <div className="max-h-[420px] overflow-auto divide-y divide-border">
                {sortedTopics.map((t) => {
                  const pct = t.totalCount > 0 ? Math.round((t.solvedCount / t.totalCount) * 100) : 0;
                  return (
                    <div key={t.topic} className="px-4 py-2.5">
                      <div className="flex items-center justify-between mb-1.5">
                        <span className="text-sm truncate">{t.topic}</span>
                        <span className="text-xs text-muted-foreground tabular-nums shrink-0 ml-2">
                          {t.solvedCount} of {t.totalCount} · <span className="font-medium text-foreground">{pct}%</span>
                        </span>
                      </div>
                      <ProgressBar value={pct} color={pct >= 70 ? "green" : pct >= 40 ? "orange" : "blue"} />
                    </div>
                  );
                })}
              </div>
            )}
          </Card>
        </section>
      </div>
    </div>
  );
}

function RingStat({ color, label, value, detail }: { color: SystemColor; label: string; value: string; detail: string }) {
  return (
    <div>
      <p className="text-xs font-medium text-muted-foreground">{label}</p>
      <p className="text-[26px] leading-8 font-semibold tabular-nums tracking-tight" style={{ color: sysColor(color) }}>{value}</p>
      <p className="text-xs text-muted-foreground">{detail}</p>
    </div>
  );
}

function Stat({ icon, color, label, value, unit }: {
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

/** Completed problems and revisions per day, one block per month. */
function Heatmap({ history }: { history: Record<string, CalendarEvent[]> }) {
  const today = new Date();
  const todayKey = dayKey(today);
  const [hover, setHover] = useState<{ key: string; n: number; x: number; y: number } | null>(null);
  const count = (key: string) => (history[key] || []).filter((e) => e.status === "COMPLETED").length;

  const start = heatmapStart(today);
  const months = Array.from({ length: MONTHS }, (_, i) => {
    const first = new Date(start.getFullYear(), start.getMonth() + i, 1);
    const daysIn = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
    const days = Array.from({ length: daysIn }, (_, d) => new Date(first.getFullYear(), first.getMonth(), d + 1));
    const weeks = Math.ceil((first.getDay() + daysIn) / 7);
    const total = days.reduce((n, d) => n + count(dayKey(d)), 0);
    return { first, days, weeks, total };
  });
  const max = Math.max(1, ...months.flatMap((m) => m.days.map((d) => count(dayKey(d)))));
  const yearTotal = months.reduce((n, m) => n + m.total, 0);
  const activeDays = months.reduce((n, m) => n + m.days.filter((d) => count(dayKey(d)) > 0).length, 0);
  const level = (n: number) => (n === 0 ? 0 : Math.ceil((n / max) * 4));
  const bg = (l: number) => (l === 0 ? "var(--muted)" : `color-mix(in srgb, var(--sys-green) ${[0, 30, 55, 78, 100][l]}%, transparent)`);

  return (
    <div className="relative" onMouseLeave={() => setHover(null)}>
      {/* One grid for the whole year so every square is the same size; a narrow spacer column separates months. */}
      <div className="grid gap-[3px]"
        style={{
          gridTemplateColumns: months.map((m, i) => `repeat(${m.weeks}, minmax(0, 1fr))${i < months.length - 1 ? " 10px" : ""}`).join(" "),
          gridTemplateRows: "repeat(7, auto) auto",
        }}>
        {months.map(({ first, days, weeks, total }, mi) => {
          const col0 = months.slice(0, mi).reduce((n, m) => n + m.weeks + 1, 0) + 1; // +1 per spacer column
          return [
            ...days.map((d) => {
              const key = dayKey(d);
              const future = key > todayKey;
              const n = count(key);
              const week = Math.floor((first.getDay() + d.getDate() - 1) / 7);
              return (
                <span key={key}
                  onMouseEnter={(e) => {
                    const r = (e.currentTarget as HTMLElement).getBoundingClientRect();
                    const box = (e.currentTarget.closest(".relative") as HTMLElement).getBoundingClientRect();
                    setHover({ key, n, x: Math.min(Math.max(r.left - box.left + r.width / 2, 110), box.width - 110), y: r.top - box.top });
                  }}
                  className="aspect-square w-full rounded-[3px]"
                  style={{
                    gridRow: d.getDay() + 1, gridColumn: col0 + week,
                    backgroundColor: future ? "transparent" : bg(level(n)),
                    boxShadow: future ? "inset 0 0 0 1px var(--border)" : undefined,
                    outline: key === todayKey ? "1.5px solid var(--sys-green)" : undefined, outlineOffset: 1,
                  }} />
              );
            }),
            <p key={`label-${mi}`} className="mt-1.5 text-[11px] font-medium text-muted-foreground whitespace-nowrap overflow-hidden"
              style={{ gridRow: 8, gridColumn: `${col0} / span ${weeks}` }}>
              {first.toLocaleDateString(undefined, { month: "short" })}
              {total > 0 && <span className="ml-1 text-[var(--sys-green)] tabular-nums">{total}</span>}
            </p>,
          ];
        })}
      </div>

      {hover && (
        <div className="absolute z-10 -translate-x-1/2 -translate-y-full -mt-2 px-2 py-1 rounded-md bg-popover backdrop-blur-xl text-xs whitespace-nowrap pointer-events-none shadow-[0_4px_16px_rgba(0,0,0,0.18),0_0_0_0.5px_var(--border)]"
          style={{ left: hover.x, top: hover.y - 6 }}>
          <span className="font-semibold">{new Date(`${hover.key}T00:00:00`).toLocaleDateString(undefined, { weekday: "short", day: "numeric", month: "short", year: "numeric" })}</span>
          <span className="text-muted-foreground"> · {hover.key > todayKey ? "upcoming" : hover.n ? `${plural(hover.n, "task")} completed` : "nothing completed"}</span>
        </div>
      )}

      <div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-1.5 mt-4 text-xs text-muted-foreground">
        <span>{plural(yearTotal, "task")} completed · {plural(activeDays, "active day")} · each square is a day, each column a week (Sun–Sat)</span>
        <span className="flex items-center gap-1">
          Less {[0, 1, 2, 3, 4].map((l) => <span key={l} className="w-[11px] h-[11px] rounded-[3px]" style={{ backgroundColor: bg(l) }} />)} More
        </span>
      </div>
    </div>
  );
}
