import type { EventLogDto } from './types';

export type HistoryRange = 'DAY' | 'WEEK' | 'FOUR_WEEKS' | 'QUARTER' | 'YEAR';

export const HISTORY_RANGE_OPTIONS: ReadonlyArray<{ id: HistoryRange; label: string }> = [
  { id: 'DAY', label: 'Day' },
  { id: 'WEEK', label: 'Week' },
  { id: 'FOUR_WEEKS', label: '4W' },
  { id: 'QUARTER', label: 'Qtr' },
  { id: 'YEAR', label: 'Year' }
];

export interface LocalDate {
  year: number;
  month: number; // 1..12
  day: number; // 1..31
}

export interface HistoryWindow {
  range: HistoryRange;
  startDate: LocalDate;
  endDate: LocalDate;
  startMs: number;
  endExclusiveMs: number;
  label: string;
  isCurrentWindow: boolean;
}

export interface HistoryBucket {
  startDate: LocalDate;
  endDate: LocalDate;
  axisLabel: string;
  periodLabel: string;
  delta: number;
  openingCount: number;
  closingCount: number;
  entryCount: number;
  /** Chronologically ordered (oldest-to-newest) logs falling within this bucket. */
  logs: EventLogDto[];
}

export interface HistoryWindowAggregation {
  window: HistoryWindow;
  openingCount: number;
  /** Individual logs inside `[window.startMs, window.endExclusiveMs)`, sorted newest-first. */
  windowLogs: EventLogDto[];
  /** Chronological (oldest-to-newest) buckets covering the window, including 0-delta buckets. */
  buckets: HistoryBucket[];
  /** Newest-first non-empty buckets for the grouped bottom event log list. */
  groupedLogRows: HistoryBucket[];
}

interface BucketSpec {
  startDate: LocalDate;
  endDate: LocalDate;
  startMs: number;
  endExclusiveMs: number;
  axisLabel: string;
  periodLabel: string;
}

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

const DAY_ABBR = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'] as const;

function pad2(n: number): string {
  return String(n).padStart(2, '0');
}

export function toLocalDate(date: Date = new Date()): LocalDate {
  return {
    year: date.getFullYear(),
    month: date.getMonth() + 1,
    day: date.getDate()
  };
}

function isLocalDate(value: LocalDate | Date): value is LocalDate {
  return !(value instanceof Date);
}

function daysInMonth(year: number, month: number): number {
  return new Date(year, month, 0).getDate();
}

export function addDays(date: LocalDate, deltaDays: number): LocalDate {
  const d = new Date(date.year, date.month - 1, date.day + deltaDays, 0, 0, 0, 0);
  return {
    year: d.getFullYear(),
    month: d.getMonth() + 1,
    day: d.getDate()
  };
}

/**
 * Mirrors java.time.LocalDate.plusMonths/minusMonths by clamping the day to the
 * target month's length.
 */
export function addMonths(date: LocalDate, deltaMonths: number): LocalDate {
  const totalMonths = date.year * 12 + (date.month - 1) + deltaMonths;
  const year = Math.floor(totalMonths / 12);
  const month = (((totalMonths % 12) + 12) % 12) + 1;
  const day = Math.min(date.day, daysInMonth(year, month));
  return { year, month, day };
}

function compareDates(a: LocalDate, b: LocalDate): number {
  if (a.year !== b.year) return a.year - b.year;
  if (a.month !== b.month) return a.month - b.month;
  return a.day - b.day;
}

function sameDate(a: LocalDate, b: LocalDate): boolean {
  return a.year === b.year && a.month === b.month && a.day === b.day;
}

export function localStartOfDayMs(date: LocalDate): number {
  return new Date(date.year, date.month - 1, date.day, 0, 0, 0, 0).getTime();
}

function dayOfWeek(date: LocalDate): number {
  return new Date(date.year, date.month - 1, date.day, 0, 0, 0, 0).getDay();
}

function formatMonthDay(date: LocalDate): string {
  return `${MONTH_ABBR[date.month - 1]} ${date.day}`;
}

function formatMonthDayYear(date: LocalDate): string {
  return `${MONTH_ABBR[date.month - 1]} ${date.day}, ${date.year}`;
}

