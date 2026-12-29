import { useEffect, useId, useMemo, useRef, useState } from 'react';
import {
  CHART_MODE_OPTIONS,
  computeNonOverlappingPillTops,
  computeXAxisLabelIndices,
  computeYAxisScale,
  filterVisibleGoalLines,
  type ChartBucketPoint,
  type ChartGoalLine,
  type ChartMode
} from '../lib/historyChart';

const INTEGER_FORMAT = new Intl.NumberFormat();

function formatSigned(value: number): string {
  const formatted = INTEGER_FORMAT.format(value);
  return value > 0 ? `+${formatted}` : formatted;
}

function buildRoundedBarPath(
  left: number,
  top: number,
  right: number,
  bottom: number,
  radius: number,
  roundTop: boolean
): string {
  const width = Math.max(0, right - left);
  const height = Math.max(0, bottom - top);
  const r = Math.min(radius, width / 2, height / 2);
  if (r <= 0) {
    return `M ${left} ${top} H ${right} V ${bottom} H ${left} Z`;
  }
  if (roundTop) {
    return [
      `M ${left} ${bottom}`,
      `V ${top + r}`,
      `Q ${left} ${top} ${left + r} ${top}`,
      `H ${right - r}`,
      `Q ${right} ${top} ${right} ${top + r}`,
      `V ${bottom}`,
      'Z'
    ].join(' ');
  }
  return [
    `M ${left} ${top}`,
    `H ${right}`,
    `V ${bottom - r}`,
    `Q ${right} ${bottom} ${right - r} ${bottom}`,
    `H ${left + r}`,
    `Q ${left} ${bottom} ${left} ${bottom - r}`,
    'Z'
  ].join(' ');
}

