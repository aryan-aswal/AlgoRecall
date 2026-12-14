import { useState, useEffect, useCallback, useRef } from "react";
import {
  getCalendarCredentials, getCalendarStatus, getSettings, startCalendarOAuth, updateSettings, disconnectCalendar,
  type CalendarCredentials, type Settings as SettingsData,
} from "../lib/api";
import { useAuth } from "../lib/auth-context";
import { useTheme, type ThemeMode } from "../lib/use-theme";
import { desktop, isDesktop } from "../lib/desktop";
import { toast } from "sonner";
import { Bell, BellRing, CalendarDays, KeyRound, RefreshCw, Timer, Repeat, LogOut, HardDrive, Sparkles } from "lucide-react";
import { cn } from "../lib/utils";
import { Avatar, Button, Group, PageSpinner, Row, Spinner, Switch, Toolbar } from "../components/mac";
import AiConfigSheet from "../components/AiConfigSheet";
import CodingProfiles from "../components/CodingProfiles";
import GoogleCalendarSetup from "../components/GoogleCalendarSetup";
import { ProfileSheet } from "../components/ProfileSheet";
import { displayNameOf } from "../lib/format";


export default function Settings() {
  const { user, logout } = useAuth();
  const { mode, setMode } = useTheme();
  const [settings, setSettings] = useState<SettingsData | null>(null);
  const [editingProfile, setEditingProfile] = useState(false);
  const [loading, setLoading] = useState(true);
  const [saving, setSaving] = useState<Set<string>>(new Set());
  const mark = (field: string, on: boolean) => setSaving((prev) => {
    const next = new Set(prev);
    if (on) next.add(field); else next.delete(field);
    return next;
  });

  const [gcreds, setGcreds] = useState<CalendarCredentials | null>(null);
  const [settingUpCalendar, setSettingUpCalendar] = useState(false);
  useEffect(() => { getCalendarCredentials().then(setGcreds).catch(() => {}); }, []);

  useEffect(() => {
    getSettings()
      .then(setSettings)
      .catch(() => toast.error("Failed to load settings"))
      .finally(() => setLoading(false));
  }, []);

  // Applies only the changed field, so overlapping saves can't overwrite each other.
  const update = useCallback(async <K extends keyof SettingsData>(field: K, value: SettingsData[K]) => {
    mark(field, true);
    try {
      const updated = await updateSettings({ [field]: value });
      setSettings((prev) => (prev ? { ...prev, [field]: updated[field] } : updated));
      return true;
    } catch {
      toast.error("Couldn't save that setting");
      return false;
    } finally {
      mark(field, false);
    }
  }, []);

  /* ---- Google Calendar: sign in through the default browser, then poll until connected ---- */
  const pollTimer = useRef<number | null>(null);
  const stopPolling = () => { if (pollTimer.current) window.clearTimeout(pollTimer.current); pollTimer.current = null; };
  useEffect(() => stopPolling, []);

  const handleConnect = async () => {
    mark("gcal", true);
    try {
      const { url } = await startCalendarOAuth();
      window.open(url, "_blank"); // the desktop app opens this in the default browser
      toast("Finish signing in to Google in your browser");
      const started = Date.now();
      const poll = async () => {
        try {
          const status = await getCalendarStatus();
          if (status.connected) {
            setSettings(await getSettings());
            toast.success("Google Calendar connected");
            mark("gcal", false);
            return;
          }
        } catch { /* keep waiting */ }
        if (Date.now() - started > 5 * 60_000) {
          toast.error("Didn't hear back from Google. Try connecting again.");
          mark("gcal", false);
          return;
        }
        pollTimer.current = window.setTimeout(poll, 2000);
      };
      poll();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't start Google sign-in");
      mark("gcal", false);
    }
  };

  const cancelConnect = () => { stopPolling(); mark("gcal", false); };

  const handleDisconnect = async () => {
    mark("gcal", true);
    try {
      await disconnectCalendar();
      const s = await getSettings();
      setSettings(s);
      toast.success("Google Calendar disconnected");
    } catch { toast.error("Failed to disconnect"); }
    mark("gcal", false);
  };

  if (loading) return <><Toolbar title="Settings" /><PageSpinner /></>;
  if (!settings || !user) return <Toolbar title="Settings" />;

  const name = displayNameOf(user);
  const memberSince = new Date(user.createdAt).toLocaleDateString(undefined, { month: "long", year: "numeric" });

  return (
    <div className="max-w-[620px] mx-auto space-y-6">
      <Toolbar title="Settings" />

      {/* Profile */}
      <Group>
        <div className="flex items-center gap-3.5 p-4">
          <Avatar name={name} color={user.avatarColor} size={56} />
          <div className="flex-1 min-w-0">
            <p className="text-[15px] font-semibold truncate">{name}</p>
            <p className="text-sm text-muted-foreground truncate selectable">{user.email}</p>
            <p className="text-xs text-muted-foreground mt-0.5">
              {user.phoneNumber ? `${user.phoneNumber} · ` : ""}Member since {memberSince}
            </p>
          </div>
          <Button onClick={() => setEditingProfile(true)}>Edit Profile…</Button>
        </div>
      </Group>

      {/* Appearance */}
      <Group title="Appearance">
        <div className="flex justify-center gap-6 px-4 py-4">
          {(["system", "light", "dark"] as ThemeMode[]).map((m) => (
            <button key={m} onClick={() => setMode(m)} className="flex flex-col items-center gap-1.5" aria-pressed={mode === m}>
              <AppearancePreview mode={m} selected={mode === m} />
              <span className={cn("text-xs", mode === m ? "font-semibold" : "text-muted-foreground")}>
                {m === "system" ? "Auto" : m === "light" ? "Light" : "Dark"}
              </span>
            </button>
          ))}
        </div>
      </Group>

      {/* Reminders */}
      <Group title="Notifications" footer={isDesktop ? "Shown while AlgoRecall is open or in the Dock. If nothing appears, allow AlgoRecall in System Settings → Notifications." : undefined}>
        <Row icon={Bell} iconColor="red" label="Study reminders" description="A Mac notification 30 minutes before each study session">
          <Switch checked={settings.pushNotifications} disabled={saving.has("pushNotifications")}
            onChange={(v) => update("pushNotifications", v)} />
        </Row>
        {isDesktop && desktop?.testNotification && settings.pushNotifications && (
          <Row icon={BellRing} iconColor="orange" label="Check notifications"
            description="Sends a sample now, so you can allow AlgoRecall when macOS asks">
            <Button onClick={async () => {
              const ok = await desktop!.testNotification!();
              if (ok) toast.success("Sent. If it didn't appear, allow AlgoRecall in System Settings → Notifications.");
              else toast.error("This Mac doesn't allow notifications from AlgoRecall");
            }}>Send Test Notification</Button>
          </Row>
        )}
      </Group>

      {/* Calendar */}
      <Group title="Google Calendar" footer="Adds your study sessions to Google Calendar, with Google's own reminders on each event.">
        {gcreds && !gcreds.configured ? (
          <Row icon={CalendarDays} iconColor="red" label="Google Calendar" description="Add your Google OAuth client to connect">
            <Button onClick={() => setSettingUpCalendar(true)}>Set Up…</Button>
          </Row>
        ) : (
          <Row icon={CalendarDays} iconColor="red" label="Google Calendar"
            description={settings.googleCalendarConnected ? "Connected" : saving.has("gcal") ? "Waiting for you to sign in in your browser…" : "Not connected"}>
            {saving.has("gcal") && <Spinner size={14} />}
            {settings.googleCalendarConnected ? (
              <Button onClick={handleDisconnect} disabled={saving.has("gcal")}>Disconnect</Button>
            ) : saving.has("gcal") ? (
              <Button onClick={cancelConnect}>Cancel</Button>
            ) : (
              <Button onClick={handleConnect} disabled={!gcreds}>Connect…</Button>
            )}
          </Row>
        )}
        {gcreds?.clientId && (
          <Row icon={KeyRound} iconColor="gray" label="OAuth client" description={gcreds.clientId.replace(/\.apps\.googleusercontent\.com$/, "…")}>
            <Button onClick={() => setSettingUpCalendar(true)}>Change…</Button>
          </Row>
        )}
        <Row icon={RefreshCw} iconColor="indigo" label="Sync revisions automatically"
          description={settings.googleCalendarConnected ? "Adds each study day to your calendar (checked every 5 minutes)" : "Connect Google Calendar first"}>
          <Switch checked={settings.calendarSync && settings.googleCalendarConnected} disabled={!settings.googleCalendarConnected || saving.has("calendarSync")}
            onChange={(v) => update("calendarSync", v)} />
        </Row>
      </Group>

      {/* Study Durations */}
      <Group title="Study Sessions" footer="How long each Google Calendar event lasts. A study day's event is blocked for its new problems plus its revisions, starting at the plan's reminder time.">
        <Row icon={Timer} iconColor="orange" label="New problem">
          <Slider value={settings.newProblemDuration} min={10} max={120} step={5}
            disabled={saving.has("newProblemDuration")} onChange={(v) => update("newProblemDuration", v)} />
        </Row>
        <Row icon={Repeat} iconColor="purple" label="Revision">
          <Slider value={settings.revisionDuration} min={5} max={60} step={5}
            disabled={saving.has("revisionDuration")} onChange={(v) => update("revisionDuration", v)} />
        </Row>
      </Group>

      <AiSettings settings={settings} onSaved={setSettings} />

      <CodingProfiles />


      {isDesktop ? (
        <Group>
          <Row icon={HardDrive} iconColor="gray" label="Stored on this Mac"
            description="Your profile and study data are saved locally and kept between launches." />
        </Group>
      ) : (
        <Group>
          <Row icon={LogOut} iconColor="gray" label="Sign out of AlgoRecall">
            <Button onClick={logout}>Sign Out</Button>
          </Row>
        </Group>
      )}

      {editingProfile && <ProfileSheet onClose={() => setEditingProfile(false)} />}
      {settingUpCalendar && gcreds && (
        <GoogleCalendarSetup creds={gcreds} onClose={() => setSettingUpCalendar(false)}
          onSaved={async (c, connect) => {
            setGcreds(c);
            setSettings(await getSettings());
            if (connect && c.configured) handleConnect();
          }} />
      )}
    </div>
  );
}

