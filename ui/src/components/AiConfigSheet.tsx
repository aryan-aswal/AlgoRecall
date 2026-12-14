import { useEffect, useState } from "react";
import { toast } from "sonner";
import { ArrowUpRight, Check, ChevronRight, CircleCheck, CircleX, Eye, EyeOff, Sparkles, Terminal } from "lucide-react";
import { getAiProviders, getClaudeCodeStatus, testAi, updateSettings, type AiProvider, type AiProviderId, type Settings } from "../lib/api";
import { cn } from "../lib/utils";
import { Button, Sheet, Spinner, TextField } from "./mac";

const PROVIDER_STYLE: Record<AiProviderId, { mono: string; gradient: string; tagline: string }> = {
  claude: { mono: "C", gradient: "linear-gradient(140deg, #E8A47C, #C8643B)", tagline: "Thoughtful planning" },
  openai: { mono: "O", gradient: "linear-gradient(140deg, #4BC79A, #10805F)", tagline: "GPT and compatible APIs" },
  gemini: { mono: "G", gradient: "linear-gradient(140deg, #7FA6FF, #7B5CF0)", tagline: "Free tier available" },
  "claude-code": { mono: ">_", gradient: "linear-gradient(140deg, #5A5A5F, #1D1D1F)", tagline: "Uses your Claude sign-in" },
};
const ORDER: AiProviderId[] = ["claude-code", "claude", "openai", "gemini"];

type TestState = { status: "idle" } | { status: "testing" } | { status: "ok"; model: string } | { status: "error"; message: string };