export function HistoryChart({
  points,
  mode,
  onModeChange,
  openingCount = 0,
  goalLines = []
}: {
  points: ChartBucketPoint[];
  mode: ChartMode;
  onModeChange: (mode: ChartMode) => void;
  openingCount?: number;
  goalLines?: ChartGoalLine[];
}) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [chartWidth, setChartWidth] = useState(560);
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const gradientId = useId();

  useEffect(() => {
    const el = containerRef.current;
    if (!el || typeof ResizeObserver === 'undefined') return;
    const observer = new ResizeObserver((entries) => {
      const width = entries[0]?.contentRect.width;
      if (width && width > 0) {
        setChartWidth(Math.round(width));
      }
    });
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    setActiveIndex(null);
  }, [points, mode]);

  const values = useMemo(
    () =>
      mode === 'DELTA'
        ? points.map((p) => p.delta)
        : points.map((p) => p.cumulative),
    [points, mode]
  );

  const primaryGoalValues = useMemo(
    () => goalLines.filter((g) => g.isPrimary).map((g) => g.value),
    [goalLines]
  );

  const scale = useMemo(
    () => computeYAxisScale(values, mode, openingCount, primaryGoalValues),
    [values, mode, openingCount, primaryGoalValues]
  );

  const visibleGoals = useMemo(
    () => filterVisibleGoalLines(goalLines, scale),
    [goalLines, scale]
  );

  const svgHeight = 200;
  const maxTickChars = useMemo(
    () =>
      Math.max(
        1,
        ...scale.ticks.map((t) => INTEGER_FORMAT.format(t).length)
      ),
    [scale.ticks]
  );
  const maxYLabelWidth = maxTickChars * 6.5 + 2;
  const yLabelGap = 8;
  const plotLeft = maxYLabelWidth + yLabelGap;
  const rightPadding = 8;
  const topPadding = 10;
  const bottomPadding = 22;
  const plotWidth = Math.max(1, chartWidth - plotLeft - rightPadding);
  const plotHeight = Math.max(1, svgHeight - topPadding - bottomPadding);
  const plotRight = plotLeft + plotWidth;
  const plotTop = topPadding;
  const plotBottom = plotTop + plotHeight;

  const ySpan = Math.max(1, scale.maxY - scale.minY);
  const yForValue = (value: number): number => {
    const fraction = Math.min(1, Math.max(0, (value - scale.minY) / ySpan));
    return plotBottom - fraction * plotHeight;
  };

  const xForIndex = (index: number): number => {
    if (points.length <= 1) {
      return plotLeft + plotWidth / 2;
    }
    if (mode === 'DELTA') {
      const slotWidth = plotWidth / points.length;
      return plotLeft + (index + 0.5) * slotWidth;
    }
    return plotLeft + (index / (points.length - 1)) * plotWidth;
  };

  const zeroInRange = 0 >= scale.minY && 0 <= scale.maxY;
  const baselineY = zeroInRange
    ? yForValue(0)
    : scale.minY > 0
      ? plotBottom
      : plotTop;

  const maxXLabelChars = Math.max(
    5,
    ...points.map((p) => p.label.length)
  );
  const minLabelStep = maxXLabelChars * 6 + 12;
  const maxLabels = Math.min(
    7,
    Math.max(2, Math.floor(plotWidth / minLabelStep))
  );
  const visibleXIndices = useMemo(
    () => computeXAxisLabelIndices(points.length, maxLabels),
    [points.length, maxLabels]
  );

  const pillLayout = useMemo(() => {
    if (visibleGoals.length === 0) return [];
    const pillPadH = 5;
    const pillHeight = 16;
    const pillMinGap = 2;
    const prepared = visibleGoals.map((goal) => {
      const goalY = yForValue(goal.value);
      const text = goal.label || INTEGER_FORMAT.format(goal.value);
      const pillWidth = text.length * 6.2 + pillPadH * 2;
      const desiredTop = Math.min(
        Math.max(plotTop, plotBottom - pillHeight),
        Math.max(plotTop, goalY - pillHeight / 2)
      );
      return { goal, goalY, text, pillWidth, pillHeight, desiredTop };
    });
    const placedTops = computeNonOverlappingPillTops(
      prepared.map((p) => p.desiredTop),
      prepared.map((p) => p.pillHeight),
      plotTop,
      plotBottom,
      pillMinGap
    );
    return prepared.map((p, idx) => ({
      ...p,
      pillTop: placedTops[idx],
      pillLeft: Math.max(plotLeft, plotRight - p.pillWidth - 2)
    }));
  }, [visibleGoals, plotTop, plotBottom, plotLeft, plotRight, scale.minY, ySpan, plotHeight]);

  const activePoint = activeIndex !== null ? points[activeIndex] ?? null : null;
  const activeX = activeIndex !== null ? xForIndex(activeIndex) : 0;
  const activeValue =
    activePoint === null
      ? 0
      : mode === 'DELTA'
        ? activePoint.delta
        : activePoint.cumulative;

  return (
    <div ref={containerRef} className="w-full space-y-2">
      <div className="flex justify-center">
        <div
          role="tablist"
          aria-label="Chart mode"
          className="grid grid-cols-2 w-48 rounded-xl bg-[var(--m3-surface-elevated)] p-1 border border-[var(--m3-outline-variant)]/40"
        >
          {CHART_MODE_OPTIONS.map((option) => {
            const selected = option.id === mode;
            return (
              <button
                key={option.id}
                type="button"
                role="tab"
                aria-selected={selected}
                onClick={() => onModeChange(option.id)}
                className={`py-1 px-2 rounded-lg text-xs font-semibold transition cursor-pointer focus:outline-none focus:ring-2 focus:ring-[var(--m3-primary)] ${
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
      </div>

      {points.length === 0 ? (
        <div className="h-[200px] flex items-center justify-center text-sm text-[var(--m3-on-surface-variant)]">
          No data for this period
        </div>
      ) : (
        <div className="relative">
          {visibleGoals.length > 0 && (
            <div className="flex flex-wrap justify-end gap-x-3 gap-y-1 mb-1">
              {visibleGoals.map((goal) => (
                <div
                  key={`${goal.label}-${goal.value}`}
                  className="flex items-center gap-1.5 text-[11px] font-medium tabular-nums"
                  style={{ color: goal.colorVar }}
                >
                  <span
                    className="inline-block w-2.5 h-0.5 rounded-full"
                    style={{ backgroundColor: goal.colorVar }}
                  />
                  <span>
                    {goal.label}: {INTEGER_FORMAT.format(goal.value)}
                  </span>
                </div>
              ))}
            </div>
          )}

          <div
            className="relative"
            onMouseLeave={() => setActiveIndex(null)}
          >
            {activePoint !== null && (
              <div
                role="status"
                aria-live="polite"
                className="pointer-events-none absolute -top-1 z-10 -translate-x-1/2 rounded-lg bg-[var(--m3-surface-elevated)] border border-[var(--m3-outline-variant)]/70 px-2.5 py-1 shadow-sm text-[11px] whitespace-nowrap"
                style={{
                  left: `${Math.min(
                    Math.max(activeX, 56),
                    chartWidth - 56
                  )}px`
                }}
              >
                <span className="font-semibold text-[var(--m3-on-surface)]">
                  {activePoint.periodLabel ?? activePoint.label}
                </span>
                <span className="mx-1.5 text-[var(--m3-on-surface-variant)]">·</span>
                <span className="font-semibold tabular-nums text-[var(--m3-primary)]">
                  {mode === 'DELTA'
                    ? `Added ${formatSigned(activeValue)}`
                    : `Total ${INTEGER_FORMAT.format(activeValue)}`}
                </span>
              </div>
            )}

            <svg
              width={chartWidth}
              height={svgHeight}
              viewBox={`0 0 ${chartWidth} ${svgHeight}`}
              className="block w-full select-none overflow-visible"
              role="img"
              aria-label={
                mode === 'DELTA'
                  ? 'Added counts bar chart'
                  : 'Cumulative total line chart'
              }
            >
              <defs>
                <linearGradient id={gradientId} x1="0" y1="0" x2="0" y2="1">
                  <stop
                    offset="0%"
                    stopColor="var(--m3-primary)"
                    stopOpacity={0.22}
                  />
                  <stop
                    offset="100%"
                    stopColor="var(--m3-primary)"
                    stopOpacity={0.02}
                  />
                </linearGradient>
              </defs>

              {/* 1. Horizontal gridlines & Y-axis labels */}
              {scale.ticks.map((tick) => {
                const y = yForValue(tick);
                return (
                  <g key={tick}>
                    <line
                      x1={plotLeft}
                      y1={y}
                      x2={plotRight}
                      y2={y}
                      stroke="var(--m3-outline-variant)"
                      strokeOpacity={0.6}
                      strokeWidth={1}
                    />
                    <text
                      x={plotLeft - yLabelGap}
                      y={y}
                      textAnchor="end"
                      dominantBaseline="central"
                      fontSize={10}
                      fill="var(--m3-on-surface-variant)"
                      className="tabular-nums"
                    >
                      {INTEGER_FORMAT.format(tick)}
                    </text>
                  </g>
                );
              })}

              {/* 2. Baseline */}
              {(zeroInRange || mode === 'DELTA') && (
                <line
                  x1={plotLeft}
                  y1={baselineY}
                  x2={plotRight}
                  y2={baselineY}
                  stroke="var(--m3-outline)"
                  strokeWidth={1.25}
                />
              )}

              {/* 3. Primary data series */}
              {mode === 'DELTA' ? (
                points.map((point, index) => {
                  const delta = point.delta;
                  if (zeroInRange && delta === 0) {
                    return null;
                  }
                  const slotWidth = plotWidth / points.length;
                  const maxAllowedWidth = Math.max(
                    2,
                    slotWidth - Math.min(2, slotWidth * 0.25)
                  );
                  const barWidth = Math.min(
                    maxAllowedWidth,
                    Math.min(32, Math.max(2, slotWidth * 0.65))
                  );
                  const cornerRadius = Math.min(4, barWidth / 2);
                  const minVisibleHeight = 2;
                  const centerX = xForIndex(index);
                  const left = centerX - barWidth / 2;
                  const right = centerX + barWidth / 2;
                  const valueY = yForValue(delta);

                  if (delta >= 0) {
                    const rawHeight = Math.max(0, baselineY - valueY);
                    const height = Math.max(rawHeight, minVisibleHeight);
                    const top = Math.max(plotTop, baselineY - height);
                    const d = buildRoundedBarPath(
                      left,
                      top,
                      right,
                      baselineY,
                      cornerRadius,
                      true
                    );
                    return (
                      <path
                        key={index}
                        d={d}
                        fill="var(--m3-primary)"
                        opacity={
                          activeIndex === null || activeIndex === index ? 1 : 0.6
                        }
                      />
                    );
                  }

                  const rawHeight = Math.max(0, valueY - baselineY);
                  const height = Math.max(rawHeight, minVisibleHeight);
                  const bottom = Math.min(plotBottom, baselineY + height);
                  const d = buildRoundedBarPath(
                    left,
                    baselineY,
                    right,
                    bottom,
                    cornerRadius,
                    false
                  );
                  return (
                    <path
                      key={index}
                      d={d}
                      fill="var(--m3-error)"
                      opacity={
                        activeIndex === null || activeIndex === index ? 1 : 0.6
                      }
                    />
                  );
                })
              ) : (
                <>
                  {points.length >= 2 && (
                    <>
                      <path
                        d={[
                          `M ${xForIndex(0)} ${plotBottom}`,
                          ...points.map(
                            (p, idx) =>
                              `L ${xForIndex(idx)} ${yForValue(p.cumulative)}`
                          ),
                          `L ${xForIndex(points.length - 1)} ${plotBottom}`,
                          'Z'
                        ].join(' ')}
                        fill={`url(#${gradientId})`}
                      />
                      <path
                        d={points
                          .map(
                            (p, idx) =>
                              `${idx === 0 ? 'M' : 'L'} ${xForIndex(idx)} ${yForValue(p.cumulative)}`
                          )
                          .join(' ')}
                        fill="none"
                        stroke="var(--m3-primary)"
                        strokeWidth={2.5}
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      />
                    </>
                  )}
                  {(points.length <= 16 || activeIndex !== null) &&
                    points.map((point, idx) => {
                      const showDot = points.length <= 16 || activeIndex === idx;
                      if (!showDot) return null;
                      const cx = xForIndex(idx);
                      const cy = yForValue(point.cumulative);
                      const isActive = activeIndex === idx;
                      return (
                        <g key={idx}>
                          <circle
                            cx={cx}
                            cy={cy}
                            r={isActive ? 6 : 4.5}
                            fill="var(--m3-surface)"
                          />
                          <circle
                            cx={cx}
                            cy={cy}
                            r={isActive ? 4 : 3}
                            fill="var(--m3-primary)"
                          />
                        </g>
                      );
                    })}
                </>
              )}

              {/* 4. Goal reference lines & non-overlapping right-edge pills */}
              {pillLayout.map(({ goal, goalY, text, pillWidth, pillHeight, pillTop, pillLeft }) => (
                <g key={`${goal.label}-${goal.value}`}>
                  <line
                    x1={plotLeft}
                    y1={goalY}
                    x2={plotRight}
                    y2={goalY}
                    stroke={goal.colorVar}
                    strokeWidth={1.5}
                    strokeDasharray="6 4"
                  />
                  <rect
                    x={pillLeft}
                    y={pillTop}
                    width={pillWidth}
                    height={pillHeight}
                    rx={4}
                    fill="var(--m3-surface)"
                    fillOpacity={0.9}
                  />
                  <text
                    x={pillLeft + pillWidth / 2}
                    y={pillTop + pillHeight / 2}
                    textAnchor="middle"
                    dominantBaseline="central"
                    fontSize={10}
                    fontWeight={500}
                    fill={goal.colorVar}
                  >
                    {text}
                  </text>
                </g>
              ))}

              {/* 5. Thinned X-axis labels */}
              {visibleXIndices.map((index) => {
                const centerX = xForIndex(index);
                const textAnchor =
                  index === 0 && points.length > 1 && mode === 'CUMULATIVE'
                    ? 'start'
                    : index === points.length - 1 &&
                        points.length > 1 &&
                        mode === 'CUMULATIVE'
                      ? 'end'
                      : 'middle';
                return (
                  <text
                    key={index}
                    x={centerX}
                    y={plotBottom + 14}
                    textAnchor={textAnchor}
                    fontSize={10}
                    fill="var(--m3-on-surface-variant)"
                    className="tabular-nums"
                  >
                    {points[index].label}
                  </text>
                );
              })}

              {/* 6. Accessible hover/focus hit targets */}
              {points.map((point, index) => {
                const slotWidth = plotWidth / points.length;
                const x =
                  mode === 'DELTA'
                    ? plotLeft + index * slotWidth
                    : index === 0
                      ? plotLeft
                      : (xForIndex(index - 1) + xForIndex(index)) / 2;
                const nextX =
                  mode === 'DELTA'
                    ? plotLeft + (index + 1) * slotWidth
                    : index === points.length - 1
                      ? plotRight
                      : (xForIndex(index) + xForIndex(index + 1)) / 2;
                const width = Math.max(1, nextX - x);
                const val =
                  mode === 'DELTA'
                    ? `Added ${formatSigned(point.delta)}`
                    : `Total ${INTEGER_FORMAT.format(point.cumulative)}`;
                return (
                  <rect
                    key={index}
                    x={x}
                    y={plotTop}
                    width={width}
                    height={plotHeight}
                    fill="transparent"
                    tabIndex={0}
                    aria-label={`${point.periodLabel ?? point.label}: ${val}`}
                    className="cursor-pointer focus:outline-none"
                    onMouseEnter={() => setActiveIndex(index)}
                    onFocus={() => setActiveIndex(index)}
                    onBlur={() => setActiveIndex(null)}
                    onClick={() =>
                      setActiveIndex((prev) => (prev === index ? null : index))
                    }
                  />
                );
              })}
            </svg>
          </div>
        </div>
      )}
    </div>
  );
}
