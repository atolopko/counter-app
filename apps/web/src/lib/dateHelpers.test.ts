import { describe, expect, it } from 'vitest';
import {
  computePeriodBoundaries,
  formatDayLogTime,
  formatUndoTimestamp,
  fromDateTimeLocalValue,
  toDateTimeLocalValue
} from './dateHelpers';

describe('dateHelpers', () => {
  it('computes local period boundaries with rolling 7-day weekStartMs', () => {
    const now = new Date(2026, 11, 28, 15, 42, 10, 500); // Dec 28, 2026 15:42:10.500 local
    const boundaries = computePeriodBoundaries(now);

    expect(boundaries.dayStartMs).toBe(new Date(2026, 11, 28, 0, 0, 0, 0).getTime());
    expect(boundaries.weekStartMs).toBe(new Date(2026, 11, 22, 0, 0, 0, 0).getTime());
    expect(boundaries.monthStartMs).toBe(new Date(2026, 11, 1, 0, 0, 0, 0).getTime());
    expect(boundaries.yearStartMs).toBe(new Date(2026, 0, 1, 0, 0, 0, 0).getTime());
  });

  it('handles month rollover in rolling 7-day weekStartMs', () => {
    const now = new Date(2026, 2, 3, 9, 0, 0, 0); // Mar 3, 2026
    const boundaries = computePeriodBoundaries(now);

    expect(boundaries.dayStartMs).toBe(new Date(2026, 2, 3, 0, 0, 0, 0).getTime());
    expect(boundaries.weekStartMs).toBe(new Date(2026, 1, 25, 0, 0, 0, 0).getTime()); // Feb 25, 2026
    expect(boundaries.monthStartMs).toBe(new Date(2026, 2, 1, 0, 0, 0, 0).getTime());
  });

  it('formats undo timestamp as "MMM dd, HH:mm" in local time', () => {
    const ts = new Date(2026, 0, 5, 9, 4, 0, 0).getTime(); // Jan 05, 09:04
    expect(formatUndoTimestamp(ts)).toBe('Jan 05, 09:04');

    const ts2 = new Date(2026, 11, 28, 21, 35, 0, 0).getTime(); // Dec 28, 21:35
    expect(formatUndoTimestamp(ts2)).toBe('Dec 28, 21:35');
  });

  it('formats day log time as 24h "HH:mm" in local time', () => {
    expect(formatDayLogTime(new Date(2026, 5, 10, 0, 5, 0, 0).getTime())).toBe('00:05');
    expect(formatDayLogTime(new Date(2026, 5, 10, 18, 45, 0, 0).getTime())).toBe('18:45');
  });

  it('round-trips toDateTimeLocalValue and fromDateTimeLocalValue in local time', () => {
    const original = new Date(2026, 6, 4, 14, 27, 0, 0).getTime();
    const formatted = toDateTimeLocalValue(original);
    expect(formatted).toBe('2026-07-04T14:27');
    expect(fromDateTimeLocalValue(formatted)).toBe(original);
  });

  it('returns null for invalid datetime-local strings', () => {
    expect(fromDateTimeLocalValue('')).toBeNull();
    expect(fromDateTimeLocalValue('not-a-date')).toBeNull();
    expect(fromDateTimeLocalValue('2026-02-31T10:00')).toBeNull();
    expect(fromDateTimeLocalValue('2026-13-01T10:00')).toBeNull();
    expect(fromDateTimeLocalValue('2026-01-01T25:00')).toBeNull();
    expect(fromDateTimeLocalValue('2026-01-01T10:60')).toBeNull();
  });
});