/** Pop-up for choosing an AI provider, entering its API key and model, and testing them. */
export default function AiConfigSheet({ settings, onClose, onSaved }: {
  settings: Settings; onClose: () => void; onSaved: (s: Settings) => void;
}) {
  const [providers, setProviders] = useState<AiProvider[] | null>(null);
  const [provider, setProvider] = useState<AiProviderId>(settings.aiProvider || "claude");
  const savedProvider = settings.aiProvider || null;
  const savedIsCli = savedProvider === "claude-code";
  const [key, setKey] = useState("");
  const [showKey, setShowKey] = useState(false);
  const [model, setModel] = useState(settings.aiModel || "");
  const [customModel, setCustomModel] = useState(false);
  const [baseUrl, setBaseUrl] = useState(settings.aiBaseUrl || "");
  const [advanced, setAdvanced] = useState(!!settings.aiBaseUrl);
  const [test, setTest] = useState<TestState>({ status: "idle" });
  const [saving, setSaving] = useState(false);

  const [cli, setCli] = useState<{ found: boolean; path: string | null; version: string | null; error: string | null } | null>(null);
  const [cliPath, setCliPath] = useState(settings.aiCliPath || "");

  useEffect(() => {
    getAiProviders().then(setProviders).catch(() => toast.error("Couldn't load AI providers"));
    getClaudeCodeStatus().then(setCli).catch(() => setCli({ found: false, path: null, version: null, error: null }));
  }, []);

  const info = providers?.find((p) => p.id === provider);
  const needsKey = info?.requiresKey !== false;
  // The saved key only applies while the saved provider is selected.
  const hasSavedKey = (!!settings.aiConfigured && provider === savedProvider) || provider === "claude-code";
  const effectiveModel = model.trim() || info?.defaultModel || "";
  const isKnownModel = !!info?.models.some((m) => m.id === effectiveModel);

  const pickProvider = (id: AiProviderId) => {
    if (id === provider) return;
    setProvider(id);
    setKey("");
    setModel(id === savedProvider ? settings.aiModel || "" : "");
    setCustomModel(false);
    setBaseUrl(id === savedProvider ? settings.aiBaseUrl || "" : "");
    setTest({ status: "idle" });
  };

  const config = () => ({
    provider,
    model: effectiveModel,
    baseUrl: baseUrl.trim() || undefined,
    ...(provider === "claude-code" && cliPath.trim() ? { cliPath: cliPath.trim() } : {}),
    ...(key.trim() ? { apiKey: key.trim() } : {}),
  });

  const runTest = async () => {
    setTest({ status: "testing" });
    try {
      const r = await testAi(config());
      setTest({ status: "ok", model: r.model });
    } catch (e) {
      setTest({ status: "error", message: (e as Error).message || "The provider didn't respond" });
    }
  };

  const save = async () => {
    if (!hasSavedKey && !key.trim()) { toast.error(`Paste your ${info?.name ?? ""} API key`); return; }
    setSaving(true);
    try {
      const updated = await updateSettings({
        aiProvider: provider,
        aiModel: effectiveModel,
        aiBaseUrl: provider === "claude-code" ? "" : baseUrl.trim(),
        ...(provider === "claude-code" ? { aiCliPath: cliPath.trim() } : {}),
        ...(key.trim() ? { aiApiKey: key.trim() } : {}),
      });
      onSaved(updated);
      toast.success(`AI will use ${info?.name ?? provider}`);
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't save AI settings");
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    setSaving(true);
    try {
      // Claude Code has no key, so turning it off means clearing the provider choice.
      onSaved(await updateSettings(savedIsCli ? { aiProvider: "", aiApiKey: "" } : { aiApiKey: "" }));
      toast.success(savedIsCli ? "AI turned off" : "API key removed");
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't save AI settings");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Sheet
      title={<span className="flex items-center gap-2"><Sparkles className="w-4 h-4 text-[var(--sys-purple)]" /> AI Provider</span>}
      onClose={onClose}
      width={560}
      footer={
        <>
          {settings.aiConfigured && <Button variant="toolbar" className="mr-auto text-[var(--sys-red)]" onClick={remove} disabled={saving}>{savedIsCli ? "Turn Off AI" : "Remove Key"}</Button>}
          <Button onClick={runTest} disabled={test.status === "testing" || (!hasSavedKey && !key.trim())}>
            {test.status === "testing" ? <><Spinner size={13} /> Testing…</> : "Test"}
          </Button>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" onClick={save} disabled={saving || (!hasSavedKey && !key.trim())} className="min-w-[64px]">
            {saving ? <Spinner size={13} className="text-primary-foreground" /> : "Save"}
          </Button>
        </>
      }
    >
      {!providers ? (
        <div className="h-60 flex items-center justify-center"><Spinner size={20} /></div>
      ) : (
        <div className="space-y-5">
          <p className="text-sm text-muted-foreground">
            Choose the AI that writes your study plans and problem notes. Your key is stored only on this Mac and sent only to the provider you pick.
          </p>

          {/* Provider cards */}
          <div className="grid grid-cols-2 gap-2">
            {ORDER.map((id) => {
              const p = providers.find((x) => x.id === id);
              if (!p) return null;
              const style = PROVIDER_STYLE[id];
              const active = provider === id;
              return (
                <button key={id} onClick={() => pickProvider(id)} aria-pressed={active}
                  className={cn(
                    "relative text-left rounded-xl p-3 pr-7 border bg-card transition-all flex items-center gap-3 min-w-0",
                    active ? "border-primary ring-[3px] ring-ring" : "border-black/[0.08] dark:border-white/[0.08] hover:border-black/20 dark:hover:border-white/20",
                  )}>
                  {savedProvider === id && settings.aiConfigured && (
                    <span className="absolute top-2 right-2 w-4 h-4 rounded-full bg-[var(--sys-green)] text-white flex items-center justify-center">
                      <Check className="w-2.5 h-2.5" strokeWidth={3.5} />
                    </span>
                  )}
                  <span className="w-8 h-8 shrink-0 rounded-[9px] flex items-center justify-center text-white text-[13px] font-bold font-mono shadow-[inset_0_0.5px_0_rgba(255,255,255,0.3)]"
                    style={{ background: style.gradient }}>
                    {style.mono}
                  </span>
                  <span className="min-w-0">
                    <span className="block text-sm font-semibold truncate">{p.name}</span>
                    <span className="block text-[11px] text-muted-foreground truncate">{style.tagline}</span>
                  </span>
                </button>
              );
            })}
          </div>

          {info && (
            <>
              {!needsKey && (
                <div className="rounded-xl border border-black/[0.08] dark:border-white/[0.08] bg-card p-3 flex items-start gap-3">
                  <Terminal className="w-5 h-5 text-muted-foreground mt-0.5" />
                  <div className="flex-1 min-w-0 text-sm">
                    {cli === null ? <span className="flex items-center gap-2 text-muted-foreground"><Spinner size={12} /> Looking for Claude Code…</span>
                      : cli.found ? (
                        <>
                          <p className="font-medium flex items-center gap-1.5"><CircleCheck className="w-4 h-4 text-[var(--sys-green)]" /> Claude Code {cli.version} found</p>
                          <p className="text-xs text-muted-foreground font-mono truncate">{cli.path}</p>
                          <p className="text-xs text-muted-foreground mt-1">Plans are generated with your Claude Code sign-in. No API key is needed, and usage counts toward your Claude plan.</p>
                        </>
                      ) : (
                        <>
                          <p className="font-medium flex items-center gap-1.5"><CircleX className="w-4 h-4 text-[var(--sys-red)]" /> Claude Code wasn't found on this Mac</p>
                          <p className="text-xs text-muted-foreground mt-1">Install it from <a className="text-primary" href="https://docs.claude.com/en/docs/claude-code/overview" target="_blank" rel="noreferrer">docs.claude.com</a>, run <code className="font-mono">claude</code> once in Terminal to sign in, or enter its path under Advanced.</p>
                        </>
                      )}
                  </div>
                </div>
              )}

              {/* API key */}
              {needsKey && <div>
                <div className="flex items-baseline justify-between mb-1.5">
                  <label htmlFor="ai-key" className="text-sm font-medium">API key</label>
                  <a href={info.keyUrl} target="_blank" rel="noreferrer" className="text-xs text-primary inline-flex items-center gap-0.5">
                    Get a {info.name} key <ArrowUpRight className="w-3 h-3" />
                  </a>
                </div>
                <div className="relative">
                  <TextField id="ai-key" type={showKey ? "text" : "password"} value={key} autoComplete="off" spellCheck={false}
                    onChange={(e) => { setKey(e.target.value); setTest({ status: "idle" }); }}
                    placeholder={hasSavedKey ? `Saved key ${settings.aiKeyHint ?? ""} — paste a new one to replace it` : `Paste your key${info.keyPrefix ? ` (starts with ${info.keyPrefix})` : ""}`}
                    className="h-8 pr-9 font-mono text-[12px]" />
                  <button type="button" onClick={() => setShowKey(!showKey)} aria-label={showKey ? "Hide key" : "Show key"}
                    className="absolute right-1.5 top-1/2 -translate-y-1/2 w-6 h-6 rounded flex items-center justify-center text-muted-foreground hover:text-foreground">
                    {showKey ? <EyeOff className="w-3.5 h-3.5" /> : <Eye className="w-3.5 h-3.5" />}
                  </button>
                </div>
                {key.trim() && info.keyPrefix && !key.trim().startsWith(info.keyPrefix) && provider !== "openai" && (
                  <p className="text-xs text-[var(--sys-orange)] mt-1">{info.name} keys usually start with “{info.keyPrefix}”.</p>
                )}
              </div>}

              {/* Model */}
              <div>
                <p className="text-sm font-medium mb-1.5">Model</p>
                <div className="rounded-xl border border-black/[0.08] dark:border-white/[0.08] bg-card divide-y divide-border overflow-hidden">
                  {info.models.map((m) => {
                    const selected = !customModel && effectiveModel === m.id;
                    return (
                      <button key={m.id} onClick={() => { setModel(m.id); setCustomModel(false); setTest({ status: "idle" }); }}
                        className={cn("w-full flex items-center gap-3 px-3 py-2 text-left", selected && "bg-accent")}>
                        <span className={cn("w-4 h-4 rounded-full border flex items-center justify-center shrink-0",
                          selected ? "border-primary bg-primary" : "border-black/25 dark:border-white/25")}>
                          {selected && <span className="w-1.5 h-1.5 rounded-full bg-white" />}
                        </span>
                        <span className="flex-1 min-w-0">
                          <span className="text-sm font-medium">{m.label}</span>
                          {m.id === info.defaultModel && <span className="ml-1.5 text-[10px] font-semibold uppercase tracking-wide text-primary">Default</span>}
                          {m.description && <span className="block text-xs text-muted-foreground">{m.description}</span>}
                        </span>
                        <code className="text-[11px] text-muted-foreground font-mono truncate max-w-[40%] shrink-0" title={m.id}>{m.id}</code>
                      </button>
                    );
                  })}
                  <div className={cn("flex items-center gap-3 px-3 py-2", (customModel || (!isKnownModel && model.trim())) && "bg-accent")}>
                    <button onClick={() => setCustomModel(true)} className="flex items-center gap-3 shrink-0">
                      <span className={cn("w-4 h-4 rounded-full border flex items-center justify-center",
                        customModel || (!isKnownModel && model.trim()) ? "border-primary bg-primary" : "border-black/25 dark:border-white/25")}>
                        {(customModel || (!isKnownModel && model.trim())) && <span className="w-1.5 h-1.5 rounded-full bg-white" />}
                      </span>
                      <span className="text-sm font-medium">Other</span>
                    </button>
                    <TextField value={customModel || !isKnownModel ? model : ""} placeholder="Model ID"
                      onFocus={() => setCustomModel(true)} onChange={(e) => { setModel(e.target.value); setCustomModel(true); setTest({ status: "idle" }); }}
                      className="flex-1 font-mono text-[12px]" />
                  </div>
                </div>
              </div>

              {/* Advanced */}
              <div>
                <button onClick={() => setAdvanced(!advanced)} className="flex items-center gap-1 text-xs font-medium text-muted-foreground hover:text-foreground">
                  <ChevronRight className={cn("w-3.5 h-3.5 transition-transform", advanced && "rotate-90")} /> Advanced
                </button>
                {advanced && provider === "claude-code" && (
                  <div className="mt-2 pl-4">
                    <label htmlFor="ai-cli" className="text-xs text-muted-foreground">Path to the claude command</label>
                    <TextField id="ai-cli" value={cliPath} onChange={(e) => { setCliPath(e.target.value); setTest({ status: "idle" }); }}
                      placeholder={cli?.path || "/opt/homebrew/bin/claude"} className="mt-1 font-mono text-[12px]" />
                  </div>
                )}
                {advanced && provider !== "claude-code" && (
                  <div className="mt-2 pl-4">
                    <label htmlFor="ai-base" className="text-xs text-muted-foreground">Base URL</label>
                    <TextField id="ai-base" value={baseUrl} onChange={(e) => { setBaseUrl(e.target.value); setTest({ status: "idle" }); }}
                      placeholder={info.defaultBaseUrl ?? ""} className="mt-1 font-mono text-[12px]" />
                    {info.note && <p className="text-[11px] text-muted-foreground mt-1">{info.note}</p>}
                  </div>
                )}
              </div>

              {test.status === "ok" && (
                <p className="flex items-center gap-1.5 text-sm text-[var(--sys-green)]"><CircleCheck className="w-4 h-4" /> Connected — {test.model} is ready.</p>
              )}
              {test.status === "error" && (
                <p className="flex items-start gap-1.5 text-sm text-[var(--sys-red)]"><CircleX className="w-4 h-4 shrink-0 mt-px" /> {test.message}</p>
              )}
            </>
          )}
        </div>
      )}
    </Sheet>
  );
}
