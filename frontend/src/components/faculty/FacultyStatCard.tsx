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
    card: 'bg-gradient-to-br from-[#F4EEFB] to-[#FAF6FE] border-[#DFD2F2]',
    iconWrap: 'bg-[#E8DDF8] text-lavender-deep',
  },
  mustard: {
    card: 'bg-gradient-to-br from-[#FFF6DC] to-[#FFFBEB] border-[#F0DFAA]',
    iconWrap: 'bg-[#FFEAB0] text-[#9A6B00]',
  },
  purple: {
    card: 'bg-gradient-to-br from-[#EFE9FA] to-[#F9F6FE] border-[#D9CBEF]',
    iconWrap: 'bg-[#E1D4F7] text-lavender-deep',
  },
  olive: {
    card: 'bg-gradient-to-br from-[#FAF3E0] to-[#FFFDF6] border-[#E7DEC4]',
    iconWrap: 'bg-[#EFE6CB] text-[#8F6500]',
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
        'group relative flex h-full flex-col justify-between rounded-2xl border p-4 transition-all duration-200 hover:-translate-y-0.5 hover:shadow-sm',
        styles.card,
        className,
      )}
    >
      <div className="flex items-start justify-between gap-2">
        <div className="flex items-center gap-3">
          <div
            aria-hidden="true"
            className={cn(
              'flex h-11 w-11 shrink-0 items-center justify-center rounded-xl transition-transform duration-200 group-hover:scale-105',
              styles.iconWrap,
            )}
          >
            {icon}
          </div>
          <div>
            <p className="font-display text-2xl font-extrabold leading-none tracking-tight text-charcoal-ink">
              {value === null ? unavailableLabel : <AnimatedCounter value={value} />}
            </p>
            <p className="mt-1 text-sm font-semibold text-charcoal">{title}</p>
          </div>
        </div>
        {to ? (
          <ArrowUpRight
            className="h-4 w-4 shrink-0 text-charcoal-muted transition-transform duration-200 group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-charcoal"
            aria-hidden="true"
          />
        ) : null}
      </div>
      <p className="mt-2.5 text-xs text-charcoal-muted">{description}</p>
    </div>
  );

  if (to) {
    return (
      <Link
        to={to}
        className="block rounded-2xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-charcoal"
      >
        {inner}
      </Link>
    );
  }
  return inner;
}
