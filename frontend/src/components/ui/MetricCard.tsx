import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export type MetricAccent = 'default' | 'lavender' | 'mustard' | 'success' | 'danger';

const ICON_ACCENT: Record<MetricAccent, string> = {
  default: 'bg-[var(--lav)] text-[var(--purple)]',
  lavender: 'bg-[var(--lav)] text-[var(--purple)]',
  mustard: 'bg-[var(--sand)] text-[var(--sand-ink)]',
  success: 'bg-[var(--mint)] text-[var(--mint-ink)]',
  danger: 'bg-[var(--rose)] text-[var(--rose-ink)]',
};

export interface MetricCardProps {
  label: string;
  value: ReactNode;
  hint?: string;
  icon?: ReactNode;
  accent?: MetricAccent;
  className?: string;
}

export function MetricCard({
  label,
  value,
  hint,
  icon,
  accent = 'default',
  className,
}: MetricCardProps) {
  return (
    <div
      className={cn(
        'flex items-center gap-3 rounded-[11px] border border-[var(--line)] bg-[var(--paper)] p-4 min-w-0',
        className,
      )}
    >
      {icon ? (
        <div
          className={cn(
            'flex h-[42px] w-[42px] shrink-0 items-center justify-center rounded-[11px]',
            ICON_ACCENT[accent],
          )}
          aria-hidden="true"
        >
          {icon}
        </div>
      ) : null}
      <div className="min-w-0">
        <p className="truncate text-[11px] font-medium text-[var(--muted)]">{label}</p>
        <p className="mt-0.5 font-display text-[23px] font-bold leading-tight tracking-tight text-[var(--ink)] tabular-nums">
          {value}
        </p>
        {hint ? <p className="mt-0.5 truncate text-[10px] text-[var(--muted)]">{hint}</p> : null}
      </div>
    </div>
  );
}
