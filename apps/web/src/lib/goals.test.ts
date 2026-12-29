import { describe, expect, it } from 'vitest';
import {
  GOAL_PERIODS,
  buildGoalPatch,
  buildGoalProgressList,
  computeGoalBarFraction,
  computeGoalProgressPercent,
  parseOptionalGoalInput
} from './goals';
import type { CounterSummaryDto } from './types';

function makeSummary(overrides: Partial<CounterSummaryDto> = {}): CounterSummaryDto {
  return {
    id: '00000000-0000-0000-0000-000000000001',
    userId: '00000000-0000-0000-0000-000000000002',
    name: 'Push-ups',
    currentCount: 100,
    lastIncrementAmount: 10,
    incrementStep: 1,
    dailyGoal: null,
    weeklyGoal: null,
    monthlyGoal: null,
    yearlyGoal: null,
    isExpanded: true,
    sortOrder: 0,
    createdAt: '2026-01-01T00:00:00.000Z',
    updatedAt: '2026-01-01T00:00:00.000Z',
    addedToday: 15,
    addedThisWeek: 50,
    addedThisMonth: 120,
    addedThisYear: 500,
    latestLog: null,
    ...overrides
  };
}

describe('goals', () => {
  it('maps goal periods to exact CSS custom properties', () => {
    expect(GOAL_PERIODS.map((p) => [p.label, p.colorVar])).toEqual([
      ['Daily', 'var(--goal-daily)'],
      ['Weekly', 'var(--goal-weekly)'],
      ['Monthly', 'var(--goal-monthly)'],
      ['Yearly', 'var(--goal-yearly)']
    ]);
  });

  it('computes rounded goal progress percent with negative clamp and >100% support', () => {
    expect(computeGoalProgressPercent(15, 30)).toBe(50);
    expect(computeGoalProgressPercent(1, 3)).toBe(33);
    expect(computeGoalProgressPercent(2, 3)).toBe(67);
    expect(computeGoalProgressPercent(-10, 20)).toBe(0);
    expect(computeGoalProgressPercent(150, 100)).toBe(150);
    expect(computeGoalProgressPercent(10, 0)).toBe(0);
  });

  it('computes goal bar fraction clamped to [0, 1]', () => {
    expect(computeGoalBarFraction(25, 100)).toBe(0.25);
    expect(computeGoalBarFraction(-5, 100)).toBe(0);
    expect(computeGoalBarFraction(150, 100)).toBe(1);
    expect(computeGoalBarFraction(10, 0)).toBe(0);
  });

  it('builds goal progress list omitting unconfigured/null goals', () => {
    const empty = buildGoalProgressList(makeSummary());
    expect(empty).toEqual([]);

    const partial = buildGoalProgressList(
      makeSummary({
        dailyGoal: 20,
        monthlyGoal: 100,
        addedToday: 25,
        addedThisMonth: 50
      })
    );
    expect(partial).toEqual([
      {
        period: 'daily',
        label: 'Daily',
        added: 25,
        goal: 20,
        percent: 125,
        fraction: 1,
        isAccomplished: true,
        colorVar: 'var(--goal-daily)'
      },
      {
        period: 'monthly',
        label: 'Monthly',
        added: 50,
        goal: 100,
        percent: 50,
        fraction: 0.5,
        isAccomplished: false,
        colorVar: 'var(--goal-monthly)'
      }
    ]);
  });

  it('sets isAccomplished accurately across boundary and negative values', () => {
    const items = buildGoalProgressList(
      makeSummary({
        dailyGoal: 20,
        addedToday: 20, // exact boundary: added === goal
        weeklyGoal: 100,
        addedThisWeek: 99, // just below: added < goal
        monthlyGoal: 100,
        addedThisMonth: 101, // above: added > goal
        yearlyGoal: 500,
        addedThisYear: -10 // negative added
      })
    );

    expect(items.map((i) => ({ period: i.period, isAccomplished: i.isAccomplished }))).toEqual([
      { period: 'daily', isAccomplished: true },
      { period: 'weekly', isAccomplished: false },
      { period: 'monthly', isAccomplished: true },
      { period: 'yearly', isAccomplished: false }
    ]);
  });

  it('parses optional goal input', () => {
    expect(parseOptionalGoalInput('')).toEqual({ value: null, error: null });
    expect(parseOptionalGoalInput('   ')).toEqual({ value: null, error: null });
    expect(parseOptionalGoalInput('50')).toEqual({ value: 50, error: null });
    expect(parseOptionalGoalInput('0')).toEqual({
      value: null,
      error: 'Must be greater than 0'
    });
    expect(parseOptionalGoalInput('abc')).toEqual({
      value: null,
      error: 'Must be greater than 0'
    });
  });

  it('builds goal patch omitting unchanged fields and emitting explicit null when clearing', () => {
    const initial = {
      dailyGoal: 20,
      weeklyGoal: null,
      monthlyGoal: 200,
      yearlyGoal: 1000
    };
    const next = {
      dailyGoal: 20,
      weeklyGoal: 100,
      monthlyGoal: null,
      yearlyGoal: 2000
    };
    expect(buildGoalPatch(initial, next)).toEqual({
      weeklyGoal: 100,
      monthlyGoal: null,
      yearlyGoal: 2000
    });
    expect(buildGoalPatch(initial, initial)).toEqual({});
  });
});
