import { describe, expect, it } from 'vitest';
import {
  aggregateHistoryWindow,
  computeHistoryWindow,
  localStartOfDayMs,
  type LocalDate
} from './historyWindow';
import type { EventLogDto } from './types';

function makeLog(
  id: string,
  timestampMs: number,
  amountChanged: number,
  resultingCount: number,
  seq = 1
): EventLogDto {
  return {
    id,
    counterId: 'counter-1',
    seq,
    timestampMs,
    occurredAt: new Date(timestampMs).toISOString(),
    amountChanged,
    resultingCount
  };
}

const DEC_28_2026: LocalDate = { year: 2026, month: 12, day: 28 };
const JAN_3_2026: LocalDate = { year: 2026, month: 1, day: 3 };

describe('computeHistoryWindow', () => {
  it('computes DAY windows with Today, Yesterday, and weekday labels', () => {
    const todayWin = computeHistoryWindow('DAY', DEC_28_2026, 0);
    expect(todayWin.startDate).toEqual(DEC_28_2026);
    expect(todayWin.endDate).toEqual(DEC_28_2026);
    expect(todayWin.label).toBe('Today · Dec 28, 2026');
    expect(todayWin.isCurrentWindow).toBe(true);

    const yesterdayWin = computeHistoryWindow('DAY', DEC_28_2026, -1);
    expect(yesterdayWin.startDate).toEqual({ year: 2026, month: 12, day: 27 });
    expect(yesterdayWin.label).toBe('Yesterday · Dec 27, 2026');
    expect(yesterdayWin.isCurrentWindow).toBe(false);

    const olderWin = computeHistoryWindow('DAY', DEC_28_2026, -2);
    expect(olderWin.startDate).toEqual({ year: 2026, month: 12, day: 26 });
    expect(olderWin.label).toBe('Sat, Dec 26, 2026');
    expect(olderWin.isCurrentWindow).toBe(false);
  });

  it('computes WEEK windows including cross-year labels', () => {
    const currentWeek = computeHistoryWindow('WEEK', DEC_28_2026, 0);
    expect(currentWeek.startDate).toEqual({ year: 2026, month: 12, day: 22 });
    expect(currentWeek.endDate).toEqual(DEC_28_2026);
    expect(currentWeek.label).toBe('Dec 22 – Dec 28, 2026');

    const crossYearWeek = computeHistoryWindow('WEEK', JAN_3_2026, 0);
    expect(crossYearWeek.startDate).toEqual({ year: 2025, month: 12, day: 28 });
    expect(crossYearWeek.endDate).toEqual(JAN_3_2026);
    expect(crossYearWeek.label).toBe('Dec 28, 2025 – Jan 3, 2026');
  });

  it('computes FOUR_WEEKS and QUARTER windows with negative offsets', () => {
    const fourWeeks = computeHistoryWindow('FOUR_WEEKS', DEC_28_2026, 0);
    expect(fourWeeks.startDate).toEqual({ year: 2026, month: 12, day: 1 });
    expect(fourWeeks.endDate).toEqual(DEC_28_2026);
    expect(fourWeeks.label).toBe('Dec 1 – Dec 28, 2026');

    const prevFourWeeks = computeHistoryWindow('FOUR_WEEKS', DEC_28_2026, -1);
    expect(prevFourWeeks.endDate).toEqual({ year: 2026, month: 11, day: 30 });
    expect(prevFourWeeks.startDate).toEqual({ year: 2026, month: 11, day: 3 });

    const quarter = computeHistoryWindow('QUARTER', DEC_28_2026, 0);
    expect(quarter.startDate).toEqual({ year: 2026, month: 9, day: 29 });
    expect(quarter.endDate).toEqual(DEC_28_2026);
    expect(quarter.label).toBe('Sep 29 – Dec 28, 2026');
  });

  it('computes YEAR windows for current and previous years', () => {
    const currentYear = computeHistoryWindow('YEAR', DEC_28_2026, 0);
    expect(currentYear.startDate).toEqual({ year: 2026, month: 1, day: 1 });
    expect(currentYear.endDate).toEqual(DEC_28_2026);
    expect(currentYear.label).toBe('Jan – Dec 2026');

    const crossYear = computeHistoryWindow('YEAR', JAN_3_2026, 0);
    expect(crossYear.startDate).toEqual({ year: 2025, month: 2, day: 1 });
    expect(crossYear.endDate).toEqual(JAN_3_2026);
    expect(crossYear.label).toBe('Feb 2025 – Jan 2026');

    const prevYear = computeHistoryWindow('YEAR', JAN_3_2026, -1);
    expect(prevYear.startDate).toEqual({ year: 2024, month: 2, day: 1 });
    expect(prevYear.endDate).toEqual({ year: 2025, month: 1, day: 31 });
    expect(prevYear.label).toBe('Feb 2024 – Jan 2025');
  });

  it('clamps positive windowOffset to 0', () => {
    const clamped = computeHistoryWindow('DAY', DEC_28_2026, 3);
    expect(clamped.isCurrentWindow).toBe(true);
    expect(clamped.label).toBe('Today · Dec 28, 2026');
  });
});

