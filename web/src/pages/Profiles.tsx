import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { toast } from "sonner";
import { ArrowUpRight, History, Link2 } from "lucide-react";
import {
  getProfileStats, getProfiles, getSolvedHistory,
  type HistoryResponse, type ProfileLinks, type ProfileStats, type SolvedCounts,
} from "../lib/api";
import { difficultyColor, plural, sysColor, titleCase } from "../lib/format";
import { Badge, Button, Card, EmptyState, PageSkeleton, SearchField, SectionHeader, SegmentedControl, Spinner, Toolbar } from "../components/mac";
import { ProfileSheet, type Platform } from "../components/CodingProfiles";

const SITE = {
  leetcode: { name: "LeetCode", mono: "LC", color: "var(--sys-orange)", url: (u: string) => `https://leetcode.com/u/${u}/` },
  gfg: { name: "GeeksforGeeks", mono: "GfG", color: "var(--sys-green)", url: (u: string) => `https://www.geeksforgeeks.org/user/${u}/` },
} as const;

const DIFF = ["EASY", "MEDIUM", "HARD"] as const;


function shortDate(iso: string) {
  const d = new Date(iso.length === 10 ? `${iso}T00:00:00` : iso);
  const sameYear = d.getFullYear() === new Date().getFullYear();
  return d.toLocaleDateString(undefined, { month: "short", day: "numeric", ...(sameYear ? {} : { year: "numeric" }) });
}

function Mono({ p, size = 32 }: { p: Platform; size?: number }) {
  return (
    <span className="rounded-[9px] flex items-center justify-center font-bold text-white shrink-0"
      style={{ width: size, height: size, fontSize: size * 0.32, background: SITE[p].color }}>{SITE[p].mono}</span>
  );
}

/** Solved count with an easy / medium / hard breakdown bar. */
function SolvedBreakdown({ solved }: { solved: SolvedCounts }) {
  const total = Math.max(1, solved.EASY + solved.MEDIUM + solved.HARD);
  return (
    <div>
      <div className="flex h-2 rounded-full overflow-hidden gap-[2px] bg-muted">
        {DIFF.map((d) => solved[d] > 0 && (
          <span key={d} style={{ width: `${(solved[d] / total) * 100}%`, backgroundColor: sysColor(difficultyColor(d)) }} />
        ))}
      </div>
      <div className="grid grid-cols-3 mt-2.5">
        {DIFF.map((d) => (
          <div key={d}>
            <p className="text-[11px] text-muted-foreground flex items-center gap-1.5">
              <span className="w-2 h-2 rounded-full" style={{ backgroundColor: sysColor(difficultyColor(d)) }} />{titleCase(d)}
            </p>
            <p className="text-[17px] font-semibold tabular-nums">{solved[d].toLocaleString()}</p>
          </div>
        ))}
      </div>
    </div>
  );
}

