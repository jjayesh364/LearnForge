import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export type MetricAccent = 'default' | 'lavender' | 'mustard' | 'success' | 'danger';

const ACCENT_TOP: Record<MetricAccent, string> = {
  default: 'border-t-sand-strong',
  lavender: 'border-t-2 border-t-lavender',
  mustard: 'border-t-2 border-t-mustard',
  success: 'border-t-2 border-t-olive',
  danger: 'border-t-2 border-t-terracotta',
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
        'rounded-card border border-sand-line bg-cream p-4',
        ACCENT_TOP[accent],
        className,
      )}
    >
      <div className="flex items-start justify-between gap-2">
        <p className="text-xs font-medium text-charcoal-muted">{label}</p>
        {icon ? (
          <span className="text-charcoal-subtle" aria-hidden="true">
            {icon}
          </span>
        ) : null}
      </div>
      <p className="mt-2 font-display text-2xl font-bold tracking-tight text-charcoal tabular-nums">
        {value}
      </p>
      {hint ? <p className="mt-1 text-xs text-charcoal-subtle">{hint}</p> : null}
    </div>
  );
}