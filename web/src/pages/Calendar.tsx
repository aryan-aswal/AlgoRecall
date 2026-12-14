import { useState, useEffect } from "react";
import { getCalendarRevisions, type CalendarEvent } from "../lib/api";
import { toast } from "sonner";
import { ChevronLeft, ChevronRight, ArrowUpRight, CalendarDays } from "lucide-react";
import { cn } from "../lib/utils";
import {
  Badge, EmptyState, SegmentedControl, Spinner, Toolbar,
} from "../components/mac";
import { difficultyColor, platformName, sysColor, titleCase, revisionLabel } from "../lib/format";

const MONTHS = [
  "January", "February", "March", "April", "May", "June",
  "July", "August", "September", "October", "November", "December",
];
const DAYS = ["Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"];

const pad = (n: number) => String(n).padStart(2, "0");

export default function Calendar() {
  const today = new Date();
  const todayStr = `${today.getFullYear()}-${pad(today.getMonth() + 1)}-${pad(today.getDate())}`;
  const [month, setMonth] = useState(today.getMonth() + 1);
  const [year, setYear] = useState(today.getFullYear());
  const [events, setEvents] = useState<Record<string, CalendarEvent[]>>({});
  const [selectedDay, setSelectedDay] = useState<string>(todayStr);
  const [tab, setTab] = useState<"problem" | "revision">("problem");
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let cancelled = false; // a slower response for a previous month must not overwrite this one
    setLoading(true);
    getCalendarRevisions(month, year)
      .then((d) => { if (!cancelled) setEvents(d.events || {}); })
      .catch(() => { if (!cancelled) toast.error("Couldn't load calendar"); })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => { cancelled = true; };
  }, [month, year]);

  const shiftMonth = (delta: number) => {
    const d = new Date(year, month - 1 + delta, 1);
    setMonth(d.getMonth() + 1);
    setYear(d.getFullYear());
    // Select today if it's in the new month, otherwise the 1st.
    const sameMonth = d.getMonth() === today.getMonth() && d.getFullYear() === today.getFullYear();
    setSelectedDay(sameMonth ? todayStr : `${d.getFullYear()}-${pad(d.getMonth() + 1)}-01`);
  };
  const goToday = () => {
    setMonth(today.getMonth() + 1);
    setYear(today.getFullYear());
    setSelectedDay(todayStr);
  };

  const firstDay = new Date(year, month - 1, 1).getDay();
  const daysInMonth = new Date(year, month, 0).getDate();
  const cells: (number | null)[] = [];
  for (let i = 0; i < firstDay; i++) cells.push(null);
  for (let d = 1; d <= daysInMonth; d++) cells.push(d);
  while (cells.length % 7 !== 0) cells.push(null);

  const dayKey = (d: number) => `${year}-${pad(month)}-${pad(d)}`;
  const selectedEvents = events[selectedDay] || [];
  const problems = selectedEvents.filter((e) => e.type === "problem");
  const revisions = selectedEvents.filter((e) => e.type === "revision");
  const list = tab === "problem" ? problems : revisions;

  return (
    <div className="space-y-4">
      <Toolbar title="Calendar">
        <div className="inline-flex items-center h-7 rounded-md bg-control border border-black/10 dark:border-white/10 shadow-[0_0.5px_1.5px_rgba(0,0,0,0.12)] divide-x divide-border overflow-hidden">
          <button onClick={() => shiftMonth(-1)} aria-label="Previous month" className="h-full px-1.5 active:bg-selection"><ChevronLeft className="w-4 h-4" /></button>
          <button onClick={goToday} className="h-full px-3 text-sm font-medium active:bg-selection">Today</button>
          <button onClick={() => shiftMonth(1)} aria-label="Next month" className="h-full px-1.5 active:bg-selection"><ChevronRight className="w-4 h-4" /></button>
        </div>
      </Toolbar>

      <div className="flex items-baseline gap-2">
        <h2 className="text-2xl font-bold tracking-tight">{MONTHS[month - 1]}</h2>
        <span className="text-2xl font-normal text-muted-foreground">{year}</span>
        {loading && <Spinner className="ml-2 self-center" />}
      </div>

      <div className="flex gap-4 items-start">
        {/* Month grid */}
        <div className="@container flex-1 min-w-0 bg-card rounded-[10px] border border-black/[0.07] dark:border-white/[0.06] overflow-hidden">
          <div className="grid grid-cols-7 border-b border-border">
            {DAYS.map((d) => (
              <div key={d} className="py-1.5 pr-2 text-right text-xs text-muted-foreground">{d}</div>
            ))}
          </div>
          <div className="grid grid-cols-7">
            {cells.map((day, i) => {
              const weekend = i % 7 === 0 || i % 7 === 6;
              const borders = cn("border-border", i % 7 !== 6 && "border-r", i < cells.length - 7 && "border-b");
              if (day === null) {
                return <div key={i} className={cn("min-h-[92px] bg-black/[0.02] dark:bg-white/[0.02]", borders)} />;
              }
              const key = dayKey(day);
              const dayEvents = events[key] || [];
              const isToday = key === todayStr;
              const isSelected = key === selectedDay;
              return (
                <div
                  key={i}
                  onClick={() => setSelectedDay(key)}
                  className={cn(
                    "min-h-[92px] p-1 flex flex-col gap-0.5 min-w-0",
                    borders,
                    weekend && "bg-black/[0.015] dark:bg-white/[0.015]",
                    isSelected && "!bg-accent",
                  )}
                >
                  <div className="flex justify-end">
                    <span className={cn(
                      "min-w-[22px] h-[22px] px-1 rounded-full flex items-center justify-center text-sm tabular-nums",
                      isToday ? "bg-[var(--sys-red)] text-white font-semibold" : "text-foreground/85",
                    )}>
                      {day}
                    </span>
                  </div>
                  {/* Wide month grid: named chips. Narrow grid: coloured dots with a count. */}
                  <div className="hidden @min-[620px]:flex flex-col gap-0.5 min-w-0">
                    {dayEvents.slice(0, 3).map((e, j) => (
                      <div key={j} className="flex items-center gap-1 px-1 min-w-0 rounded-[4px]"
                        style={{ backgroundColor: `color-mix(in srgb, ${sysColor(difficultyColor(e.difficulty))} 13%, transparent)` }}>
                        <span className="w-1.5 h-1.5 rounded-full shrink-0" style={{ backgroundColor: sysColor(difficultyColor(e.difficulty)) }} />
                        <span className="text-[11px] leading-4 truncate">{e.name}</span>
                      </div>
                    ))}
                    {dayEvents.length > 3 && (
                      <span className="text-[11px] leading-4 text-muted-foreground px-1 whitespace-nowrap">+{dayEvents.length - 3} more</span>
                    )}
                  </div>
                  {dayEvents.length > 0 && (
                    <div className="@min-[620px]:hidden flex flex-col items-center gap-1 mt-0.5">
                      <div className="flex flex-wrap justify-center gap-[3px] max-w-[34px]">
                        {dayEvents.slice(0, 6).map((e, j) => (
                          <span key={j} className="w-1.5 h-1.5 rounded-full" style={{ backgroundColor: sysColor(difficultyColor(e.difficulty)) }} />
                        ))}
                      </div>
                      <span className="text-[10px] leading-3 text-muted-foreground tabular-nums">{dayEvents.length}</span>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </div>

        {/* Day inspector */}
        <aside className="w-60 xl:w-72 shrink-0 bg-card rounded-[10px] border border-black/[0.07] dark:border-white/[0.06] overflow-hidden sticky top-0">
          <div className="px-3.5 pt-3 pb-2.5 border-b border-border">
            <p className="text-sm font-semibold">
              {new Date(selectedDay + "T00:00:00").toLocaleDateString(undefined, { weekday: "long", month: "long", day: "numeric" })}
            </p>
            <SegmentedControl
              className="w-full mt-2.5"
              value={tab}
              onChange={setTab}
              options={[
                { value: "problem", label: `Problems (${problems.length})` },
                { value: "revision", label: `Revisions (${revisions.length})` },
              ]}
            />
          </div>
          <div className="max-h-[480px] overflow-auto">
            {list.length === 0 ? (
              <EmptyState icon={CalendarDays} title={tab === "problem" ? "No Problems" : "No Revisions"} message="Nothing is scheduled for this day." />
            ) : (
              <div className="divide-y divide-border">
                {list.map((e, i) => (
                  <div key={i} className="flex items-start gap-2.5 px-3.5 py-2.5">
                    <span className="w-[3px] self-stretch rounded-full shrink-0" style={{ backgroundColor: sysColor(difficultyColor(e.difficulty)) }} />
                    <div className="flex-1 min-w-0">
                      <p className="text-sm font-medium leading-snug">{e.name}</p>
                      <p className="text-xs text-muted-foreground mt-0.5">{platformName(e.platform)} · {e.time}</p>
                      <div className="flex items-center gap-1 mt-1.5">
                        <Badge color={difficultyColor(e.difficulty)}>{titleCase(e.difficulty)}</Badge>
                        {tab === "revision" && <Badge color="purple">{revisionLabel(e.revision, e.totalRevisions)}</Badge>}
                      </div>
                    </div>
                    {e.url && (
                      <a href={e.url} target="_blank" rel="noopener noreferrer" aria-label="Open problem" draggable={false}
                        className="w-6 h-6 rounded-md flex items-center justify-center text-primary hover:bg-muted shrink-0">
                        <ArrowUpRight className="w-4 h-4" />
                      </a>
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
          <div className="px-3.5 py-2 border-t border-border flex items-center justify-center gap-4">
            {["EASY", "MEDIUM", "HARD"].map((d) => (
              <span key={d} className="flex items-center gap-1.5 text-[11px] text-muted-foreground">
                <span className="w-2 h-2 rounded-full" style={{ backgroundColor: sysColor(difficultyColor(d)) }} />
                {titleCase(d)}
              </span>
            ))}
          </div>
        </aside>
      </div>
    </div>
  );
}