function AccountCard({ p, links, stats, error, onManage }: {
  p: Platform; links: ProfileLinks; stats: ProfileStats | null; error?: string; onManage: () => void;
}) {
  const user = p === "leetcode" ? links.leetcode.username : links.gfg.handle;
  const lc = stats?.leetcode;
  const gfg = stats?.gfg;
  const data = p === "leetcode" ? lc : gfg;
  const avatar = data?.avatarUrl;

  if (!user) {
    return (
      <Card className="p-5 flex flex-col items-center justify-center text-center min-h-[232px]">
        <Mono p={p} size={44} />
        <p className="text-[15px] font-semibold mt-3">Connect {SITE[p].name}</p>
        <p className="text-xs text-muted-foreground mt-1 max-w-[260px]">
          {p === "leetcode"
            ? "See your stats, import what you've solved, and have problems you solve there marked done here."
            : "See your stats and score, import your solved problems, and auto-complete scheduled ones."}
        </p>
        <Button variant="primary" className="mt-4" icon={Link2} onClick={onManage}>Connect…</Button>
      </Card>
    );
  }

  const facts: [string, string][] = p === "leetcode" && lc
    ? [["Ranking", lc.ranking ? `#${lc.ranking.toLocaleString()}` : "—"], ["Streak", lc.streak != null ? plural(lc.streak, "day") : "—"], ["Active days", lc.totalActiveDays != null ? lc.totalActiveDays.toLocaleString() : "—"]]
    : p === "gfg" && gfg
      ? [["Coding score", gfg.score != null ? gfg.score.toLocaleString() : "—"], ["Longest streak", gfg.longestStreak != null ? plural(gfg.longestStreak, "day") : "—"]]
      : [];

  return (
    <Card className="p-5">
      <div className="flex items-center gap-3">
        {avatar ? <img src={avatar} alt="" className="w-11 h-11 rounded-full object-cover bg-muted" /> : <Mono p={p} size={44} />}
        <div className="min-w-0 flex-1">
          <p className="text-[15px] font-semibold truncate flex items-center gap-1.5"><Mono p={p} size={16} /> {SITE[p].name}</p>
          <a href={SITE[p].url(user)} target="_blank" rel="noreferrer" className="text-xs text-primary inline-flex items-center gap-0.5">
            {p === "gfg" && gfg?.name ? `${gfg.name} · ` : ""}{user} <ArrowUpRight className="w-3 h-3" />
          </a>
        </div>
        <Button size="sm" onClick={onManage}>Manage…</Button>
      </div>

      {error ? (
        <p className="text-xs text-[var(--sys-red)] mt-4">{error}</p>
      ) : !data ? (
        <div className="h-28 flex items-center justify-center"><Spinner /></div>
      ) : (
        <>
          <div className="flex items-baseline gap-1.5 mt-4">
            <span className="text-[32px] leading-9 font-semibold tabular-nums tracking-tight">{data.solved.ALL.toLocaleString()}</span>
            <span className="text-sm text-muted-foreground">problems solved</span>
          </div>
          <div className="mt-3"><SolvedBreakdown solved={data.solved} /></div>
          <div className="flex gap-6 mt-4 pt-3 border-t border-border">
            {facts.map(([k, v]) => (
              <div key={k}>
                <p className="text-[11px] text-muted-foreground">{k}</p>
                <p className="text-sm font-semibold tabular-nums">{v}</p>
              </div>
            ))}
          </div>
        </>
      )}
    </Card>
  );
}