function formatHHmm(epochMs: number): string {
  const d = new Date(epochMs);
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

function formatWindowLabel(
  range: HistoryRange,
  startDate: LocalDate,
  endDate: LocalDate,
  today: LocalDate
): string {
  switch (range) {
    case 'DAY': {
      if (sameDate(endDate, today)) {
        return `Today · ${formatMonthDayYear(endDate)}`;
      }
      if (sameDate(endDate, addDays(today, -1))) {
        return `Yesterday · ${formatMonthDayYear(endDate)}`;
      }
      return `${DAY_ABBR[dayOfWeek(endDate)]}, ${formatMonthDayYear(endDate)}`;
    }
    case 'WEEK':
    case 'FOUR_WEEKS':
    case 'QUARTER': {
      if (startDate.year === endDate.year) {
        return `${formatMonthDay(startDate)} – ${formatMonthDayYear(endDate)}`;
      }
      return `${formatMonthDayYear(startDate)} – ${formatMonthDayYear(endDate)}`;
    }
    case 'YEAR': {
      if (startDate.year === endDate.year) {
        return `${MONTH_ABBR[startDate.month - 1]} – ${MONTH_ABBR[endDate.month - 1]} ${endDate.year}`;
      }
      return `${MONTH_ABBR[startDate.month - 1]} ${startDate.year} – ${MONTH_ABBR[endDate.month - 1]} ${endDate.year}`;
    }
  }
}

/**
 * Computes the local-timezone HistoryWindow for a given range, reference date, and offset (<= 0).
 * Matches Android HistoryBucketing.kt 1:1.
 */
export function computeHistoryWindow(
  range: HistoryRange,
  today: LocalDate | Date = new Date(),
  windowOffset: number = 0
): HistoryWindow {
  const todayDate = isLocalDate(today) ? today : toLocalDate(today);
  const stepsBack = Math.max(0, -Math.trunc(windowOffset));

  let startDate: LocalDate;
  let endDate: LocalDate;

  switch (range) {
    case 'DAY': {
      const day = addDays(todayDate, -stepsBack);
      startDate = day;
      endDate = day;
      break;
    }
    case 'WEEK': {
      endDate = addDays(todayDate, -stepsBack * 7);
      startDate = addDays(endDate, -6);
      break;
    }
    case 'FOUR_WEEKS': {
      endDate = addDays(todayDate, -stepsBack * 28);
      startDate = addDays(endDate, -27);
      break;
    }
    case 'QUARTER': {
      endDate = addMonths(todayDate, -stepsBack * 3);
      startDate = addDays(addMonths(todayDate, -(stepsBack + 1) * 3), 1);
      break;
    }
    case 'YEAR': {
      const endMonth = addMonths({ year: todayDate.year, month: todayDate.month, day: 1 }, -stepsBack * 12);
      const startMonth = addMonths(endMonth, -11);
      startDate = { year: startMonth.year, month: startMonth.month, day: 1 };
      endDate =
        stepsBack === 0
          ? todayDate
          : { year: endMonth.year, month: endMonth.month, day: daysInMonth(endMonth.year, endMonth.month) };
      break;
    }
  }

  const startMs = localStartOfDayMs(startDate);
  const endExclusiveMs = localStartOfDayMs(addDays(endDate, 1));
  const label = formatWindowLabel(range, startDate, endDate, todayDate);

  return {
    range,
    startDate,
    endDate,
    startMs,
    endExclusiveMs,
    label,
    isCurrentWindow: stepsBack === 0
  };
}

function buildHourlyBucketSpecs(window: HistoryWindow): BucketSpec[] {
  const specs: BucketSpec[] = [];
  let currentMs = window.startMs;

  while (currentMs < window.endExclusiveMs) {
    const nextMsRaw = currentMs + 3_600_000;
    const nextMs = Math.min(nextMsRaw, window.endExclusiveMs);
    const axisLabel = formatHHmm(currentMs);
    const periodLabel = `${axisLabel} – ${formatHHmm(nextMsRaw)}`;
    specs.push({
      startDate: window.startDate,
      endDate: window.endDate,
      startMs: currentMs,
      endExclusiveMs: nextMs,
      axisLabel,
      periodLabel
    });
    currentMs = nextMsRaw;
  }

  return specs;
}

function buildDailyBucketSpecs(window: HistoryWindow): BucketSpec[] {
  const specs: BucketSpec[] = [];
  let day = window.startDate;

  while (compareDates(day, window.endDate) <= 0) {
    const nextDay = addDays(day, 1);
    specs.push({
      startDate: day,
      endDate: day,
      startMs: localStartOfDayMs(day),
      endExclusiveMs: localStartOfDayMs(nextDay),
      axisLabel: `${pad2(day.month)}/${pad2(day.day)}`,
      periodLabel: `${DAY_ABBR[dayOfWeek(day)]}, ${formatMonthDay(day)}`
    });
    day = nextDay;
  }

  return specs;
}

function buildSevenDayBucketSpecs(window: HistoryWindow): BucketSpec[] {
  const spans: Array<[LocalDate, LocalDate]> = [];
  let bucketEnd = window.endDate;

  while (compareDates(bucketEnd, window.startDate) >= 0) {
    const candidateStart = addDays(bucketEnd, -6);
    const bucketStart =
      compareDates(candidateStart, window.startDate) < 0 ? window.startDate : candidateStart;
    spans.push([bucketStart, bucketEnd]);
    bucketEnd = addDays(bucketStart, -1);
  }

  spans.reverse();

  return spans.map(([bucketStart, bucketEndDate]) => {
    const periodLabel = sameDate(bucketStart, bucketEndDate)
      ? formatMonthDay(bucketStart)
      : `${formatMonthDay(bucketStart)} – ${formatMonthDay(bucketEndDate)}`;
    return {
      startDate: bucketStart,
      endDate: bucketEndDate,
      startMs: localStartOfDayMs(bucketStart),
      endExclusiveMs: localStartOfDayMs(addDays(bucketEndDate, 1)),
      axisLabel: `${pad2(bucketStart.month)}/${pad2(bucketStart.day)}`,
      periodLabel
    };
  });
}

function buildMonthlyBucketSpecs(window: HistoryWindow): BucketSpec[] {
  const specs: BucketSpec[] = [];
  let currentMonth: LocalDate = { year: window.startDate.year, month: window.startDate.month, day: 1 };
  const endMonthKey = window.endDate.year * 12 + (window.endDate.month - 1);

  while (currentMonth.year * 12 + (currentMonth.month - 1) <= endMonthKey) {
    const monthFirst: LocalDate = { year: currentMonth.year, month: currentMonth.month, day: 1 };
    const monthLast: LocalDate = {
      year: currentMonth.year,
      month: currentMonth.month,
      day: daysInMonth(currentMonth.year, currentMonth.month)
    };
    const bucketStart =
      compareDates(monthFirst, window.startDate) < 0 ? window.startDate : monthFirst;
    const bucketEnd =
      compareDates(monthLast, window.endDate) > 0 ? window.endDate : monthLast;

    specs.push({
      startDate: bucketStart,
      endDate: bucketEnd,
      startMs: localStartOfDayMs(bucketStart),
      endExclusiveMs: localStartOfDayMs(addDays(bucketEnd, 1)),
      axisLabel: MONTH_ABBR[currentMonth.month - 1],
      periodLabel: `${MONTH_ABBR[currentMonth.month - 1]} ${currentMonth.year}`
    });

    currentMonth = addMonths(currentMonth, 1);
  }

  return specs;
}

function buildBucketSpecs(window: HistoryWindow): BucketSpec[] {
  switch (window.range) {
    case 'DAY':
      return buildHourlyBucketSpecs(window);
    case 'WEEK':
      return buildDailyBucketSpecs(window);
    case 'FOUR_WEEKS':
    case 'QUARTER':
      return buildSevenDayBucketSpecs(window);
    case 'YEAR':
      return buildMonthlyBucketSpecs(window);
  }
}

/**
 * Returns the cumulative count from the last log strictly before `date`'s local midnight
 * when ordered by `(timestampMs, seq, id)`, or `0` if no such log exists.
 * Matches Android HistoryBucketing.kt `closingCountBefore` 1:1.
 */
export function closingCountBefore(
  date: LocalDate,
  allLogs: EventLogDto[]
): number {
  if (allLogs.length === 0) return 0;
  const cutoffMs = localStartOfDayMs(date);
  let best: EventLogDto | null = null;
  for (const log of allLogs) {
    if (log.timestampMs >= cutoffMs) continue;
    if (
      best === null ||
      log.timestampMs > best.timestampMs ||
      (log.timestampMs === best.timestampMs &&
        (log.seq > best.seq ||
          (log.seq === best.seq && log.id.localeCompare(best.id) > 0)))
    ) {
      best = log;
    }
  }
  return best?.resultingCount ?? 0;
}

/**
 * Filters, sorts, and buckets logs for the given HistoryWindow.
 * Matches Android HistoryBucketing.kt 1:1.
 */
export function aggregateHistoryWindow(
  allLogs: EventLogDto[],
  window: HistoryWindow
): HistoryWindowAggregation {
  const sortedAsc = [...allLogs].sort(
    (a, b) => a.timestampMs - b.timestampMs || a.seq - b.seq || a.id.localeCompare(b.id)
  );

  const openingCount = closingCountBefore(window.startDate, allLogs);

  const windowLogsAsc = sortedAsc.filter(
    (log) => log.timestampMs >= window.startMs && log.timestampMs < window.endExclusiveMs
  );
  const windowLogs = [...windowLogsAsc].reverse();

  const bucketSpecs = buildBucketSpecs(window);
  let logIndex = 0;
  let runningCount = openingCount;

  const buckets: HistoryBucket[] = bucketSpecs.map((spec) => {
    const bucketLogs: EventLogDto[] = [];
    while (
      logIndex < windowLogsAsc.length &&
      windowLogsAsc[logIndex].timestampMs < spec.endExclusiveMs
    ) {
      bucketLogs.push(windowLogsAsc[logIndex]);
      logIndex++;
    }

    const delta = bucketLogs.reduce((sum, item) => sum + item.amountChanged, 0);
    const bucketOpening = runningCount;
    const bucketClosing =
      bucketLogs.length > 0 ? bucketLogs[bucketLogs.length - 1].resultingCount : runningCount;
    runningCount = bucketClosing;

    return {
      startDate: spec.startDate,
      endDate: spec.endDate,
      axisLabel: spec.axisLabel,
      periodLabel: spec.periodLabel,
      delta,
      openingCount: bucketOpening,
      closingCount: bucketClosing,
      entryCount: bucketLogs.length,
      logs: bucketLogs
    };
  });

  const groupedLogRows = buckets.filter((b) => b.entryCount > 0).reverse();

  return {
    window,
    openingCount,
    windowLogs,
    buckets,
    groupedLogRows
  };
}
