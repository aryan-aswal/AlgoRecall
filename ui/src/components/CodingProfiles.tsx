import { useEffect, useState } from "react";
import { toast } from "sonner";
import { CircleCheck } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { getProfiles, updateProfiles, type ProfileLinks } from "../lib/api";
import { Button, Group, Row, Sheet, Spinner, TextField } from "./mac";

export type Platform = "leetcode" | "gfg";

const META: Record<Platform, { name: string; mono: string; color: string; profileUrl: (u: string) => string }> = {
  leetcode: { name: "LeetCode", mono: "LC", color: "var(--sys-orange)", profileUrl: (u) => `https://leetcode.com/u/${u}/` },
  gfg: { name: "GeeksforGeeks", mono: "GfG", color: "var(--sys-green)", profileUrl: (u) => `https://www.geeksforgeeks.org/user/${u}/` },
};

function Mono({ p }: { p: Platform }) {
  const m = META[p];
  return (
    <span className="w-5 h-5 rounded-[5px] flex items-center justify-center text-[8px] font-bold text-white shrink-0"
      style={{ background: m.color }}>{m.mono}</span>
  );
}


/** Settings section for linking LeetCode / GfG accounts used for auto-completion, history import and stats. */
export default function CodingProfiles() {
  const [links, setLinks] = useState<ProfileLinks | null>(null);
  const [editing, setEditing] = useState<Platform | null>(null);
  const navigate = useNavigate();

  useEffect(() => { getProfiles().then(setLinks).catch(() => {}); }, []);


  if (!links) return null;

  return (
    <>
      <Group title="Coding Profiles" footer={<>Shows your LeetCode and GeeksforGeeks stats and solved problems on the <button className="text-primary" onClick={() => navigate("/profiles")}>Coding Profiles</button> page.</>}>
        {(["leetcode", "gfg"] as Platform[]).map((p) => {
          const user = p === "leetcode" ? links.leetcode.username : links.gfg.handle;
          return (
            <Row key={p} label={META[p].name}
              description={user
                ? user
                : "Not connected"}>
              <Button onClick={() => setEditing(p)}>{user ? "Manage…" : "Connect…"}</Button>
            </Row>
          );
        }).map((row, i) => (
          <div key={i} className="flex items-center">
            <span className="pl-3"><Mono p={i === 0 ? "leetcode" : "gfg"} /></span>
            <div className="flex-1 min-w-0">{row}</div>
          </div>
        ))}
      </Group>
      {editing && <ProfileSheet platform={editing} links={links} onClose={() => setEditing(null)} onSaved={setLinks} />}
    </>
  );
}

export function ProfileSheet({ platform, links, onClose, onSaved }: {
  platform: Platform; links: ProfileLinks; onClose: () => void; onSaved: (l: ProfileLinks) => void;
}) {
  const current = platform === "leetcode" ? links.leetcode.username : links.gfg.handle;
  const [user, setUser] = useState(current || "");
  const [saving, setSaving] = useState(false);
  const m = META[platform];

  const save = async (patch: Parameters<typeof updateProfiles>[0], close = true) => {
    setSaving(true);
    try {
      const updated = await updateProfiles(patch);
      onSaved(updated);
      if (close) onClose();
      return updated;
    } catch (e) {
      toast.error((e as Error).message || "Couldn't save");
      return null;
    } finally {
      setSaving(false);
    }
  };

  const connect = async () => {
    if (!user.trim()) { toast.error(`Enter your ${m.name} username`); return; }
    const r = await save(platform === "leetcode" ? { leetcodeUsername: user.trim() } : { gfgHandle: user.trim() }, false);
    if (r) toast.success(`Connected ${m.name} as ${user.trim()}`);
  };

  const disconnect = async () => {
    const r = await save(platform === "leetcode" ? { leetcodeUsername: "" } : { gfgHandle: "" });
    if (r) toast.success(`Disconnected ${m.name}`);
  };


  const linked = !!current;

  return (
    <Sheet title={<span className="flex items-center gap-2"><Mono p={platform} /> {m.name}</span>} onClose={onClose} width={480}
      footer={
        <>
          {linked && <Button variant="toolbar" className="mr-auto text-[var(--sys-red)]" onClick={disconnect} disabled={saving}>Disconnect</Button>}
          <Button onClick={onClose}>Done</Button>
        </>
      }>
      <div className="space-y-5">
        <div>
          <label htmlFor="pf-user" className="text-sm font-medium">{platform === "leetcode" ? "Username" : "Handle"}</label>
          <div className="flex gap-2 mt-1.5">
            <TextField id="pf-user" value={user} onChange={(e) => setUser(e.target.value)} placeholder={platform === "leetcode" ? "e.g. lee215" : "e.g. your_handle"}
              onKeyDown={(e) => { if (e.key === "Enter") connect(); }} className="h-8 font-mono text-[12px]" autoFocus={!linked} />
            <Button variant={linked && user.trim() === current ? "default" : "primary"} onClick={connect} disabled={saving || !user.trim() || user.trim() === current}>
              {saving ? <Spinner size={12} /> : linked ? "Update" : "Connect"}
            </Button>
          </div>
          {linked && (
            <p className="text-xs text-[var(--sys-green)] mt-1.5 flex items-center gap-1">
              <CircleCheck className="w-3.5 h-3.5" /> Connected — <a className="text-primary" href={m.profileUrl(current!)} target="_blank" rel="noreferrer">view profile</a>
            </p>
          )}
          <p className="text-xs text-muted-foreground mt-1.5">
            {platform === "leetcode"
              ? "AlgoRecall reads your public LeetCode profile: solved counts, ranking, streak and your most recent accepted solutions. Nothing is changed on LeetCode."
              : "AlgoRecall reads your public GeeksforGeeks profile: solved counts, coding score and your solved problems. Nothing is changed on GeeksforGeeks."}
          </p>
        </div>

      </div>
    </Sheet>
  );
}