export default function Profiles() {
  const navigate = useNavigate();
  const [links, setLinks] = useState<ProfileLinks | null>(null);
  const [stats, setStats] = useState<ProfileStats | null>(null);
  const [history, setHistory] = useState<HistoryResponse | null>(null);
  const [historyPlatform, setHistoryPlatform] = useState<"LEETCODE" | "GFG">("LEETCODE");
  const [historyLoading, setHistoryLoading] = useState(false);
  const [filter, setFilter] = useState("");
  const [managing, setManaging] = useState<Platform | null>(null);

  const load = useCallback(async () => {
    const l = await getProfiles();
    setLinks(l);
    if (!l.leetcode.username && l.gfg.handle) setHistoryPlatform("GFG");
    if (l.leetcode.username || l.gfg.handle) {
      getProfileStats().then(setStats).catch(() => {});
    }
  }, []);

  useEffect(() => { load().catch(() => toast.error("Couldn't load your profiles")); }, [load]);

  const historyLinked = !!links && (historyPlatform === "LEETCODE" ? links.leetcode.username : links.gfg.handle);
  useEffect(() => {
    if (!historyLinked) { setHistory(null); return; }
    let cancelled = false;
    setHistoryLoading(true);
    getSolvedHistory(historyPlatform)
      .then((h) => { if (!cancelled) setHistory(h); })
      .catch((e) => { if (!cancelled) { setHistory(null); toast.error((e as Error).message || "Couldn't load solved problems"); } })
      .finally(() => { if (!cancelled) setHistoryLoading(false); });
    return () => { cancelled = true; };
  }, [historyPlatform, historyLinked]);


  const visible = useMemo(() => (history?.problems ?? []).filter((p) => p.problem.title.toLowerCase().includes(filter.toLowerCase())), [history, filter]);

  if (!links) return <><Toolbar title="Coding Profiles" /><PageSkeleton /></>;
  const anyLinked = !!links.leetcode.username || !!links.gfg.handle;

  return (
    <div className="space-y-7">
      <Toolbar title="Coding Profiles" subtitle="LeetCode and GeeksforGeeks" />

      <div className="grid grid-cols-2 gap-4">
        <AccountCard p="leetcode" links={links} stats={stats} error={stats?.errors?.leetcode} onManage={() => setManaging("leetcode")} />
        <AccountCard p="gfg" links={links} stats={stats} error={stats?.errors?.gfg} onManage={() => setManaging("gfg")} />
      </div>

      {anyLinked && (
        <>
          {/* Solved history */}
          <section>
            <SectionHeader title="Solved Problems" subtitle={history ? `${plural(history.problems.length, "problem")} found${history.unmatched ? ` · ${history.unmatched} not in the AlgoRecall catalog` : ""}` : undefined}>
              <div className="flex items-center gap-2">
                <SegmentedControl value={historyPlatform} onChange={(v) => { setHistoryPlatform(v); setFilter(""); }}
                  options={[{ value: "LEETCODE", label: "LeetCode" }, { value: "GFG", label: "GeeksforGeeks" }]} />
              </div>
            </SectionHeader>
            {!historyLinked ? (
              <Card><EmptyState icon={History} title={`${historyPlatform === "LEETCODE" ? "LeetCode" : "GeeksforGeeks"} isn't connected`}
                message="Connect it above to see the problems you've solved there." /></Card>
            ) : historyLoading && !history ? (
              <Card><div className="h-40 flex items-center justify-center"><Spinner size={18} /></div></Card>
            ) : history && (
              <>
                {history.note && (
                  <p className="text-xs text-muted-foreground mb-2 px-0.5">LeetCode shares only your most recent accepted solutions publicly, so this list shows your latest solves.</p>
                )}
                <Card className="overflow-hidden">
                  <div className="p-2.5 border-b border-border">
                    <SearchField value={filter} onChange={setFilter} placeholder="Filter solved problems" />
                  </div>
                  {visible.length === 0 ? (
                    <EmptyState icon={History} title={filter ? "No Matches" : "No Solved Problems Found"} />
                  ) : (
                    <div className="divide-y divide-border max-h-[420px] overflow-auto">
                      {visible.map(({ problem, solvedAt, inPlan }) => (
                        <button key={problem.id} type="button" onClick={() => navigate(`/problems/${problem.id}`)} title="Open details and notes"
                          className="w-full text-left grid grid-cols-[minmax(0,1fr)_88px_76px_110px] items-center gap-3 px-4 py-2 hover:bg-black/[0.02] dark:hover:bg-white/[0.03]">
                          <p className="text-sm truncate">
                            {problem.problemNumber ? <span className="text-muted-foreground tabular-nums mr-1">{problem.problemNumber}.</span> : null}
                            {problem.title}
                          </p>
                          <span className="text-xs text-muted-foreground tabular-nums">{solvedAt ? shortDate(solvedAt) : "—"}</span>
                          <span><Badge color={difficultyColor(problem.difficulty)}>{titleCase(problem.difficulty)}</Badge></span>
                          <span className="flex justify-end">
                            {inPlan && <Badge color="blue">In a plan</Badge>}
                          </span>
                        </button>
                      ))}
                    </div>
                  )}
                </Card>
              </>
            )}
          </section>
        </>
      )}

      {!anyLinked && (
        <p className="text-xs text-muted-foreground text-center">AlgoRecall only reads your public profile. Nothing is posted or changed on LeetCode or GeeksforGeeks.</p>
      )}

      {managing && <ProfileSheet platform={managing} links={links} onClose={() => { setManaging(null); load(); }} onSaved={(l) => { setLinks(l); setStats(null); load(); }} />}
    </div>
  );
}
