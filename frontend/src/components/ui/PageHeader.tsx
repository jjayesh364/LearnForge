import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export interface PageHeaderProps {
  eyebrow?: string;
  title: string;
  description?: string;
  actions?: ReactNode;
  className?: string;
}

export function PageHeader({
  eyebrow,
  title,
  description,
  actions,
  className,
}: PageHeaderProps) {
  return (
    <div
      className={cn(
        'flex flex-wrap items-center justify-between gap-4 pb-1',
        className,
      )}
    >
      <div className="min-w-0">
        {eyebrow ? (
          <p className="mb-1 font-mono text-[10px] font-semibold uppercase tracking-[0.1em] text-[var(--purple-deep)]">
            {eyebrow}
          </p>
        ) : null}
        <h1 className="font-display text-[26px] font-semibold tracking-[-0.02em] leading-[1.15] text-[var(--ink)] sm:text-[29px]">
          {title}
        </h1>
        {description ? (
          <p className="mt-1 max-w-[68ch] text-xs leading-relaxed text-[var(--muted)]">
            {description}
          </p>
        ) : null}
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2.5">{actions}</div> : null}
    </div>
  );
}
