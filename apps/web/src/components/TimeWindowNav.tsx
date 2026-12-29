import { ChevronLeft, ChevronRight } from 'lucide-react';

export function TimeWindowNav({
  label,
  isCurrentWindow,
  onPrev,
  onNext
}: {
  label: string;
  isCurrentWindow: boolean;
  onPrev: () => void;
  onNext: () => void;
}) {
  return (
    <div className="flex items-center justify-between gap-2">
      <button
        type="button"
        onClick={onPrev}
        aria-label="Previous window"
        className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
      >
        <ChevronLeft className="w-5 h-5" />
      </button>

      <span className="text-sm font-semibold tabular-nums text-center text-[var(--m3-on-surface)] truncate">
        {label}
      </span>

      <button
        type="button"
        onClick={onNext}
        disabled={isCurrentWindow}
        aria-label="Next window"
        className="w-9 h-9 rounded-full flex items-center justify-center text-[var(--m3-on-surface-variant)] hover:bg-[var(--m3-surface-elevated)] hover:text-[var(--m3-on-surface)] disabled:opacity-35 disabled:pointer-events-none focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] cursor-pointer transition"
      >
        <ChevronRight className="w-5 h-5" />
      </button>
    </div>
  );
}