/* ---- Reusable pieces ---- */

function Slider({ value, min, max, step, disabled, onChange }: {
  value: number; min: number; max: number; step: number; disabled?: boolean; onChange: (v: number) => Promise<boolean>;
}) {
  const [local, setLocal] = useState(value);
  const [prevValue, setPrevValue] = useState(value);
  if (prevValue !== value) { setPrevValue(value); setLocal(value); }
  const commit = async () => {
    if (local !== value && !(await onChange(local))) setLocal(value); // revert if the save failed
  };

  return (
    <div className="flex items-center gap-3">
      <input
        type="range"
        min={min} max={max} step={step}
        value={local}
        onChange={(e) => setLocal(Number(e.target.value))}
        onPointerUp={commit}
        onKeyUp={commit}
        disabled={disabled}
        className="w-40 accent-[var(--primary)]"
      />
      <span className="w-14 text-right text-sm tabular-nums text-muted-foreground">{local} min</span>
    </div>
  );
}

function PreviewPane({ dark }: { dark: boolean }) {
  return (
    <div className={cn("flex-1 h-full flex", dark ? "bg-[#1E1E1E]" : "bg-[#F6F6F6]")}>
      <div className={cn("w-[30%] h-full p-1 space-y-1", dark ? "bg-[#2B2B2B]" : "bg-[#E3E3E3]")}>
        <div className="flex gap-[2px]">
          {["#FF5F57", "#FEBC2E", "#28C840"].map((c) => <span key={c} className="w-[4px] h-[4px] rounded-full" style={{ background: c }} />)}
        </div>
        <div className="h-[4px] rounded-sm bg-[var(--primary)] opacity-80" />
        <div className={cn("h-[4px] rounded-sm", dark ? "bg-white/15" : "bg-black/10")} />
      </div>
      <div className="flex-1 p-1.5 space-y-1">
        <div className={cn("h-[5px] w-3/4 rounded-sm", dark ? "bg-white/25" : "bg-black/15")} />
        <div className={cn("h-[14px] rounded-[3px]", dark ? "bg-[#2A2A2A]" : "bg-white")} />
        <div className={cn("h-[14px] rounded-[3px]", dark ? "bg-[#2A2A2A]" : "bg-white")} />
      </div>
    </div>
  );
}

