// macOS-style UI primitives shared by every page.
import React, { useContext, useEffect, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { ChevronsUpDown, CircleAlert, Ellipsis, Info, Search, X, type LucideIcon } from "lucide-react";
import { cn } from "../lib/utils";
import { ToolbarSlotContext } from "../lib/toolbar-slot";
import { sysColor, initials, type SystemColor } from "../lib/format";

/* ─── Toolbar slot ─── */

/** Renders a page's title and toolbar items into the window toolbar. */
export function Toolbar({ title, subtitle, leading, children }: {
  title: string; subtitle?: string; leading?: React.ReactNode; children?: React.ReactNode;
}) {
  const slot = useContext(ToolbarSlotContext);
  useEffect(() => { document.title = `${title} – AlgoRecall`; }, [title]);
  if (!slot) return null;
  return createPortal(
    <div className="toolbar flex items-center gap-3 w-full min-w-0">
      {leading && <div className="no-drag flex items-center shrink-0">{leading}</div>}
      <div className="min-w-0 flex-1">
        <h1 className="text-[15px] leading-5 font-semibold truncate">{title}</h1>
        {subtitle && <p className="text-xs text-muted-foreground truncate">{subtitle}</p>}
      </div>
      <div className="toolbar-items no-drag ml-auto flex items-center gap-2 shrink-0">{children}</div>
    </div>,
    slot,
  );
}

/* ─── Activity indicator ─── */

export function Spinner({ size = 16, className }: { size?: number; className?: string }) {
  return (
    <span className={cn("mac-spinner text-muted-foreground", className)} style={{ width: size, height: size }} aria-label="Loading">
      {Array.from({ length: 8 }).map((_, i) => (
        <i key={i} style={{ transform: `rotate(${i * 45}deg)`, animationDelay: `${(i - 8) * 0.1}s` }} />
      ))}
    </span>
  );
}

export function PageSpinner() {
  return (
    <div className="flex items-center justify-center h-64">
      <Spinner size={22} />
    </div>
  );
}

/* ─── Buttons ─── */

type ButtonVariant = "default" | "primary" | "destructive" | "plain" | "toolbar";

export function Button({
  variant = "default", size = "md", icon: Icon, className, children, ...props
}: React.ButtonHTMLAttributes<HTMLButtonElement> & {
  variant?: ButtonVariant; size?: "sm" | "md" | "lg"; icon?: LucideIcon;
}) {
  return (
    <button
      // Toolbar buttons drop their label when the window is narrow, so keep it as the tooltip and accessible name.
      title={props.title ?? (Icon && typeof children === "string" ? children : undefined)}
      aria-label={props["aria-label"] ?? (Icon && typeof children === "string" ? children : undefined)}
      {...props}
      className={cn(
        "inline-flex items-center justify-center gap-1.5 font-medium whitespace-nowrap select-none transition-[filter,background-color] disabled:opacity-40 disabled:pointer-events-none",
        size === "sm" && "h-[22px] px-2 text-xs rounded-[5px]",
        size === "md" && "h-7 px-3 text-sm rounded-md",
        size === "lg" && "h-8 px-4 text-sm rounded-[7px]",
        variant === "default" && "bg-control text-foreground border border-black/10 dark:border-white/10 shadow-[0_0.5px_1.5px_rgba(0,0,0,0.12)] active:brightness-90",
        variant === "primary" && "bg-primary text-primary-foreground shadow-[0_0.5px_1.5px_rgba(0,0,0,0.2),inset_0_0.5px_0_rgba(255,255,255,0.25)] active:brightness-90",
        variant === "destructive" && "bg-destructive text-destructive-foreground shadow-[0_0.5px_1.5px_rgba(0,0,0,0.2)] active:brightness-90",
        variant === "plain" && "text-primary hover:bg-muted active:bg-selection",
        variant === "toolbar" && "text-muted-foreground hover:bg-muted hover:text-foreground active:bg-selection px-2",
        className,
      )}
    >
      {Icon && <Icon className={size === "sm" ? "w-3 h-3 shrink-0" : "w-[15px] h-[15px] shrink-0"} strokeWidth={2} />}
      {Icon && children ? <span className="btn-label">{children}</span> : children}
    </button>
  );
}

/* ─── Segmented control ─── */

export function SegmentedControl<T extends string>({ options, value, onChange, className }: {
  options: { value: T; label: React.ReactNode; icon?: LucideIcon }[];
  value: T; onChange: (v: T) => void; className?: string;
}) {
  return (
    <div className={cn("inline-flex h-7 p-[2px] rounded-[7px] bg-black/[0.06] dark:bg-white/[0.08]", className)} role="tablist">
      {options.map((o) => {
        const active = o.value === value;
        return (
          <button
            key={o.value}
            role="tab"
            aria-selected={active}
            onClick={() => onChange(o.value)}
            className={cn(
              "flex-1 inline-flex items-center justify-center gap-1.5 px-3 rounded-[5px] text-sm whitespace-nowrap transition-colors",
              active
                ? "bg-control text-foreground font-medium shadow-[0_0.5px_2px_rgba(0,0,0,0.15)] dark:bg-white/20"
                : "text-foreground/75 hover:text-foreground",
            )}
          >
            {o.icon && <o.icon className="w-3.5 h-3.5" />}
            {o.label}
          </button>
        );
      })}
    </div>
  );
}

/* ─── Switch ─── */

export function Switch({ checked, onChange, disabled, label }: {
  checked: boolean; onChange: (v: boolean) => void; disabled?: boolean; label?: string;
}) {
  return (
    <button
      role="switch"
      aria-checked={checked}
      aria-label={label}
      disabled={disabled}
      onClick={() => onChange(!checked)}
      className={cn(
        "relative w-[38px] h-[22px] rounded-full shrink-0 transition-colors duration-200 disabled:opacity-50",
        checked ? "bg-primary" : "bg-black/[0.12] dark:bg-white/[0.16]",
      )}
    >
      <span className={cn(
        "absolute top-[2px] left-[2px] w-[18px] h-[18px] rounded-full bg-white shadow-[0_1px_2px_rgba(0,0,0,0.25),0_0_0_0.5px_rgba(0,0,0,0.05)] transition-transform duration-200",
        checked && "translate-x-4",
      )} />
    </button>
  );
}

/* ─── Text input ─── */

const fieldClass =
  "w-full bg-field text-foreground text-sm rounded-md border border-input shadow-[inset_0_0.5px_1px_rgba(0,0,0,0.06)] placeholder:text-tertiary-foreground outline-none focus:border-primary focus:ring-[3px] focus:ring-ring transition-shadow";

export const TextField = React.forwardRef<HTMLInputElement, React.InputHTMLAttributes<HTMLInputElement>>(
  ({ className, ...props }, ref) => <input ref={ref} {...props} className={cn(fieldClass, "h-7 px-2", className)} />,
);

export function TextArea({ className, ...props }: React.TextareaHTMLAttributes<HTMLTextAreaElement>) {
  return <textarea {...props} className={cn(fieldClass, "px-2 py-1.5 resize-none", className)} />;
}

export function SearchField({ value, onChange, placeholder = "Search", className }: {
  value: string; onChange: (v: string) => void; placeholder?: string; className?: string;
}) {
  return (
    <div className={cn("relative", className)}>
      <Search className="absolute left-2 top-1/2 -translate-y-1/2 w-3.5 h-3.5 text-muted-foreground pointer-events-none" />
      <input
        value={value}
        onChange={(e) => onChange(e.target.value)}
        placeholder={placeholder}
        className="w-full h-7 pl-7 pr-7 text-sm rounded-[7px] bg-black/[0.05] dark:bg-white/[0.08] placeholder:text-muted-foreground outline-none focus:ring-[3px] focus:ring-ring"
      />
      {value && (
        <button onClick={() => onChange("")} aria-label="Clear search"
          className="absolute right-1.5 top-1/2 -translate-y-1/2 w-4 h-4 rounded-full bg-muted-foreground/60 text-background flex items-center justify-center">
          <X className="w-2.5 h-2.5" strokeWidth={3} />
        </button>
      )}
    </div>
  );
}

/** A native <select> styled as a macOS pop-up button. */
export function PopUpButton({ className, children, ...props }: React.SelectHTMLAttributes<HTMLSelectElement>) {
  return (
    <div className={cn("relative inline-flex", className)}>
      <select
        {...props}
        className="appearance-none w-full h-7 pl-2.5 pr-7 text-sm rounded-md bg-control text-foreground border border-black/10 dark:border-white/10 shadow-[0_0.5px_1.5px_rgba(0,0,0,0.12)] outline-none focus-visible:ring-[3px] focus-visible:ring-ring truncate"
      >
        {children}
      </select>
      <span className="absolute right-[3px] top-1/2 -translate-y-1/2 w-4 h-4 rounded-[4px] bg-primary text-primary-foreground flex items-center justify-center pointer-events-none">
        <ChevronsUpDown className="w-3 h-3" strokeWidth={2.5} />
      </span>
    </div>
  );
}

/* ─── Grouped list (System Settings style) ─── */

export function Group({ title, footer, children, className }: {
  title?: React.ReactNode; footer?: React.ReactNode; children: React.ReactNode; className?: string;
}) {
  return (
    <section className={className}>
      {title && <h2 className="text-[13px] font-semibold text-foreground/85 px-2.5 mb-1.5">{title}</h2>}
      <div className="bg-card rounded-[10px] border border-black/[0.07] dark:border-white/[0.06] shadow-[0_0.5px_1px_rgba(0,0,0,0.04)] divide-y divide-border overflow-hidden">
        {children}
      </div>
      {footer && <p className="text-xs text-muted-foreground px-2.5 mt-1.5">{footer}</p>}
    </section>
  );
}

export function Row({ icon, iconColor, label, description, children, onClick, className }: {
  icon?: LucideIcon; iconColor?: SystemColor; label: React.ReactNode; description?: React.ReactNode;
  children?: React.ReactNode; onClick?: () => void; className?: string;
}) {
  return (
    <div
      onClick={onClick}
      className={cn("flex items-center gap-2.5 px-3 min-h-[40px] py-1.5", onClick && "active:bg-selection", className)}
    >
      {icon && <IconTile icon={icon} color={iconColor} />}
      <div className="flex-1 min-w-0">
        <div className="text-sm">{label}</div>
        {description && <div className="text-xs text-muted-foreground">{description}</div>}
      </div>
      {children && <div className="flex items-center gap-2 shrink-0">{children}</div>}
    </div>
  );
}

/** Colored rounded-square icon, as in System Settings. */
export function IconTile({ icon: Icon, color = "blue", size = 20 }: { icon: LucideIcon; color?: SystemColor; size?: number }) {
  return (
    <span
      className="rounded-[5px] flex items-center justify-center shrink-0 text-white shadow-[inset_0_0_0_0.5px_rgba(0,0,0,0.08)]"
      style={{
        width: size, height: size,
        background: `linear-gradient(to bottom, color-mix(in srgb, ${sysColor(color)} 80%, white), ${sysColor(color)})`,
      }}
    >
      <Icon style={{ width: size * 0.62, height: size * 0.62 }} strokeWidth={2.25} />
    </span>
  );
}

/* ─── Badges, avatar, empty state ─── */

export function Badge({ color = "gray", children, className }: { color?: SystemColor; children: React.ReactNode; className?: string }) {
  return (
    <span
      className={cn("inline-flex items-center h-[18px] px-1.5 rounded-[4px] text-[11px] font-medium whitespace-nowrap", className)}
      style={{ color: sysColor(color), backgroundColor: `color-mix(in srgb, ${sysColor(color)} 14%, transparent)` }}
    >
      {children}
    </span>
  );
}

export function Avatar({ name, color, size = 28 }: { name: string; color?: string | null; size?: number }) {
  const c = sysColor(color || "graphite");
  return (
    <span
      className="rounded-full flex items-center justify-center shrink-0 text-white font-semibold select-none"
      style={{
        width: size, height: size, fontSize: size * 0.4,
        background: `linear-gradient(to bottom, color-mix(in srgb, ${c} 70%, white), ${c})`,
      }}
    >
      {initials(name)}
    </span>
  );
}

export function EmptyState({ icon: Icon, title, message, children }: {
  icon: LucideIcon; title: string; message?: string; children?: React.ReactNode;
}) {
  return (
    <div className="flex flex-col items-center justify-center text-center py-16 px-6">
      <Icon className="w-10 h-10 text-tertiary-foreground mb-3" strokeWidth={1.5} />
      <p className="text-[15px] font-semibold">{title}</p>
      {message && <p className="text-sm text-muted-foreground mt-1 max-w-xs">{message}</p>}
      {children && <div className="mt-4">{children}</div>}
    </div>
  );
}

/* ─── Modal sheets and alerts ─── */

function useEscape(onClose: () => void) {
  useEffect(() => {
    const h = (e: KeyboardEvent) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("keydown", h);
    return () => window.removeEventListener("keydown", h);
  }, [onClose]);
}

/** A modal sheet with a title, body and right-aligned buttons. */
export function Sheet({ title, children, footer, onClose, width = 440 }: {
  title?: React.ReactNode; children: React.ReactNode; footer?: React.ReactNode; onClose: () => void; width?: number;
}) {
  useEscape(onClose);
  // The title and buttons stay put; only the body scrolls, and dividers appear when it does.
  const body = useRef<HTMLDivElement>(null);
  const [edges, setEdges] = useState({ top: false, bottom: false });
  useLayoutEffect(() => {
    const el = body.current;
    if (!el) return;
    const measure = () => setEdges({ top: el.scrollTop > 0, bottom: el.scrollTop + el.clientHeight < el.scrollHeight - 1 });
    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    if (el.firstElementChild) ro.observe(el.firstElementChild);
    el.addEventListener("scroll", measure, { passive: true });
    return () => { ro.disconnect(); el.removeEventListener("scroll", measure); };
  }, []);
  return createPortal(
    <div className="fixed inset-0 z-50 flex items-start justify-center px-4 py-[max(16px,min(10vh,88px))] bg-black/20 dark:bg-black/40 animate-fade-in" onMouseDown={onClose}>
      <div
        className="max-w-full max-h-full min-h-0 bg-background rounded-xl shadow-[0_20px_60px_rgba(0,0,0,0.3),0_0_0_0.5px_rgba(0,0,0,0.2)] dark:shadow-[0_20px_60px_rgba(0,0,0,0.6),0_0_0_0.5px_rgba(255,255,255,0.15)] animate-sheet-in flex flex-col overflow-hidden"
        style={{ width }}
        onMouseDown={(e) => e.stopPropagation()}
        role="dialog"
      >
        {title && <h2 className={cn("text-[15px] font-semibold px-5 pt-5 pb-3 shrink-0 border-b", edges.top ? "border-border" : "border-transparent")}>{title}</h2>}
        <div ref={body} className={cn("flex-1 min-h-0 overflow-y-auto overflow-x-hidden px-5", title ? "pt-1 pb-4" : "py-4")}>
          <div>{children}</div>
        </div>
        {footer && (
          <div className={cn("shrink-0 px-5 py-3.5 flex flex-wrap items-center justify-end gap-2 border-t", edges.bottom ? "border-border" : "border-transparent")}>
            {footer}
          </div>
        )}
      </div>
    </div>,
    document.body,
  );
}

/** Round tinted icon for an alert, matching the action (e.g. a green check for "Complete"). */
export function AlertIcon({ icon: Icon, color }: { icon: LucideIcon; color: SystemColor }) {
  const c = sysColor(color);
  return (
    <span className="w-12 h-12 rounded-full flex items-center justify-center"
      style={{ color: c, backgroundColor: `color-mix(in srgb, ${c} 15%, transparent)` }}>
      <Icon className="w-6 h-6" strokeWidth={2.25} />
    </span>
  );
}

/** A macOS alert: an icon for the action, bold title, message and full-width buttons. */
export function Alert({ title, message, confirmLabel, destructive, onConfirm, onCancel, icon }: {
  title: string; message?: string; confirmLabel: string; destructive?: boolean;
  onConfirm: () => void; onCancel: () => void; icon?: React.ReactNode;
}) {
  useEscape(onCancel);
  return createPortal(
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/20 dark:bg-black/40 animate-fade-in" onMouseDown={onCancel}>
      <div
        className="w-[260px] max-w-full max-h-full overflow-y-auto p-4 pt-5 rounded-xl text-center bg-popover backdrop-blur-2xl backdrop-saturate-150 shadow-[0_20px_60px_rgba(0,0,0,0.3),0_0_0_0.5px_rgba(0,0,0,0.2)] dark:shadow-[0_20px_60px_rgba(0,0,0,0.6),0_0_0_0.5px_rgba(255,255,255,0.15)] animate-sheet-in"
        onMouseDown={(e) => e.stopPropagation()}
        role="alertdialog"
      >
        <div className="flex justify-center mb-3">
          {icon ?? <AlertIcon icon={destructive ? CircleAlert : Info} color={destructive ? "red" : "blue"} />}
        </div>
        <p className="text-sm font-semibold">{title}</p>
        {message && <p className="text-xs text-foreground/80 mt-1.5">{message}</p>}
        <div className="flex gap-2 mt-4">
          <Button className="flex-1" onClick={onCancel}>Cancel</Button>
          <Button className="flex-1" variant={destructive ? "destructive" : "primary"} onClick={onConfirm} autoFocus>
            {confirmLabel}
          </Button>
        </div>
      </div>
    </div>,
    document.body,
  );
}

/* ─── Progress bar ─── */

export function ProgressBar({ value, color = "blue" }: { value: number; color?: SystemColor }) {
  return (
    <div className="h-1.5 rounded-full bg-black/[0.08] dark:bg-white/[0.1] overflow-hidden">
      <div className="h-full rounded-full transition-[width] duration-500" style={{ width: `${Math.max(0, Math.min(100, value))}%`, backgroundColor: color === "blue" ? "var(--primary)" : sysColor(color) }} />
    </div>
  );
}

/* ─── Stepper (NSStepper with a number field) ─── */

export function Stepper({ value, onChange, min = 1, max = 365, label, className }: {
  value: number; onChange: (v: number) => void; min?: number; max?: number; label?: string; className?: string;
}) {
  const [draft, setDraft] = React.useState(String(value));
  const [prevValue, setPrevValue] = React.useState(value);
  if (prevValue !== value) { setPrevValue(value); setDraft(String(value)); } // sync when changed via the arrows
  const clamp = (n: number) => Math.min(max, Math.max(min, n));
  const commit = () => {
    const n = parseInt(draft, 10);
    const next = Number.isFinite(n) ? clamp(n) : value;
    setDraft(String(next));
    if (next !== value) onChange(next);
  };
  return (
    <div className={cn("inline-flex items-center gap-1", className)}>
      <input
        value={draft}
        inputMode="numeric"
        aria-label={label}
        onChange={(e) => setDraft(e.target.value.replace(/[^0-9]/g, ""))}
        onBlur={commit}
        onKeyDown={(e) => {
          if (e.key === "Enter") commit();
          if (e.key === "ArrowUp") { e.preventDefault(); onChange(clamp(value + 1)); }
          if (e.key === "ArrowDown") { e.preventDefault(); onChange(clamp(value - 1)); }
        }}
        className={cn(fieldClass, "h-7 w-12 px-2 text-right tabular-nums")}
      />
      <div className="flex flex-col h-7 w-[15px] rounded-[5px] overflow-hidden bg-control border border-black/10 dark:border-white/10 shadow-[0_0.5px_1.5px_rgba(0,0,0,0.12)]">
        <button type="button" aria-label="Increase" disabled={value >= max} onClick={() => onChange(clamp(value + 1))}
          className="flex-1 flex items-center justify-center active:bg-selection disabled:opacity-30 border-b border-border">
          <svg width="7" height="4" viewBox="0 0 7 4"><path d="M0.5 3.5L3.5 0.5L6.5 3.5" stroke="currentColor" fill="none" strokeWidth="1.2" /></svg>
        </button>
        <button type="button" aria-label="Decrease" disabled={value <= min} onClick={() => onChange(clamp(value - 1))}
          className="flex-1 flex items-center justify-center active:bg-selection disabled:opacity-30">
          <svg width="7" height="4" viewBox="0 0 7 4"><path d="M0.5 0.5L3.5 3.5L6.5 0.5" stroke="currentColor" fill="none" strokeWidth="1.2" /></svg>
        </button>
      </div>
    </div>
  );
}

/* ─── Activity rings ─── */

export function Ring({ value, size = 120, stroke = 14, color = "red", children }: {
  value: number; size?: number; stroke?: number; color?: SystemColor; children?: React.ReactNode;
}) {
  const r = (size - stroke) / 2;
  const circ = 2 * Math.PI * r;
  const pct = Math.max(0, Math.min(1, value));
  const c = sysColor(color);
  return (
    <div className="relative shrink-0" style={{ width: size, height: size }}>
      <svg width={size} height={size} className="-rotate-90">
        <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke={c} strokeOpacity={0.18} strokeWidth={stroke} />
        <circle cx={size / 2} cy={size / 2} r={r} fill="none" stroke={c} strokeWidth={stroke} strokeLinecap="round"
          strokeDasharray={circ} strokeDashoffset={circ * (1 - pct)}
          style={{ transition: "stroke-dashoffset 0.8s cubic-bezier(0.2, 0.9, 0.3, 1)" }} />
      </svg>
      {children && <div className="absolute inset-0 flex flex-col items-center justify-center">{children}</div>}
    </div>
  );
}

/* ─── Cards and skeletons ─── */

export function Card({ className, children, ...props }: React.HTMLAttributes<HTMLDivElement>) {
  return (
    <div {...props} className={cn(
      "bg-card rounded-xl border border-black/[0.07] dark:border-white/[0.06] shadow-[0_1px_2px_rgba(0,0,0,0.04),0_1px_8px_rgba(0,0,0,0.03)]",
      className,
    )}>
      {children}
    </div>
  );
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn("rounded-md bg-black/[0.06] dark:bg-white/[0.07] animate-pulse", className)} />;
}

