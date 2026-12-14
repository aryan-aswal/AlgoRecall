import { useState } from "react";
import { toast } from "sonner";
import { Check } from "lucide-react";
import { updateProfile } from "../lib/api";
import { SYSTEM_COLORS, displayNameOf, sysColor } from "../lib/format";
import { useAuth } from "../lib/auth-context";
import { Avatar, Button, Sheet, Spinner, TextField } from "./mac";
import { cn } from "../lib/utils";

/** Sheet for editing the profile: avatar color, name, email and phone. */
export function ProfileSheet({ onClose, title = "Edit Profile" }: { onClose: () => void; title?: string }) {
  const { user, setUser } = useAuth();
  const [name, setName] = useState(user ? displayNameOf(user) : "");
  const [email, setEmail] = useState(user?.email ?? "");
  const [phone, setPhone] = useState(user?.phoneNumber ?? "");
  const [color, setColor] = useState(user?.avatarColor ?? "blue");
  const [saving, setSaving] = useState(false);

  if (!user) return null;

  const save = async () => {
    if (!name.trim()) { toast.error("Please enter a name"); return; }
    setSaving(true);
    try {
      const updated = await updateProfile({
        displayName: name.trim(),
        email: email.trim(),
        phoneNumber: phone.trim(),
        avatarColor: color,
      });
      setUser(updated);
      toast.success("Profile updated");
      onClose();
    } catch (e) {
      toast.error((e as Error).message || "Could not update profile");
    } finally {
      setSaving(false);
    }
  };

  return (
    <Sheet
      title={title}
      onClose={onClose}
      footer={
        <>
          <Button onClick={onClose}>Cancel</Button>
          <Button variant="primary" onClick={save} disabled={saving} className="min-w-[72px]">
            {saving ? <Spinner size={13} className="text-primary-foreground" /> : "Save"}
          </Button>
        </>
      }
    >
      <form onSubmit={(e) => { e.preventDefault(); save(); }} className="space-y-4">
        <div className="flex flex-col items-center gap-3">
          <Avatar name={name || "?"} color={color} size={72} />
          <div className="flex gap-2" role="radiogroup" aria-label="Avatar color">
            {SYSTEM_COLORS.map((c) => (
              <button
                key={c}
                type="button"
                role="radio"
                aria-checked={color === c}
                aria-label={c}
                onClick={() => setColor(c)}
                className={cn(
                  "w-5 h-5 rounded-full flex items-center justify-center ring-offset-2 ring-offset-background",
                  color === c && "ring-2 ring-foreground/25",
                )}
                style={{ backgroundColor: sysColor(c) }}
              >
                {color === c && <Check className="w-3 h-3 text-white" strokeWidth={3} />}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-[88px_1fr] items-center gap-x-3 gap-y-2.5">
          <label htmlFor="pf-name" className="text-sm text-right">Name</label>
          <TextField id="pf-name" value={name} onChange={(e) => setName(e.target.value)} maxLength={60} autoFocus />
          <label htmlFor="pf-email" className="text-sm text-right">Email</label>
          <TextField id="pf-email" type="email" value={email} onChange={(e) => setEmail(e.target.value)} maxLength={100} />
          <label htmlFor="pf-phone" className="text-sm text-right">Phone</label>
          <TextField id="pf-phone" value={phone} onChange={(e) => setPhone(e.target.value)} maxLength={20} placeholder="Optional" />
        </div>
        <button type="submit" hidden />
      </form>
    </Sheet>
  );
}

/** Shown once on the desktop app's first launch. */
export function WelcomeSheet() {
  const { user, dismissWelcome } = useAuth();
  const [editing, setEditing] = useState(false);
  if (!user) return null;

  if (editing) {
    return <ProfileSheet title="Personalize Your Profile" onClose={() => { setEditing(false); dismissWelcome(); }} />;
  }

  return (
    <Sheet onClose={dismissWelcome} width={380}>
      <div className="flex flex-col items-center text-center pt-3">
        <img src="/logo.svg" alt="" className="w-16 h-16 mb-3" />
        <h2 className="text-xl font-bold">Welcome to AlgoRecall</h2>
        <p className="text-sm text-muted-foreground mt-1.5">
          We've set up a profile for you. Everything stays on this Mac and is here every time you open the app.
        </p>
        <div className="flex items-center gap-2.5 mt-5 px-3 py-2 rounded-[10px] bg-card border border-border w-full">
          <Avatar name={displayNameOf(user)} color={user.avatarColor} size={36} />
          <div className="text-left min-w-0">
            <p className="text-sm font-semibold truncate">{displayNameOf(user)}</p>
            <p className="text-xs text-muted-foreground">Your profile</p>
          </div>
        </div>
        <div className="flex flex-col gap-2 w-full mt-5">
          <Button variant="primary" size="lg" onClick={dismissWelcome}>Get Started</Button>
          <Button variant="plain" onClick={() => setEditing(true)}>Personalize Profile…</Button>
        </div>
      </div>
    </Sheet>
  );
}