describe('aggregateHistoryWindow', () => {
  it('uses local midnight bounds and excludes events outside local day even if UTC date matches', () => {
    const dayStart = localStartOfDayMs(DEC_28_2026);
    const nextDayStart = localStartOfDayMs({ year: 2026, month: 12, day: 29 });

    const beforeMidnight = makeLog('before', dayStart - 1, 5, 5, 1);
    const atMidnight = makeLog('at-start', dayStart, 3, 8, 2);
    const lateEvening = makeLog('late', nextDayStart - 1, 2, 10, 3);
    const nextMidnight = makeLog('next-day', nextDayStart, 4, 14, 4);

    const win = computeHistoryWindow('DAY', DEC_28_2026, 0);
    const agg = aggregateHistoryWindow(
      [nextMidnight, beforeMidnight, lateEvening, atMidnight],
      win
    );

    expect(agg.openingCount).toBe(5);
    expect(agg.windowLogs.map((l) => l.id)).toEqual(['late', 'at-start']);
    expect(agg.buckets).toHaveLength(24);
    expect(agg.groupedLogRows.map((b) => b.delta)).toEqual([2, 3]);
  });

  it('creates end-anchored 7-day buckets for QUARTER and returns non-empty groupedLogRows newest-first', () => {
    // 2026-09-29 .. 2026-12-28 is 91 days -> 13 exact 7-day buckets
    const quarter = computeHistoryWindow('QUARTER', DEC_28_2026, 0);
    const firstBucketMid = localStartOfDayMs({ year: 2026, month: 9, day: 30 }) + 3_600_000;
    const lastBucketMid = localStartOfDayMs({ year: 2026, month: 12, day: 25 }) + 3_600_000;

    // Also test a 92-day quarter where the oldest bucket is a 1-day tail (e.g. ending Mar 31 -> Jan 1..Mar 31 = 90 days -> 12*7 + 6)
    const mar31: LocalDate = { year: 2026, month: 3, day: 31 };
    const marQuarter = computeHistoryWindow('QUARTER', mar31, 0);

    const logs = [
      makeLog('l1', firstBucketMid, 10, 10, 1),
      makeLog('l2', lastBucketMid, 5, 15, 2)
    ];

    const agg = aggregateHistoryWindow(logs, quarter);
    expect(agg.buckets).toHaveLength(13);
    expect(agg.groupedLogRows).toHaveLength(2);
    expect(agg.groupedLogRows[0].periodLabel).toBe('Dec 22 – Dec 28');
    expect(agg.groupedLogRows[0].delta).toBe(5);
    expect(agg.groupedLogRows[0].closingCount).toBe(15);
    expect(agg.groupedLogRows[0].entryCount).toBe(1);
    expect(agg.groupedLogRows[1].periodLabel).toBe('Sep 29 – Oct 5');
    expect(agg.groupedLogRows[1].delta).toBe(10);

    const marAgg = aggregateHistoryWindow([], marQuarter);
    expect(marAgg.buckets[0].startDate).toEqual({ year: 2026, month: 1, day: 1 });
    expect(marAgg.buckets[marAgg.buckets.length - 1].endDate).toEqual(mar31);
  });

  it('groups WEEK by local day and YEAR by local calendar month', () => {
    const week = computeHistoryWindow('WEEK', DEC_28_2026, 0);
    const dec28Noon = localStartOfDayMs(DEC_28_2026) + 12 * 3_600_000;
    const dec22Noon = localStartOfDayMs({ year: 2026, month: 12, day: 22 }) + 12 * 3_600_000;

    const weekAgg = aggregateHistoryWindow(
      [makeLog('w1', dec22Noon, 2, 2, 1), makeLog('w2', dec28Noon, 3, 5, 2)],
      week
    );
    expect(weekAgg.buckets).toHaveLength(7);
    expect(weekAgg.groupedLogRows.map((b) => b.periodLabel)).toEqual([
      'Mon, Dec 28',
      'Tue, Dec 22'
    ]);

    const year = computeHistoryWindow('YEAR', DEC_28_2026, 0);
    const yearAgg = aggregateHistoryWindow(
      [makeLog('y1', dec22Noon, 2, 2, 1), makeLog('y2', dec28Noon, 3, 5, 2)],
      year
    );
    expect(yearAgg.buckets).toHaveLength(12);
    expect(yearAgg.groupedLogRows).toHaveLength(1);
    expect(yearAgg.groupedLogRows[0].periodLabel).toBe('Dec 2026');
    expect(yearAgg.groupedLogRows[0].entryCount).toBe(2);
    expect(yearAgg.groupedLogRows[0].delta).toBe(5);
    expect(yearAgg.groupedLogRows[0].closingCount).toBe(5);
  });
});
