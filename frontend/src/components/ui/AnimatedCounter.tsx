import { useEffect, useState } from 'react';

export interface AnimatedCounterProps {
  value: number;
  durationMs?: number;
  suffix?: string;
}

/**
 * Smoothly animates a numeric counter from 0 to target value.
 * Respects prefers-reduced-motion and renders immediately in tests/reduced motion.
 */
export function AnimatedCounter({ value, durationMs = 450, suffix = '' }: AnimatedCounterProps) {
  const [display, setDisplay] = useState<number>(value);

  useEffect(() => {
    if (
      typeof window === 'undefined' ||
      typeof window.requestAnimationFrame !== 'function' ||
      window.matchMedia?.('(prefers-reduced-motion: reduce)').matches ||
      value <= 0
    ) {
      setDisplay(value);
      return;
    }

    let rafId = 0;
    const start = performance.now();
    const tick = (now: number) => {
      const elapsed = now - start;
      const progress = Math.min(1, elapsed / durationMs);
      const eased = 1 - Math.pow(1 - progress, 3);
      setDisplay(Math.round(eased * value));
      if (progress < 1) {
        rafId = window.requestAnimationFrame(tick);
      }
    };
    setDisplay(0);
    rafId = window.requestAnimationFrame(tick);
    return () => window.cancelAnimationFrame(rafId);
  }, [value, durationMs]);

  return (
    <span>
      {display.toLocaleString()}
      {suffix}
    </span>
  );
}
