import {
  addDays,
  closingCountBefore,
  type HistoryWindow,
  type LocalDate
} from './historyWindow';
import type { CounterSummaryDto, EventLogDto } from './types';

export type ChartMode = 'DELTA' | 'CUMULATIVE';

export const CHART_MODE_OPTIONS: ReadonlyArray<{ id: ChartMode; label: string }> = [
  { id: 'DELTA', label: 'Added' },
  { id: 'CUMULATIVE', label: 'Total' }
];

export interface ChartBucketPoint {
  label: string;
  periodLabel?: string;
  delta: number;
  cumulative: number;
}

export interface ChartGoalLine {
  label: string;
  value: number;
  colorVar: string;
  isPrimary: boolean;
}

export interface ChartYAxisScale {
  minY: number;
  maxY: number;
  ticks: number[];
}

const GOAL_COLOR_VARS = {
  daily: 'var(--goal-daily)',
  weekly: 'var(--goal-weekly)',
  monthly: 'var(--goal-monthly)',
  yearly: 'var(--goal-yearly)'
} as const;

function buildYAxisTicks(minY: number, maxY: number): number[] {
  if (minY >= maxY) return [minY];
  const span = maxY - minY;
  if (span <= 4) {
    const ticks: number[] = [];
    for (let v = minY; v <= maxY; v++) {
      ticks.push(v);
    }
    return ticks;
  }

  const intervals = 4;
  const result = new Set<number>([minY]);
  for (let i = 1; i < intervals; i++) {
    const tick = Math.min(
      maxY,
      Math.max(minY, minY + Math.round((span * i) / intervals))
    );
    result.add(tick);
  }
  result.add(maxY);
  return Array.from(result);
}

/**
 * Computes window-scoped Y-axis bounds anchored to a mode-specific baseline:
 * - `DELTA` ("Added"): anchors at `0`, extending below `0` only if negative deltas exist.
 * - `CUMULATIVE` ("Total"): anchors at `openingCount`, extending lower only if negative edits dip below `openingCount`.
 *
 * Bounds are expanded to include any `primaryGoalValues` so the matching timescale goal line is
 * always visible even before the user reaches it.
 *
 * When `rawMin === rawMax` (flat or empty window), keeps `minY === rawMin` and pads upward
 * so `maxY > minY` and coordinate mapping never divides by zero.
 * Matches Android `HistoryChart.kt` `computeYAxisScale` 1:1.
 */
export function computeYAxisScale(
  values: number[],
  mode: ChartMode,
  openingCount = 0,
  primaryGoalValues: number[] = []
): ChartYAxisScale {
  const anchorMin = mode === 'DELTA' ? 0 : openingCount;

  let rawMin = anchorMin;
  let rawMax = anchorMin;

  for (const v of values) {
    if (v < rawMin) rawMin = v;
    if (v > rawMax) rawMax = v;
  }
  for (const goalValue of primaryGoalValues) {
    if (goalValue < rawMin) rawMin = goalValue;
    if (goalValue > rawMax) rawMax = goalValue;
  }

  let minY: number;
  let maxY: number;
  if (rawMin < rawMax) {
    minY = rawMin;
    maxY = rawMax;
  } else {
    const pad =
      rawMax === 0 ? 4 : Math.max(1, Math.floor(Math.abs(rawMax) / 10));
    minY = rawMin;
    maxY = rawMax + pad;
  }

  return {
    minY,
    maxY,
    ticks: buildYAxisTicks(minY, maxY)
  };
}

/**
 * Builds goal reference lines for the active window and chart mode.
 * Matches Android `HistoryViewModel.kt` `buildGoalLines` 1:1.
 */
