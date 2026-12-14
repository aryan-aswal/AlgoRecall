import { useEffect, useState } from "react";
import { getProfileStats, type ProfileStats, type SolvedCounts } from "../lib/api";
import { plural, sysColor } from "../lib/format";
import { Card, SectionHeader } from "./mac";

function SolvedBar({ solved }: { solved: SolvedCounts }) {
  const total = Math.max(1, solved.EASY + solved.MEDIUM + solved.HARD);
  return (
    <div>
      <div className="flex h-2 rounded-full overflow-hidden gap-[2px]">
        {(["EASY", "MEDIUM", "HARD"] as const).map((d) => solved[d] > 0 && (
          <span key={d} style={{ width: `${(solved[d] / total) * 100}%`, backgroundColor: sysColor(d === "EASY" ? "green" : d === "MEDIUM" ? "orange" : "red") }} />
        ))}
      </div>
      <div className="flex gap-4 mt-2 text-xs text-muted-foreground">
        {(["EASY", "MEDIUM", "HARD"] as const).map((d) => (
          <span key={d} className="flex items-center gap-1.5">
            <span className="w-2 h-2 rounded-full" style={{ backgroundColor: sysColor(d === "EASY" ? "green" : d === "MEDIUM" ? "orange" : "red") }} />
            {d[0] + d.slice(1).toLowerCase()} <span className="font-semibold text-foreground tabular-nums">{solved[d]}</span>
          </span>
        ))}
      </div>
    </div>
  );
}

function ProfileCard({ mono, color, title, subtitle, solved, facts }: {
  mono: string; color: string; title: string; subtitle: string; solved: SolvedCounts; facts: [string, string | number | null][];
}) {
  return (
    <Card className="p-4">
      <div className="flex items-center gap-2.5">
        <span className="w-8 h-8 rounded-lg flex items-center justify-center text-[10px] font-bold text-white" style={{ background: color }}>{mono}</span>
        <div className="min-w-0">
          <p className="text-sm font-semibold truncate">{title}</p>
          <p className="text-xs text-muted-foreground truncate">{subtitle}</p>
        </div>
        <p className="ml-auto text-[28px] leading-8 font-semibold tabular-nums">{solved.ALL}<span className="text-xs font-medium text-muted-foreground ml-1">solved</span></p>
      </div>
      <div className="mt-3"><SolvedBar solved={solved} /></div>
      <div className="flex gap-5 mt-3 pt-3 border-t border-border">
        {facts.filter(([, v]) => v !== null && v !== undefined).map(([k, v]) => (
          <div key={k}>
            <p className="text-[11px] text-muted-foreground">{k}</p>
            <p className="text-sm font-semibold tabular-nums">{typeof v === "number" ? v.toLocaleString() : v}</p>
          </div>
        ))}
      </div>
    </Card>
  );
}

/** LeetCode / GfG profile stats for linked accounts; renders nothing if none are linked. */
export default function ProfileStatsCards() {
  const [stats, setStats] = useState<ProfileStats | null>(null);
  useEffect(() => { getProfileStats().then(setStats).catch(() => {}); }, []);
  if (!stats || (!stats.leetcode && !stats.gfg)) return null;
  const lc = stats.leetcode;
  const gfg = stats.gfg;
  return (
    <section>
      <SectionHeader title="Coding Profiles" subtitle="From your linked accounts" />
      <div className="grid grid-cols-2 gap-3">
        {lc && (
          <ProfileCard mono="LC" color="var(--sys-orange)" title="LeetCode" subtitle={lc.username} solved={lc.solved}
            facts={[["Ranking", lc.ranking ? `#${lc.ranking.toLocaleString()}` : null], ["Streak", lc.streak != null ? plural(lc.streak, "day") : null], ["Active days", lc.totalActiveDays]]} />
        )}
        {gfg && (
          <ProfileCard mono="GfG" color="var(--sys-green)" title="GeeksforGeeks" subtitle={gfg.name || gfg.handle} solved={gfg.solved}
            facts={[["Score", gfg.score], ["Longest streak", gfg.longestStreak != null ? plural(gfg.longestStreak, "day") : null]]} />
        )}
      </div>
      {Object.values(stats.errors || {}).map((e) => <p key={e} className="text-xs text-[var(--sys-red)] mt-1.5">{e}</p>)}
    </section>
  );
}
