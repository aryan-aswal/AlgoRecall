import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { CalendarDays, ChevronLeft, ChevronRight } from "lucide-react";
import { cn } from "../lib/utils";

const pad = (n: number) => String(n).padStart(2, "0");
const toKey = (d: Date) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
const fromKey = (k: string) => { const [y, m, d] = k.split("-").map(Number); return new Date(y, m - 1, d); };
const WEEKDAYS = ["S", "M", "T", "W", "T", "F", "S"];

function formatDateLabel(key: string, withWeekday = true) {
  const d = fromKey(key);
  const sameYear = d.getFullYear() === new Date().getFullYear();
  return d.toLocaleDateString(undefined, {
    ...(withWeekday ? { weekday: "short" } : {}), month: "short", day: "numeric", ...(sameYear ? {} : { year: "numeric" }),
  });
}

/** Month grid used inside the date picker popover. */
function MonthCalendar({ value, min, onPick }: { value: string; min?: string; onPick: (key: string) => void }) {
  const selected = value ? fromKey(value) : new Date();
  const [view, setView] = useState(new Date(selected.getFullYear(), selected.getMonth(), 1));
  const todayKey = toKey(new Date());

  const first = new Date(view.getFullYear(), view.getMonth(), 1);
  const start = new Date(first);
  start.setDate(1 - first.getDay());
  const cells = Array.from({ length: 42 }, (_, i) => { const d = new Date(start); d.setDate(start.getDate() + i); return d; });
  const shift = (n: number) => setView(new Date(view.getFullYear(), view.getMonth() + n, 1));
  const minMonth = min ? new Date(fromKey(min).getFullYear(), fromKey(min).getMonth(), 1) : null;

  return (
    <div className="w-[236px] select-none">
      <div className="flex items-center justify-between px-1 mb-2">
        <span className="text-sm font-semibold">
          {view.toLocaleDateString(undefined, { month: "long" })} <span className="font-normal text-muted-foreground">{view.getFullYear()}</span>
        </span>
        <div className="flex items-center">
          <button type="button" aria-label="Previous month" onClick={() => shift(-1)} disabled={!!minMonth && view <= minMonth}
            className="w-6 h-6 rounded-md flex items-center justify-center hover:bg-muted disabled:opacity-30">
            <ChevronLeft className="w-4 h-4" />
          </button>
          <button type="button" onClick={() => { const t = new Date(); setView(new Date(t.getFullYear(), t.getMonth(), 1)); }}
            className="h-6 px-1.5 rounded-md text-[11px] font-medium text-muted-foreground hover:bg-muted">Today</button>
          <button type="button" aria-label="Next month" onClick={() => shift(1)}
            className="w-6 h-6 rounded-md flex items-center justify-center hover:bg-muted">
            <ChevronRight className="w-4 h-4" />
          </button>
        </div>
      </div>
      <div className="grid grid-cols-7 text-center text-[10px] font-semibold text-muted-foreground mb-1">
        {WEEKDAYS.map((d, i) => <span key={i}>{d}</span>)}
      </div>
      <div className="grid grid-cols-7 gap-y-0.5">
        {cells.map((d) => {
          const key = toKey(d);
          const inMonth = d.getMonth() === view.getMonth();
          const disabled = !!min && key < min;
          const isSel = key === value;
          const isToday = key === todayKey;
          return (
            <button key={key} type="button" disabled={disabled} onClick={() => onPick(key)}
              className={cn(
                "h-8 rounded-full text-[13px] tabular-nums flex items-center justify-center transition-colors",
                !inMonth && "text-tertiary-foreground",
                disabled && "opacity-30",
                !disabled && !isSel && "hover:bg-muted",
                isToday && !isSel && "text-[var(--sys-red)] font-semibold",
                isSel && "bg-primary text-primary-foreground font-semibold",
              )}>
              {d.getDate()}
            </button>
          );
        })}
      </div>
    </div>
  );
}

/** Popover date picker in the app's style (replaces the browser's native date input). */
export default function DatePicker({ value, onChange, min, className, label, compact }: {
  value: string; onChange: (key: string) => void; min?: string; className?: string; label?: string; compact?: boolean;
}) {
  const [open, setOpen] = useState(false);
  const anchor = useRef<HTMLButtonElement>(null);
  const pop = useRef<HTMLDivElement>(null);
  const [pos, setPos] = useState<{ top: number; left: number } | null>(null);

  // Position below the button, flipping above / shifting left when it would leave the window.
  useLayoutEffect(() => {
    if (!open || !anchor.current) return;
    const r = anchor.current.getBoundingClientRect();
    const w = 264, h = 318;
    let top = r.bottom + 6;
    if (top + h > window.innerHeight - 8) top = Math.max(8, r.top - h - 6);
    const left = Math.min(Math.max(8, r.left), window.innerWidth - w - 8);
    setPos({ top, left });
  }, [open]);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => {
      if (!pop.current?.contains(e.target as Node) && !anchor.current?.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => { if (e.key === "Escape") { e.stopPropagation(); setOpen(false); } };
    document.addEventListener("mousedown", onDown, true);
    document.addEventListener("keydown", onKey, true);
    return () => { document.removeEventListener("mousedown", onDown, true); document.removeEventListener("keydown", onKey, true); };
  }, [open]);

  return (
    <>
      <button ref={anchor} type="button" aria-label={label} aria-haspopup="dialog" aria-expanded={open} onClick={() => setOpen(!open)}
        className={cn(
          "inline-flex items-center gap-1.5 bg-control text-foreground border border-black/10 dark:border-white/10 shadow-[0_0.5px_1.5px_rgba(0,0,0,0.12)] whitespace-nowrap",
          compact ? "h-6 px-2 rounded-[5px] text-xs" : "h-7 px-2.5 rounded-md text-sm",
          open && "ring-[3px] ring-ring",
          className,
        )}>
        <CalendarDays className={cn("text-muted-foreground shrink-0", compact ? "w-3 h-3" : "w-3.5 h-3.5")} />
        {value ? formatDateLabel(value) : "Choose a date"}
      </button>
      {open && pos && createPortal(
        <div ref={pop} role="dialog" aria-label={label || "Choose a date"}
          className="fixed z-[60] p-3 rounded-xl bg-popover backdrop-blur-2xl backdrop-saturate-150 shadow-[0_12px_40px_rgba(0,0,0,0.22),0_0_0_0.5px_rgba(0,0,0,0.15)] dark:shadow-[0_12px_40px_rgba(0,0,0,0.55),0_0_0_0.5px_rgba(255,255,255,0.15)] animate-sheet-in"
          style={{ top: pos.top, left: pos.left }}>
          <MonthCalendar value={value} min={min} onPick={(k) => { onChange(k); setOpen(false); }} />
        </div>,
        document.body,
      )}
    </>
  );
}