export function buildGoalLines(
  counter: CounterSummaryDto | null | undefined,
  allLogs: EventLogDto[],
  window: HistoryWindow,
  mode: ChartMode
): ChartGoalLine[] {
  if (!counter) return [];

  if (mode === 'DELTA') {
    const lines: ChartGoalLine[] = [];
    switch (window.range) {
      case 'DAY':
        break;
      case 'WEEK':
        if (counter.dailyGoal != null && counter.dailyGoal > 0) {
          lines.push({
            label: 'Daily',
            value: counter.dailyGoal,
            colorVar: GOAL_COLOR_VARS.daily,
            isPrimary: true
          });
        }
        break;
      case 'FOUR_WEEKS':
      case 'QUARTER':
        if (counter.weeklyGoal != null && counter.weeklyGoal > 0) {
          lines.push({
            label: 'Weekly',
            value: counter.weeklyGoal,
            colorVar: GOAL_COLOR_VARS.weekly,
            isPrimary: true
          });
        }
        break;
      case 'YEAR':
        if (counter.monthlyGoal != null && counter.monthlyGoal > 0) {
          lines.push({
            label: 'Monthly',
            value: counter.monthlyGoal,
            colorVar: GOAL_COLOR_VARS.monthly,
            isPrimary: true
          });
        }
        break;
    }
    return lines;
  }

  const anchor = window.endDate;
  const cumulativeThreshold = (periodStartDate: LocalDate, goal: number): number =>
    closingCountBefore(periodStartDate, allLogs) + goal;

  const lines: ChartGoalLine[] = [];

  const addDaily = (isPrimary: boolean) => {
    if (counter.dailyGoal != null && counter.dailyGoal > 0) {
      lines.push({
        label: 'Daily',
        value: cumulativeThreshold(anchor, counter.dailyGoal),
        colorVar: GOAL_COLOR_VARS.daily,
        isPrimary
      });
    }
  };

  const addWeekly = (isPrimary: boolean) => {
    if (counter.weeklyGoal != null && counter.weeklyGoal > 0) {
      lines.push({
        label: 'Weekly',
        value: cumulativeThreshold(addDays(anchor, -6), counter.weeklyGoal),
        colorVar: GOAL_COLOR_VARS.weekly,
        isPrimary
      });
    }
  };

  const addMonthly = (isPrimary: boolean) => {
    if (counter.monthlyGoal != null && counter.monthlyGoal > 0) {
      lines.push({
        label: 'Monthly',
        value: cumulativeThreshold(
          { year: anchor.year, month: anchor.month, day: 1 },
          counter.monthlyGoal
        ),
        colorVar: GOAL_COLOR_VARS.monthly,
        isPrimary
      });
    }
  };

  const addYearly = (isPrimary: boolean) => {
    if (counter.yearlyGoal != null && counter.yearlyGoal > 0) {
      lines.push({
        label: 'Yearly',
        value: cumulativeThreshold(
          { year: anchor.year, month: 1, day: 1 },
          counter.yearlyGoal
        ),
        colorVar: GOAL_COLOR_VARS.yearly,
        isPrimary
      });
    }
  };

  switch (window.range) {
    case 'DAY':
      addDaily(true);
      addWeekly(false);
      addMonthly(false);
      addYearly(false);
      break;
    case 'WEEK':
      addWeekly(true);
      addMonthly(false);
      addYearly(false);
      break;
    case 'FOUR_WEEKS':
    case 'QUARTER':
      addMonthly(false);
      addYearly(false);
      break;
    case 'YEAR':
      addYearly(true);
      break;
  }

  return lines;
}

/**
 * Returns only goal lines whose values fall within `[scale.minY, scale.maxY]`.
 * Out-of-range goals are clipped without altering the window-scoped Y-axis bounds.
 */
export function filterVisibleGoalLines(
  goalLines: ChartGoalLine[],
  scale: ChartYAxisScale
): ChartGoalLine[] {
  return goalLines.filter(
    (goal) => goal.value >= scale.minY && goal.value <= scale.maxY
  );
}

/**
 * Selects up to `maxLabels` evenly spaced X-axis indices within `0 .. pointCount - 1`,
 * always including the first and last points when `pointCount >= 2` and `maxLabels >= 2`.
 */
export function computeXAxisLabelIndices(
  pointCount: number,
  maxLabels: number
): number[] {
  if (pointCount <= 0 || maxLabels <= 0) return [];
  if (pointCount === 1 || maxLabels === 1) return [0];
  if (pointCount <= maxLabels) {
    return Array.from({ length: pointCount }, (_, i) => i);
  }

  const indices = new Set<number>();
  const lastIndex = pointCount - 1;
  const intervals = maxLabels - 1;
  for (let i = 0; i < maxLabels; i++) {
    const idx = Math.min(
      lastIndex,
      Math.max(0, Math.round((i * lastIndex) / intervals))
    );
    indices.add(idx);
  }
  return Array.from(indices);
}

/**
 * Resolves vertical top positions for right-edge goal label pills so close goal values
 * do not overlap, while keeping all pills clamped within `[minTop, maxBottom]`.
 */
export function computeNonOverlappingPillTops(
  desiredTops: number[],
  pillHeights: number[],
  minTop: number,
  maxBottom: number,
  minGap: number
): number[] {
  if (desiredTops.length === 0) return [];
  const count = desiredTops.length;
  const resolved = new Array<number>(count);
  const sortedIndices = Array.from({ length: count }, (_, i) => i).sort(
    (a, b) => desiredTops[a] - desiredTops[b]
  );

  // Forward pass: place top-to-bottom and nudge colliding lower pills downward
  for (let pos = 0; pos < sortedIndices.length; pos++) {
    const idx = sortedIndices[pos];
    const height = pillHeights[idx];
    const maxTop = Math.max(minTop, maxBottom - height);
    let top = Math.min(maxTop, Math.max(minTop, desiredTops[idx]));
    if (pos > 0) {
      const prevIdx = sortedIndices[pos - 1];
      const minAllowed = resolved[prevIdx] + pillHeights[prevIdx] + minGap;
      if (top < minAllowed) {
        top = Math.min(maxTop, minAllowed);
      }
    }
    resolved[idx] = top;
  }

  // Backward pass: if lower pills were clamped at maxBottom, nudge upper pills upward
  for (let pos = sortedIndices.length - 2; pos >= 0; pos--) {
    const idx = sortedIndices[pos];
    const nextIdx = sortedIndices[pos + 1];
    const maxAllowed = resolved[nextIdx] - minGap - pillHeights[idx];
    if (resolved[idx] > maxAllowed) {
      resolved[idx] = Math.max(minTop, maxAllowed);
    }
  }

  return resolved;
}
