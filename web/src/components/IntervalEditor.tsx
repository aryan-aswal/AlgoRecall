import { MinusCircle, Plus } from "lucide-react";
import { UNITS, UNIT_MAX, fromDays, isOutOfOrder, normalizeDays, type RevisionInterval, type Unit } from "../lib/intervals";
import { Button, Card, PopUpButton, Stepper } from "./mac";

/** Rows of "Revision n after [x] [Days ▾]" with add/remove. */
export default function IntervalEditor({ intervals, onChange }: {
  intervals: RevisionInterval[]; onChange: (next: RevisionInterval[]) => void;
}) {
  const update = (i: number, patch: Partial<RevisionInterval>) =>
    onChange(intervals.map((iv, idx) => (idx === i ? { ...iv, ...patch } : iv)));
  const days = normalizeDays(intervals);

  return (
    <div>
      <Card className="divide-y divide-border overflow-hidden">
        <div className="flex items-center gap-3 px-4 py-2.5 bg-black/[0.015] dark:bg-white/[0.02]">
          <span className="w-6 h-6 rounded-full bg-[var(--sys-green)] text-white text-[11px] font-semibold flex items-center justify-center">0</span>
          <span className="flex-1 text-sm">First attempt</span>
          <span className="text-sm text-muted-foreground">On the problem's date</span>
        </div>
        {intervals.map((iv, idx) => (
          <div key={idx} className="flex items-center gap-3 px-4 py-2">
            <span className="w-6 h-6 rounded-full bg-accent text-primary text-[11px] font-semibold flex items-center justify-center">{idx + 1}</span>
            <span className="flex-1 text-sm">Revision {idx + 1}</span>
            <span className="text-xs text-muted-foreground">after</span>
            <Stepper value={iv.value} min={1} max={UNIT_MAX[iv.type]}
              label={`Revision ${idx + 1} amount`} onChange={(v) => update(idx, { value: v })} />
            <PopUpButton value={iv.type} aria-label={`Revision ${idx + 1} unit`} className="w-[100px]"
              onChange={(e) => {
                const type = e.target.value as Unit;
                update(idx, { type, value: Math.min(iv.value, UNIT_MAX[type]) });
              }}>
              {UNITS.map((t) => <option key={t} value={t}>{t}</option>)}
            </PopUpButton>
            <button onClick={() => onChange(intervals.filter((_, i) => i !== idx))} disabled={intervals.length <= 1}
              aria-label={`Remove revision ${idx + 1}`} className="text-[var(--sys-red)] disabled:opacity-25">
              <MinusCircle className="w-[18px] h-[18px]" />
            </button>
          </div>
        ))}
        <div className="px-3 py-1.5">
          <Button variant="plain" size="sm" icon={Plus} disabled={intervals.length >= 10}
            onClick={() => {
              const last = days[days.length - 1] ?? 0;
              onChange([...intervals, ...fromDays([Math.min(360, last * 2 || 1)])]);
            }}>
            Add Revision
          </Button>
        </div>
      </Card>
      {isOutOfOrder(intervals) && (
        <p className="text-xs text-[var(--sys-orange)] mt-1.5 px-0.5">
          Some revisions are out of order or land on the same day. They'll be saved in date order with duplicates removed.
        </p>
      )}
    </div>
  );
}
