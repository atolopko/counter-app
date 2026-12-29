import { useEffect, useRef, useState } from 'react';

export function AnimatedCounterValue({
  count,
  prefix = '',
  className = ''
}: {
  count: number;
  prefix?: string;
  className?: string;
}) {
  const prevCountRef = useRef<number>(count);
  const [animState, setAnimState] = useState<{
    key: number;
    direction: 'up' | 'down' | null;
  }>({ key: 0, direction: null });

  useEffect(() => {
    const prev = prevCountRef.current;
    if (count !== prev) {
      const direction = count > prev ? 'up' : 'down';
      prevCountRef.current = count;
      setAnimState((s) => ({ key: s.key + 1, direction }));
    }
  }, [count]);

  const animClass =
    animState.direction === 'up'
      ? 'animate-counter-up'
      : animState.direction === 'down'
        ? 'animate-counter-down'
        : '';

  return (
    <span
      key={animState.key}
      className={`inline-block tabular-nums ${animClass} ${className}`.trim()}
    >
      {prefix}
      {count}
    </span>
  );
}
