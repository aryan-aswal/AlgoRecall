import { useState } from "react";
import { toast } from "sonner";
import { ArrowUpRight, Check, Copy } from "lucide-react";
import { clearCalendarCredentials, saveCalendarCredentials, type CalendarCredentials } from "../lib/api";
import { Button, Sheet, Spinner, TextField } from "./mac";

const LINKS = {
  api: "https://console.cloud.google.com/apis/library/calendar-json.googleapis.com",
  audience: "https://console.cloud.google.com/auth/audience",
  clients: "https://console.cloud.google.com/auth/clients/create",
};

function Ext({ href, children }: { href: string; children: React.ReactNode }) {
  return (
    <a href={href} target="_blank" rel="noopener noreferrer" draggable={false} className="text-primary inline-flex items-center gap-0.5 hover:underline">
      {children}<ArrowUpRight className="w-3 h-3" />
    </a>
  );
}

/**
 * Each user signs in with their own Google OAuth client (from their own Google Cloud project),
 * so nothing secret ships with the app.
 */
export default function GoogleCalendarSetup({ creds, onClose, onSaved }: {
  creds: CalendarCredentials; onClose: () => void; onSaved: (c: CalendarCredentials, connect: boolean) => void;
}) {
  const [clientId, setClientId] = useState(creds.clientId ?? "");
  const [secret, setSecret] = useState("");
  const [saving, setSaving] = useState(false);
  const [copied, setCopied] = useState(false);
  const hasOwn = !!creds.clientId;

  const copy = async () => {
    try { await navigator.clipboard.writeText(creds.redirectUri); setCopied(true); setTimeout(() => setCopied(false), 1500); }
    catch { toast.error("Couldn't copy. Select the address and copy it instead."); }
  };

  const save = async () => {
    setSaving(true);
    try {
      const c = await saveCalendarCredentials(clientId.trim(), secret.trim());
      onSaved(c, true);
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't save");
    } finally {
      setSaving(false);
    }
  };

  const remove = async () => {
    setSaving(true);
    try {
      onSaved(await clearCalendarCredentials(), false);
      toast.success("Removed your Google client");
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Couldn't remove it");
    } finally {
      setSaving(false);
    }
  };

  const canSave = clientId.trim().length > 0 && (secret.trim().length > 0 || hasOwn);

  return (
    <Sheet title="Set Up Google Calendar" width={560} onClose={() => !saving && onClose()}
      footer={
        <>
          {hasOwn && <Button variant="toolbar" className="mr-auto text-[var(--sys-red)]" onClick={remove} disabled={saving}>Remove</Button>}
          <Button onClick={onClose} disabled={saving}>Cancel</Button>
          <Button variant="primary" onClick={save} disabled={!canSave || saving} className="min-w-[124px]">
            {saving ? <Spinner size={12} className="text-primary-foreground" /> : "Save & Connect"}
          </Button>
        </>
      }>
      <div className="space-y-4">
        <p className="text-xs text-muted-foreground">
          AlgoRecall signs in to Google with your own OAuth client, so your calendar access stays in your own Google Cloud project.
          This takes about five minutes, once.
        </p>
        <ol className="space-y-3 text-[13px]">
          <Step n={1}>Create or pick a project, then <Ext href={LINKS.api}>enable the Google Calendar API</Ext>.</Step>
          <Step n={2}>
            On the <Ext href={LINKS.audience}>Audience</Ext> page, set up the consent screen as <b>External</b>, then add your
            Google account under <b>Test users</b>.
          </Step>
          <Step n={3}>
            <Ext href={LINKS.clients}>Create an OAuth client ID</Ext> of type <b>Web application</b>, and add this under
            <b> Authorized redirect URIs</b>:
            <div className="flex items-center gap-1.5 mt-1.5">
              <code className="flex-1 min-w-0 truncate font-mono text-[11.5px] bg-muted rounded-md px-2 py-1 selectable">{creds.redirectUri}</code>
              <Button size="sm" onClick={copy} icon={copied ? Check : Copy}>{copied ? "Copied" : "Copy"}</Button>
            </div>
          </Step>
          <Step n={4}>Paste the client ID and client secret Google shows you:</Step>
        </ol>
        <div className="space-y-2.5 pl-7">
          <div>
            <label htmlFor="g-id" className="text-xs font-medium">Client ID</label>
            <TextField id="g-id" value={clientId} onChange={(e) => setClientId(e.target.value)} autoFocus={!hasOwn}
              placeholder="1234567890-abc….apps.googleusercontent.com" className="mt-1 h-8 font-mono text-[12px]" spellCheck={false} />
          </div>
          <div>
            <label htmlFor="g-secret" className="text-xs font-medium">Client secret</label>
            <TextField id="g-secret" type="password" value={secret} onChange={(e) => setSecret(e.target.value)}
              onKeyDown={(e) => { if (e.key === "Enter" && canSave && !saving) save(); }}
              placeholder={hasOwn ? `Saved (${creds.secretHint ?? "hidden"}). Leave empty to keep it.` : "GOCSPX-…"}
              className="mt-1 h-8 font-mono text-[12px]" spellCheck={false} />
          </div>
          <p className="text-[11px] text-tertiary-foreground">Stored only on this Mac. Changing the client disconnects Google Calendar until you sign in again.</p>
        </div>
      </div>
    </Sheet>
  );
}

function Step({ n, children }: { n: number; children: React.ReactNode }) {
  return (
    <li className="flex gap-2.5">
      <span className="w-[18px] h-[18px] rounded-full bg-primary text-primary-foreground text-[11px] font-semibold flex items-center justify-center shrink-0 mt-px">{n}</span>
      <div className="min-w-0 flex-1">{children}</div>
    </li>
  );
}
