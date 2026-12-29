import type { PeriodBoundariesMs } from './types';

const MONTH_ABBR = [
  'Jan',
  'Feb',
  'Mar',
  'Apr',
  'May',
  'Jun',
  'Jul',
  'Aug',
  'Sep',
  'Oct',
  'Nov',
  'Dec'
] as const;

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

function pad4(n: number): string {
  return String(n).padStart(4, '0');
}

/**
 * Computes local-timezone period boundaries matching Android HomeViewModel.computePeriodBoundaries:
 * - dayStartMs: local midnight today
 * - weekStartMs: rolling 7 days (today - 6 days at local midnight, NOT Monday/Sunday)
 * - monthStartMs: 1st of local month at 00:00
 * - yearStartMs: Jan 1 of local year at 00:00
 */
export function computePeriodBoundaries(now: Date = new Date()): PeriodBoundariesMs {
  const y = now.getFullYear();
  const m = now.getMonth();
  const d = now.getDate();

  return {
    dayStartMs: new Date(y, m, d, 0, 0, 0, 0).getTime(),
    weekStartMs: new Date(y, m, d - 6, 0, 0, 0, 0).getTime(),
    monthStartMs: new Date(y, m, 1, 0, 0, 0, 0).getTime(),
    yearStartMs: new Date(y, 0, 1, 0, 0, 0, 0).getTime()
  };
}

/**
 * Formats an epoch millisecond timestamp as "MMM dd, HH:mm" in local time.
 */
export function formatUndoTimestamp(epochMs: number): string {
  const d = new Date(epochMs);
  const month = MONTH_ABBR[d.getMonth()];
  const day = pad2(d.getDate());
  const hours = pad2(d.getHours());
  const minutes = pad2(d.getMinutes());
  return `${month} ${day}, ${hours}:${minutes}`;
}

/**
 * Formats an epoch millisecond timestamp as "HH:mm" (24h local time).
 */
export function formatDayLogTime(epochMs: number): string {
  const d = new Date(epochMs);
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

/**
 * Formats an epoch millisecond timestamp as "YYYY-MM-DDTHH:mm" in local time
 * for <input type="datetime-local" />. Never uses .toISOString().
 */
export function toDateTimeLocalValue(epochMs: number): string {
  const d = new Date(epochMs);
  const year = pad4(d.getFullYear());
  const month = pad2(d.getMonth() + 1);
  const day = pad2(d.getDate());
  const hours = pad2(d.getHours());
  const minutes = pad2(d.getMinutes());
  return `${year}-${month}-${day}T${hours}:${minutes}`;
}

/**
 * Parses a "YYYY-MM-DDTHH:mm" string in local time to epoch milliseconds,
 * returning null if the string is malformed or represents an invalid calendar date/time.
 */
export function fromDateTimeLocalValue(value: string): number | null {
  const trimmed = value.trim();
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(trimmed);
  if (!match) return null;

  const year = Number(match[1]);
  const month = Number(match[2]);
  const day = Number(match[3]);
  const hours = Number(match[4]);
  const minutes = Number(match[5]);

  if (month < 1 || month > 12 || day < 1 || day > 31 || hours > 23 || minutes > 59) {
    return null;
  }

  const d = new Date(year, month - 1, day, hours, minutes, 0, 0);
  if (
    Number.isNaN(d.getTime()) ||
    d.getFullYear() !== year ||
    d.getMonth() !== month - 1 ||
    d.getDate() !== day ||
    d.getHours() !== hours ||
    d.getMinutes() !== minutes
  ) {
    return null;
  }

  return d.getTime();
}
