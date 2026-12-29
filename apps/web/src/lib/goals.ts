import { parsePositiveStep } from './stepInput';
import type { CounterSummaryDto } from './types';

export type GoalPeriod = 'daily' | 'weekly' | 'monthly' | 'yearly';

export interface GoalPeriodMeta {
  period: GoalPeriod;
  label: string;
  colorVar: string;
  goalKey: 'dailyGoal' | 'weeklyGoal' | 'monthlyGoal' | 'yearlyGoal';
  addedKey: 'addedToday' | 'addedThisWeek' | 'addedThisMonth' | 'addedThisYear';
}

export const GOAL_PERIODS: readonly GoalPeriodMeta[] = [
  {
    period: 'daily',
    label: 'Daily',
    colorVar: 'var(--goal-daily)',
    goalKey: 'dailyGoal',
    addedKey: 'addedToday'
  },
  {
    period: 'weekly',
    label: 'Weekly',
    colorVar: 'var(--goal-weekly)',
    goalKey: 'weeklyGoal',
    addedKey: 'addedThisWeek'
  },
  {
    period: 'monthly',
    label: 'Monthly',
    colorVar: 'var(--goal-monthly)',
    goalKey: 'monthlyGoal',
    addedKey: 'addedThisMonth'
  },
  {
    period: 'yearly',
    label: 'Yearly',
    colorVar: 'var(--goal-yearly)',
    goalKey: 'yearlyGoal',
    addedKey: 'addedThisYear'
  }
];

export interface GoalProgressItem {
  period: GoalPeriod;
  label: string;
  added: number;
  goal: number;
  percent: number;
  fraction: number;
  isAccomplished: boolean;
  colorVar: string;
}

export interface GoalValues {
  dailyGoal: number | null;
  weeklyGoal: number | null;
  monthlyGoal: number | null;
  yearlyGoal: number | null;
}

/**
 * Computes rounded goal progress percentage (negative added clamped to 0, >100% allowed).
 */
export function computeGoalProgressPercent(added: number, goal: number): number {
  if (goal <= 0) return 0;
  return Math.round((Math.max(0, added) / goal) * 100);
}

/**
 * Computes visual progress bar fill fraction clamped to [0, 1].
 */
export function computeGoalBarFraction(added: number, goal: number): number {
  if (goal <= 0) return 0;
  return Math.min(1, Math.max(0, added / goal));
}

/**
 * Builds the ordered list of configured goal progress items, omitting null/non-positive goals.
 */
export function buildGoalProgressList(summary: CounterSummaryDto): GoalProgressItem[] {
  const items: GoalProgressItem[] = [];
  for (const meta of GOAL_PERIODS) {
    const goal = summary[meta.goalKey];
    if (goal != null && goal > 0) {
      const added = summary[meta.addedKey];
      items.push({
        period: meta.period,
        label: meta.label,
        added,
        goal,
        percent: computeGoalProgressPercent(added, goal),
        fraction: computeGoalBarFraction(added, goal),
        isAccomplished: added >= goal,
        colorVar: meta.colorVar
      });
    }
  }
  return items;
}

/**
 * Parses an optional goal input string. Blank -> null (valid); positive integer -> number; else error.
 */
export function parseOptionalGoalInput(raw: string): {
  value: number | null;
  error: string | null;
} {
  if (raw.trim() === '') {
    return { value: null, error: null };
  }
  const parsed = parsePositiveStep(raw);
  if (parsed === null) {
    return { value: null, error: 'Must be greater than 0' };
  }
  return { value: parsed, error: null };
}

/**
 * Builds a PATCH payload containing only changed goal fields, emitting explicit `null` when clearing a goal.
 */
export function buildGoalPatch(initial: GoalValues, next: GoalValues): Partial<GoalValues> {
  const patch: Partial<GoalValues> = {};
  if (initial.dailyGoal !== next.dailyGoal) {
    patch.dailyGoal = next.dailyGoal;
  }
  if (initial.weeklyGoal !== next.weeklyGoal) {
    patch.weeklyGoal = next.weeklyGoal;
  }
  if (initial.monthlyGoal !== next.monthlyGoal) {
    patch.monthlyGoal = next.monthlyGoal;
  }
  if (initial.yearlyGoal !== next.yearlyGoal) {
    patch.yearlyGoal = next.yearlyGoal;
  }
  return patch;
}
