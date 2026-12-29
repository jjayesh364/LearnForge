import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import { ArrowUpRight } from 'lucide-react';
import { cn } from '../../lib/cn';
import { AnimatedCounter } from './AnimatedCounter';

export type FacultyStatTone = 'lavender' | 'mustard' | 'purple' | 'olive';

export interface FacultyStatCardProps {
  title: string;
  value: number | null;
  description: string;
  icon: ReactNode;
  tone?: FacultyStatTone;
  to?: string;
  unavailableLabel?: string;
  className?: string;
}

const TONE_MAP: Record<FacultyStatTone, { card: string; iconWrap: string }> = {
  lavender: {
    card: 'bg-[var(--paper)] border-[var(--line)]',
    iconWrap: 'bg-[var(--lav)] text-[var(--purple)]',
  },
  mustard: {
    card: 'bg-[var(--paper)] border-[var(--line)]',
    iconWrap: 'bg-[var(--sand)] text-[var(--sand-ink)]',
  },
  purple: {
    card: 'bg-[var(--paper)] border-[var(--line)]',
    iconWrap: 'bg-[var(--lav)] text-[var(--purple-deep)]',
  },
  olive: {
    card: 'bg-[var(--paper)] border-[var(--line)]',
    iconWrap: 'bg-[var(--mint)] text-[var(--mint-ink)]',
  },
};

export function FacultyStatCard({
  title,
  value,
  description,
  icon,
  tone = 'lavender',
  to,
  unavailableLabel = '—',
  className,
}: FacultyStatCardProps) {
  const styles = TONE_MAP[tone];

  const inner = (
    <div
      className={cn(
        'group relative flex h-full min-w-0 flex-col justify-between overflow-hidden rounded-[12px] border p-4 transition-all duration-200 hover:-translate-y-0.5 hover:shadow-sm',
        styles.card,
        className,
      )}
    >
      <div className="flex min-w-0 items-start justify-between gap-2">
        <div className="flex min-w-0 items-center gap-3">
          <div
            aria-hidden="true"
            className={cn(
              'flex h-11 w-11 shrink-0 items-center justify-center rounded-[11px] transition-transform duration-200 group-hover:scale-105',
              styles.iconWrap,
            )}
          >
            {icon}
          </div>
          <div className="min-w-0">
            <p className="font-display text-2xl font-extrabold leading-none tracking-tight text-[var(--ink)]">
              {value === null ? unavailableLabel : <AnimatedCounter value={value} />}
            </p>
            <p className="mt-1 truncate text-xs font-semibold text-[var(--ink)]">{title}</p>
          </div>
        </div>
        {to ? (
          <ArrowUpRight
            className="h-4 w-4 shrink-0 text-[var(--muted)] transition-transform duration-200 group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-[var(--ink)]"
            aria-hidden="true"
          />
        ) : null}
      </div>
      <p className="mt-2.5 truncate text-[11px] text-[var(--muted)]">{description}</p>
    </div>
  );

  if (to) {
    return (
      <Link
        to={to}
        className="block min-w-0 rounded-[12px] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[var(--purple)]"
      >
        {inner}
      </Link>
    );
  }
  return inner;
}
