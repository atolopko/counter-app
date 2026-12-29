import { describe, expect, it } from 'vitest';
import {
  buildGoalLines,
  computeNonOverlappingPillTops,
  computeXAxisLabelIndices,
  computeYAxisScale,
  filterVisibleGoalLines,
  type ChartGoalLine
} from './historyChart';
import {
  computeHistoryWindow,
  localStartOfDayMs,
  type LocalDate
} from './historyWindow';
import type { CounterSummaryDto, EventLogDto } from './types';

const DEC_28_2026: LocalDate = { year: 2026, month: 12, day: 28 };

function makeCounter(overrides: Partial<CounterSummaryDto> = {}): CounterSummaryDto {
  return {
    id: 'c1',
    userId: 'u1',
    name: 'Pushups',
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-12-28T00:00:00.000Z',
    lastIncrementAmount: 10,
    incrementStep: 1,
    isExpanded: true,
    sortOrder: 0,
    currentCount: 100,
    dailyGoal: 20,
    weeklyGoal: 100,
    monthlyGoal: 400,
    yearlyGoal: 5000,
    addedToday: 0,
    addedThisWeek: 0,
    addedThisMonth: 0,
    addedThisYear: 0,
    latestLog: null,
    ...overrides
  };
}

function makeLog(
  id: string,
  timestampMs: number,
  amountChanged: number,
  resultingCount: number,
  seq = 1
): EventLogDto {
  return {
    id,
    counterId: 'c1',
    seq,
    timestampMs,
    occurredAt: new Date(timestampMs).toISOString(),
    amountChanged,
    resultingCount
  };
}

describe('computeYAxisScale', () => {
  it('always anchors DELTA mode at 0 when all values are positive', () => {
    const scale = computeYAxisScale([5, 12, 8], 'DELTA');
    expect(scale.minY).toBe(0);
    expect(scale.maxY).toBe(12);
    expect(scale.ticks).toEqual([0, 3, 6, 9, 12]);
  });

  it('extends DELTA minY below 0 when negative deltas exist', () => {
    const scale = computeYAxisScale([-3, 5, 10], 'DELTA');
    expect(scale.minY).toBe(-3);
    expect(scale.maxY).toBe(10);
    expect(scale.ticks[0]).toBe(-3);
    expect(scale.ticks[scale.ticks.length - 1]).toBe(10);
  });

  it('always anchors CUMULATIVE mode at openingCount', () => {
    const scale = computeYAxisScale([105, 120, 140], 'CUMULATIVE', 100);
    expect(scale.minY).toBe(100);
    expect(scale.maxY).toBe(140);
    expect(scale.ticks).toEqual([100, 110, 120, 130, 140]);
  });

  it('extends CUMULATIVE minY below openingCount when negative edits dip below it', () => {
    const scale = computeYAxisScale([92, 100, 110], 'CUMULATIVE', 100);
    expect(scale.minY).toBe(92);
    expect(scale.maxY).toBe(110);
  });

  it('pads upward from anchor when flat or empty (rawMin === rawMax)', () => {
    const deltaEmpty = computeYAxisScale([], 'DELTA');
    expect(deltaEmpty.minY).toBe(0);
    expect(deltaEmpty.maxY).toBe(4);
    expect(deltaEmpty.ticks).toEqual([0, 1, 2, 3, 4]);

    const cumulativeFlat = computeYAxisScale([50, 50], 'CUMULATIVE', 50);
    expect(cumulativeFlat.minY).toBe(50);
    expect(cumulativeFlat.maxY).toBe(55);

    const cumulativeSmall = computeYAxisScale([3, 3], 'CUMULATIVE', 3);
    expect(cumulativeSmall.minY).toBe(3);
    expect(cumulativeSmall.maxY).toBe(4);
    expect(cumulativeSmall.ticks).toEqual([3, 4]);
  });

  it('expands bounds to include primaryGoalValues', () => {
    const scale = computeYAxisScale([2, 5], 'DELTA', 0, [20]);
    expect(scale.minY).toBe(0);
    expect(scale.maxY).toBe(20);
  });
});

