import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export type PillTone = 'neutral' | 'charcoal' | 'lavender' | 'mustard' | 'success' | 'danger';

const TONE_CLASSES: Record<PillTone, string> = {
  neutral: 'bg-[var(--soft)] text-[var(--muted)] border border-[var(--line)]',
  charcoal: 'bg-[var(--accent)] text-[var(--accent-ink)] border border-[var(--accent)]',
  lavender: 'bg-[var(--lav)] text-[var(--lav-ink)] border border-transparent',
  mustard: 'bg-[var(--sand)] text-[var(--sand-ink)] border border-transparent',
  success: 'bg-[var(--mint)] text-[var(--mint-ink)] border border-transparent',
  danger: 'bg-[var(--rose)] text-[var(--rose-ink)] border border-transparent',
};

const DOT_CLASSES: Record<PillTone, string> = {
  neutral: 'bg-[var(--muted)]',
  charcoal: 'bg-[var(--accent-ink)]',
  lavender: 'bg-[var(--purple)]',
  mustard: 'bg-[var(--sand-ink)]',
  success: 'bg-[var(--mint-ink)]',
  danger: 'bg-[var(--rose-ink)]',
};

export interface StatusPillProps {
  label: ReactNode;
  tone?: PillTone;
  withDot?: boolean;
  icon?: ReactNode;
  className?: string;
}

export function StatusPill({
  label,
  tone = 'neutral',
  withDot = false,
  icon,
  className,
}: StatusPillProps) {
  return (
    <span
      className={cn(
        'inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-[10px] font-semibold leading-4 whitespace-nowrap',
        TONE_CLASSES[tone],
        className,
      )}
    >
      {icon ? (
        <span className="inline-flex shrink-0" aria-hidden="true">
          {icon}
        </span>
      ) : withDot ? (
        <span className={cn('h-1.5 w-1.5 shrink-0 rounded-full', DOT_CLASSES[tone])} aria-hidden="true" />
      ) : null}
      <span>{label}</span>
    </span>
  );
}
