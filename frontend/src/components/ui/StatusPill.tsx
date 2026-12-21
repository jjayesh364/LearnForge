import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export type PillTone = 'neutral' | 'charcoal' | 'lavender' | 'mustard' | 'success' | 'danger';

const TONE_CLASSES: Record<PillTone, string> = {
  neutral: 'border-sand-strong bg-cream text-charcoal-muted',
  charcoal: 'border-charcoal bg-charcoal text-cream',
  lavender: 'border-lavender-border bg-lavender-tint text-lavender-deep',
  mustard: 'border-mustard-deep bg-mustard-tint text-charcoal',
  success: 'border-olive-border bg-olive-tint text-olive',
  danger: 'border-terracotta-border bg-terracotta-tint text-terracotta',
};

const DOT_CLASSES: Record<PillTone, string> = {
  neutral: 'bg-charcoal-subtle',
  charcoal: 'bg-cream',
  lavender: 'bg-lavender',
  mustard: 'bg-mustard',
  success: 'bg-olive',
  danger: 'bg-terracotta',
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
        'inline-flex items-center gap-1.5 rounded-control border px-2 py-0.5 font-mono text-[11px] font-semibold leading-5 whitespace-nowrap',
        TONE_CLASSES[tone],
        className,
      )}
    >
      {icon ? (
        <span className="inline-flex shrink-0" aria-hidden="true">
          {icon}
        </span>
      ) : withDot ? (
        <span className={cn('h-2 w-2 shrink-0 rounded-full', DOT_CLASSES[tone])} aria-hidden="true" />
      ) : null}
      <span>{label}</span>
    </span>
  );
}