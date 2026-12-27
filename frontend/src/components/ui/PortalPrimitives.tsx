import type { ReactNode } from 'react';
import { ChevronDown, Search } from 'lucide-react';
import { cn } from '../../lib/cn';

export interface SectionHeaderProps {
  title: string;
  description?: string;
  action?: ReactNode;
  className?: string;
}

export function SectionHeader({
  title,
  description,
  action,
  className,
}: SectionHeaderProps) {
  return (
    <div className={cn('flex flex-wrap items-center justify-between gap-3', className)}>
      <div>
        <h2 className="font-display text-lg font-bold tracking-tight text-charcoal sm:text-xl">
          {title}
        </h2>
        {description ? <p className="mt-0.5 text-sm text-charcoal-muted">{description}</p> : null}
      </div>
      {action ? <div className="shrink-0">{action}</div> : null}
    </div>
  );
}

export interface SearchBarProps {
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  ariaLabel?: string;
  rightSlot?: ReactNode;
  className?: string;
}

export function SearchBar({
  value,
  onChange,
  placeholder = 'Search...',
  ariaLabel = 'Search',
  rightSlot,
  className,
}: SearchBarProps) {
  return (
    <div className={cn('flex flex-wrap items-center gap-3', className)}>
      <div className="relative min-w-[220px] flex-1">
        <Search
          className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-charcoal-subtle"
          aria-hidden="true"
        />
        <input
          type="search"
          value={value}
          onChange={(e) => onChange(e.target.value)}
          placeholder={placeholder}
          aria-label={ariaLabel}
          className="w-full rounded-xl border border-sand-line bg-cream py-2 pl-9 pr-3 text-sm text-charcoal placeholder:text-charcoal-subtle transition-colors focus:border-lavender focus:outline-none"
        />
      </div>
      {rightSlot}
    </div>
  );
}

export interface ProgressBarProps {
  value: number;
  max?: number;
  tone?: 'lavender' | 'olive' | 'mustard' | 'terracotta';
  label?: string;
  showPercent?: boolean;
  className?: string;
}

export function ProgressBar({
  value,
  max = 100,
  tone = 'lavender',
  label,
  showPercent = false,
  className,
}: ProgressBarProps) {
  const pct = max > 0 ? Math.max(0, Math.min(100, Math.round((value / max) * 100))) : 0;
  const barTone = {
    lavender: 'bg-lavender',
    olive: 'bg-olive',
    mustard: 'bg-mustard-deep',
    terracotta: 'bg-terracotta',
  }[tone];

  return (
    <div className={cn('space-y-1', className)}>
      {label || showPercent ? (
        <div className="flex items-center justify-between text-xs text-charcoal-muted">
          <span>{label}</span>
          {showPercent ? <span className="font-semibold text-charcoal">{pct}%</span> : null}
        </div>
      ) : null}
      <div
        role="progressbar"
        aria-valuenow={pct}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-label={label ?? 'Progress'}
        className="h-2 w-full overflow-hidden rounded-full bg-sand"
      >
        <div
          className={cn('h-full rounded-full transition-[width] duration-500 ease-out', barTone)}
          style={{ width: `${pct}%` }}
        />
      </div>
    </div>
  );
}

export interface AccordionProps {
  title: ReactNode;
  subtitle?: ReactNode;
  badges?: ReactNode;
  open: boolean;
  onToggle: () => void;
  children: ReactNode;
  className?: string;
}

export function Accordion({
  title,
  subtitle,
  badges,
  open,
  onToggle,
  children,
  className,
}: AccordionProps) {
  return (
    <div
      className={cn(
        'overflow-hidden rounded-2xl border border-sand-line bg-cream transition-shadow hover:shadow-sm',
        className,
      )}
    >
      <button
        type="button"
        aria-expanded={open}
        onClick={onToggle}
        className="flex w-full items-start justify-between gap-3 px-5 py-4 text-left transition-colors hover:bg-sand-soft/60"
      >
        <div className="min-w-0 flex-1">
          <div className="font-display text-base font-bold text-charcoal">{title}</div>
          {subtitle ? <div className="mt-0.5 text-xs text-charcoal-muted">{subtitle}</div> : null}
        </div>
        <div className="flex shrink-0 items-center gap-2">
          {badges}
          <ChevronDown
            className={cn(
              'h-4 w-4 text-charcoal-muted transition-transform duration-200',
              open && 'rotate-180',
            )}
            aria-hidden="true"
          />
        </div>
      </button>
      {open ? <div className="border-t border-sand-line bg-sand-soft/35 p-5">{children}</div> : null}
    </div>
  );
}

export function SidebarSecurityWave({ className = '' }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 256 90"
      fill="none"
      xmlns="http://www.w3.org/2000/svg"
      aria-hidden="true"
      className={className}
    >
      <path
        d="M0 32C44 10 92 52 146 28C194 7 228 18 256 34V90H0V32Z"
        fill="#C9B3EA"
        fillOpacity="0.48"
      />
      <path
        d="M0 48C54 24 104 66 164 42C208 24 234 38 256 50V90H0V48Z"
        fill="#FFBC1A"
        fillOpacity="0.28"
      />
      <path
        d="M0 62C66 44 118 76 184 54C218 42 240 52 256 60V90H0V62Z"
        fill="#8966BD"
        fillOpacity="0.32"
      />
    </svg>
  );
}
