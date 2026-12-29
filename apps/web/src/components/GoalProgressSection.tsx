import { CheckCircle2 } from 'lucide-react';
import { buildGoalProgressList } from '../lib/goals';
import type { CounterSummaryDto } from '../lib/types';

export function GoalProgressSection({
  summary,
  className = ''
}: {
  summary: CounterSummaryDto;
  className?: string;
}) {
  const items = buildGoalProgressList(summary);
  if (items.length === 0) {
    return null;
  }

  return (
    <div className={`w-full space-y-1.5 ${className}`.trim()}>
      {items.map((item) => {
        const isAccomplished = item.added >= item.goal;
        return (
          <div key={item.period} className="w-full space-y-0.5">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-1">
                <span
                  className="text-xs font-semibold tabular-nums"
                  style={{ color: item.colorVar }}
                >
                  {item.label}: {item.percent}%
                </span>
                {isAccomplished && (
                  <CheckCircle2
                    className="w-3.5 h-3.5 shrink-0"
                    style={{ color: item.colorVar }}
                    aria-label={`${item.label} goal accomplished`}
                  />
                )}
              </div>
              <span className="text-[11px] tabular-nums text-[var(--m3-on-surface-variant)]">
                {item.added} / {item.goal}
              </span>
            </div>
            <div
              className="w-full h-1.5 rounded-full overflow-hidden"
              style={{
                backgroundColor: `color-mix(in srgb, ${item.colorVar} 20%, transparent)`
              }}
            >
              <div
                className="h-full rounded-full transition-all duration-300"
                style={{
                  width: `${item.fraction * 100}%`,
                  backgroundColor: item.colorVar
                }}
              />
            </div>
          </div>
        );
      })}
    </div>
  );
}