export function PageSkeleton() {
  return (
    <div className="space-y-5" aria-label="Loading">
      <Skeleton className="h-[148px] rounded-xl" />
      <div className="grid grid-cols-3 gap-3">
        <Skeleton className="h-24 rounded-xl" /><Skeleton className="h-24 rounded-xl" /><Skeleton className="h-24 rounded-xl" />
      </div>
      <Skeleton className="h-64 rounded-xl" />
    </div>
  );
}

/* ─── Section heading ─── */

export function SectionHeader({ title, subtitle, children }: { title: string; subtitle?: string; children?: React.ReactNode }) {
  return (
    <div className="flex items-end justify-between gap-3 mb-2.5 px-0.5">
      <div>
        <h2 className="text-[17px] font-semibold tracking-tight">{title}</h2>
        {subtitle && <p className="text-xs text-muted-foreground">{subtitle}</p>}
      </div>
      {children}
    </div>
  );
}

/* ─── Pull-down menu ─── */

export type MenuItem =
  | { label: string; icon?: LucideIcon; onSelect: () => void; disabled?: boolean; destructive?: boolean; hint?: string }
  | "separator";

/** A "⋯" button that opens a macOS-style menu of actions. */
export function MenuButton({ items, label, className, disabled }: {
  items: MenuItem[]; label: string; className?: string; disabled?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const [pos, setPos] = useState<{ top: number; left: number } | null>(null);
  const anchor = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const enabled = items.map((it, i) => (it !== "separator" && !it.disabled ? i : -1)).filter((i) => i >= 0);

  useLayoutEffect(() => {
    if (!open || !anchor.current || !menu.current) return;
    const r = anchor.current.getBoundingClientRect();
    const w = menu.current.offsetWidth, h = menu.current.offsetHeight;
    let top = r.bottom + 4;
    if (top + h > window.innerHeight - 8) top = Math.max(8, r.top - h - 4);
    const left = Math.min(Math.max(8, r.right - w), window.innerWidth - w - 8);
    setPos({ top, left });
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (!menu.current?.contains(e.target as Node) && !anchor.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); setOpen(false); anchor.current?.focus(); }
      else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
        e.preventDefault();
        if (!enabled.length) return;
        const at = enabled.indexOf(active);
        const next = e.key === "ArrowDown" ? enabled[(at + 1) % enabled.length] : enabled[(at - 1 + enabled.length) % enabled.length];
        setActive(next);
      } else if (e.key === "Enter" && active >= 0) {
        e.preventDefault();
        const it = items[active];
        if (it !== "separator") { setOpen(false); it.onSelect(); }
      }
    };
    const close = () => setOpen(false);
    document.addEventListener("mousedown", onDown, true);
    document.addEventListener("keydown", onKey, true);
    window.addEventListener("blur", close);
    window.addEventListener("resize", close);
    return () => {
      document.removeEventListener("mousedown", onDown, true);
      document.removeEventListener("keydown", onKey, true);
      window.removeEventListener("blur", close);
      window.removeEventListener("resize", close);
    };
  }, [open, active, items, enabled]);

  return (
    <>
      <button ref={anchor} type="button" aria-label={label} aria-haspopup="menu" aria-expanded={open} disabled={disabled}
        onClick={(e) => { e.stopPropagation(); setActive(-1); setPos(null); setOpen(!open); }}
        className={cn(
          "w-7 h-7 rounded-full flex items-center justify-center text-muted-foreground transition-colors shrink-0 disabled:opacity-40",
          open ? "bg-selection text-foreground" : "hover:bg-muted hover:text-foreground",
          className,
        )}>
        <Ellipsis className="w-4 h-4" />
      </button>
      {open && createPortal(
        <div ref={menu} role="menu" aria-label={label}
          className="fixed z-[70] min-w-[200px] p-[5px] rounded-[9px] bg-popover backdrop-blur-2xl backdrop-saturate-150 shadow-[0_10px_32px_rgba(0,0,0,0.2),0_0_0_0.5px_rgba(0,0,0,0.18)] dark:shadow-[0_10px_32px_rgba(0,0,0,0.55),0_0_0_0.5px_rgba(255,255,255,0.16)] animate-fade-in"
          style={pos ? { top: pos.top, left: pos.left } : { top: -9999, left: -9999 }}
          onMouseLeave={() => setActive(-1)}>
          {items.map((it, i) => it === "separator" ? (
            <div key={i} className="h-px mx-2 my-[5px] bg-border" role="separator" />
          ) : (
            <button key={i} role="menuitem" type="button" disabled={it.disabled}
              onMouseEnter={() => !it.disabled && setActive(i)}
              onClick={() => { setOpen(false); it.onSelect(); }}
              className={cn(
                "w-full h-[26px] px-2 rounded-[5px] flex items-center gap-2 text-[13px] text-left disabled:opacity-35",
                active === i ? "bg-primary text-primary-foreground" : it.destructive ? "text-[var(--sys-red)]" : "text-foreground",
              )}>
              {it.icon && <it.icon className={cn("w-[15px] h-[15px] shrink-0", active === i ? "" : "text-muted-foreground")} strokeWidth={1.9} />}
              <span className="flex-1 truncate">{it.label}</span>
              {it.hint && <span className={cn("text-xs", active === i ? "text-primary-foreground/80" : "text-tertiary-foreground")}>{it.hint}</span>}
            </button>
          ))}
        </div>,
        document.body,
      )}
    </>
  );
}
