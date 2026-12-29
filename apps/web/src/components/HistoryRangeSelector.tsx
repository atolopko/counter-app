import { HISTORY_RANGE_OPTIONS, type HistoryRange } from '../lib/historyWindow';

export function HistoryRangeSelector({
  value,
  onChange
}: {
  value: HistoryRange;
  onChange: (range: HistoryRange) => void;
}) {
  return (
    <div
      role="tablist"
      aria-label="History range"
      className="grid grid-cols-5 rounded-xl bg-[var(--m3-surface-elevated)] p-1 border border-[var(--m3-outline-variant)]/40"
    >
      {HISTORY_RANGE_OPTIONS.map((option) => {
        const selected = option.id === value;
        return (
          <button
            key={option.id}
            type="button"
            role="tab"
            aria-selected={selected}
            onClick={() => onChange(option.id)}
            className={`py-1.5 px-2 rounded-lg text-xs font-semibold transition cursor-pointer focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] ${
              selected
                ? 'bg-[var(--m3-primary-container)] text-[var(--m3-on-primary-container)] shadow-xs'
                : 'text-[var(--m3-on-surface-variant)] hover:text-[var(--m3-on-surface)]'
            }`}
          >
            {option.label}
          </button>
        );
      })}
    </div>
  );
}