describe('buildGoalLines', () => {
  it('returns empty array when counter is null/undefined or goals are unset', () => {
    const week = computeHistoryWindow('WEEK', DEC_28_2026, 0);
    expect(buildGoalLines(null, [], week, 'DELTA')).toEqual([]);
    expect(
      buildGoalLines(
        makeCounter({
          dailyGoal: null,
          weeklyGoal: null,
          monthlyGoal: null,
          yearlyGoal: null
        }),
        [],
        week,
        'CUMULATIVE'
      )
    ).toEqual([]);
  });

  it('builds DELTA goal lines across all 5 ranges', () => {
    const counter = makeCounter();
    expect(
      buildGoalLines(counter, [], computeHistoryWindow('DAY', DEC_28_2026, 0), 'DELTA')
    ).toEqual([]);

    expect(
      buildGoalLines(counter, [], computeHistoryWindow('WEEK', DEC_28_2026, 0), 'DELTA')
    ).toEqual([
      { label: 'Daily', value: 20, colorVar: 'var(--goal-daily)', isPrimary: true }
    ]);

    expect(
      buildGoalLines(counter, [], computeHistoryWindow('FOUR_WEEKS', DEC_28_2026, 0), 'DELTA')
    ).toEqual([
      { label: 'Weekly', value: 100, colorVar: 'var(--goal-weekly)', isPrimary: true }
    ]);

    expect(
      buildGoalLines(counter, [], computeHistoryWindow('QUARTER', DEC_28_2026, 0), 'DELTA')
    ).toEqual([
      { label: 'Weekly', value: 100, colorVar: 'var(--goal-weekly)', isPrimary: true }
    ]);

    expect(
      buildGoalLines(counter, [], computeHistoryWindow('YEAR', DEC_28_2026, 0), 'DELTA')
    ).toEqual([
      { label: 'Monthly', value: 400, colorVar: 'var(--goal-monthly)', isPrimary: true }
    ]);
  });

  it('builds CUMULATIVE goal lines anchored to period baselines before window.endDate', () => {
    const counter = makeCounter();
    // Anchor = Dec 28, 2026:
    // - Daily baseline: before Dec 28 -> 300
    // - Weekly baseline: before Dec 22 (endDate - 6) -> 200
    // - Monthly baseline: before Dec 1 -> 100
    // - Yearly baseline: before Jan 1 -> 50
    const logs: EventLogDto[] = [
      makeLog('y', localStartOfDayMs({ year: 2025, month: 12, day: 31 }) + 1000, 50, 50, 1),
      makeLog('m', localStartOfDayMs({ year: 2026, month: 11, day: 30 }) + 1000, 50, 100, 2),
      makeLog('w', localStartOfDayMs({ year: 2026, month: 12, day: 21 }) + 1000, 100, 200, 3),
      makeLog('d', localStartOfDayMs({ year: 2026, month: 12, day: 27 }) + 1000, 100, 300, 4)
    ];

    const dayLines = buildGoalLines(
      counter,
      logs,
      computeHistoryWindow('DAY', DEC_28_2026, 0),
      'CUMULATIVE'
    );
    expect(dayLines).toEqual([
      { label: 'Daily', value: 320, colorVar: 'var(--goal-daily)', isPrimary: true },
      { label: 'Weekly', value: 300, colorVar: 'var(--goal-weekly)', isPrimary: false },
      { label: 'Monthly', value: 500, colorVar: 'var(--goal-monthly)', isPrimary: false },
      { label: 'Yearly', value: 5050, colorVar: 'var(--goal-yearly)', isPrimary: false }
    ]);

    const weekLines = buildGoalLines(
      counter,
      logs,
      computeHistoryWindow('WEEK', DEC_28_2026, 0),
      'CUMULATIVE'
    );
    expect(weekLines).toEqual([
      { label: 'Weekly', value: 300, colorVar: 'var(--goal-weekly)', isPrimary: true },
      { label: 'Monthly', value: 500, colorVar: 'var(--goal-monthly)', isPrimary: false },
      { label: 'Yearly', value: 5050, colorVar: 'var(--goal-yearly)', isPrimary: false }
    ]);

    const fourWeeksLines = buildGoalLines(
      counter,
      logs,
      computeHistoryWindow('FOUR_WEEKS', DEC_28_2026, 0),
      'CUMULATIVE'
    );
    expect(fourWeeksLines).toEqual([
      { label: 'Monthly', value: 500, colorVar: 'var(--goal-monthly)', isPrimary: false },
      { label: 'Yearly', value: 5050, colorVar: 'var(--goal-yearly)', isPrimary: false }
    ]);

    const quarterLines = buildGoalLines(
      counter,
      logs,
      computeHistoryWindow('QUARTER', DEC_28_2026, 0),
      'CUMULATIVE'
    );
    expect(quarterLines).toEqual(fourWeeksLines);

    const yearLines = buildGoalLines(
      counter,
      logs,
      computeHistoryWindow('YEAR', DEC_28_2026, 0),
      'CUMULATIVE'
    );
    expect(yearLines).toEqual([
      { label: 'Yearly', value: 5050, colorVar: 'var(--goal-yearly)', isPrimary: true }
    ]);
  });
});

describe('filterVisibleGoalLines', () => {
  it('keeps only goal lines within [scale.minY, scale.maxY]', () => {
    const scale = computeYAxisScale([10, 50], 'DELTA');
    const goals: ChartGoalLine[] = [
      { label: 'Daily', value: 0, colorVar: 'var(--goal-daily)', isPrimary: true },
      { label: 'Weekly', value: 50, colorVar: 'var(--goal-weekly)', isPrimary: false },
      { label: 'Monthly', value: 51, colorVar: 'var(--goal-monthly)', isPrimary: false },
      { label: 'Negative', value: -1, colorVar: 'var(--goal-yearly)', isPrimary: false }
    ];
    expect(filterVisibleGoalLines(goals, scale).map((g) => g.label)).toEqual([
      'Daily',
      'Weekly'
    ]);
  });
});

describe('computeXAxisLabelIndices', () => {
  it('handles edge cases and thins evenly while preserving first and last', () => {
    expect(computeXAxisLabelIndices(0, 5)).toEqual([]);
    expect(computeXAxisLabelIndices(5, 0)).toEqual([]);
    expect(computeXAxisLabelIndices(1, 5)).toEqual([0]);
    expect(computeXAxisLabelIndices(5, 1)).toEqual([0]);
    expect(computeXAxisLabelIndices(5, 7)).toEqual([0, 1, 2, 3, 4]);
    expect(computeXAxisLabelIndices(24, 5)).toEqual([0, 6, 12, 17, 23]);
  });
});

describe('computeNonOverlappingPillTops', () => {
  it('returns empty for empty input and separates colliding pills within bounds', () => {
    expect(computeNonOverlappingPillTops([], [], 0, 100, 2)).toEqual([]);

    // Two pills at the exact same desiredTop = 50, height = 16, gap = 2
    const separated = computeNonOverlappingPillTops([50, 50], [16, 16], 0, 200, 2);
    expect(separated[0]).toBe(50);
    expect(separated[1]).toBe(68);
  });

  it('nudges upper pills upward when lower pills hit maxBottom', () => {
    const clamped = computeNonOverlappingPillTops([90, 92], [16, 16], 0, 100, 2);
    expect(clamped[1]).toBe(84);
    expect(clamped[0]).toBe(66);
  });
});