/** Miniature window previews, as in macOS Appearance settings. */
function AppearancePreview({ mode, selected }: { mode: ThemeMode; selected: boolean }) {
  return (
    <div className={cn(
      "w-[88px] h-[58px] rounded-[7px] overflow-hidden flex shadow-[0_1px_3px_rgba(0,0,0,0.15),0_0_0_0.5px_rgba(0,0,0,0.15)]",
      selected && "ring-[3px] ring-primary ring-offset-2 ring-offset-card",
    )}>
      {mode === "system" ? (
        <div className="relative flex-1 flex">
          <PreviewPane dark={false} />
          <div className="absolute inset-0 flex" style={{ clipPath: "polygon(100% 0, 100% 100%, 0 100%)" }}><PreviewPane dark /></div>
        </div>
      ) : (
        <PreviewPane dark={mode === "dark"} />
      )}
    </div>
  );
}

/* ---- AI planning ---- */

const PROVIDER_NAMES: Record<string, string> = { claude: "Anthropic Claude", openai: "OpenAI", gemini: "Google Gemini", "claude-code": "Claude Code" };

function AiSettings({ settings, onSaved }: { settings: SettingsData; onSaved: (s: SettingsData) => void }) {
  const [open, setOpen] = useState(() => window.location.hash === "#ai");
  const ref = useRef<HTMLDivElement>(null);
  useEffect(() => {
    if (window.location.hash === "#ai") ref.current?.scrollIntoView({ behavior: "smooth", block: "center" });
  }, []);
  const provider = settings.aiProvider ? PROVIDER_NAMES[settings.aiProvider] : null;

  return (
    <div ref={ref} id="ai">
      <Group title="AI" footer="Writes study plans and problem notes, using Claude, OpenAI or Gemini with your own API key, or Claude Code with your Claude sign-in.">
        <Row icon={Sparkles} iconColor="purple"
          label={settings.aiConfigured ? provider : "Not set up"}
          description={settings.aiConfigured
            ? <span className="font-mono text-[11px]">{settings.aiModel}{settings.aiProvider === "claude-code" ? " · uses your Claude Code sign-in" : settings.aiKeyHint ? ` · key ${settings.aiKeyHint}` : ""}</span>
            : "Choose an AI provider"}>
          {settings.aiConfigured && <span className="text-xs text-[var(--sys-green)] flex items-center gap-1"><span className="w-1.5 h-1.5 rounded-full bg-[var(--sys-green)]" />Ready</span>}
          <Button onClick={() => setOpen(true)}>{settings.aiConfigured ? "Configure…" : "Set Up…"}</Button>
        </Row>
      </Group>
      {open && <AiConfigSheet settings={settings} onSaved={onSaved} onClose={() => { setOpen(false); if (window.location.hash) history.replaceState(null, "", window.location.pathname); }} />}
    </div>
  );
}
