import type { ReactNode } from 'react';
import { AlertTriangle, Loader2 } from 'lucide-react';
import { cn } from '../../lib/cn';
import { Card, CardContent } from './Card';

const SKELETON_ROW_WIDTHS = ['w-full', 'w-[89%]', 'w-[78%]', 'w-[67%]', 'w-[56%]', 'w-[55%]'] as const;

export interface LoadingStateProps {
  label?: string;
  rows?: number;
  className?: string;
}

export function LoadingState({
  label = 'Loading content...',
  rows = 4,
  className,
}: LoadingStateProps) {
  return (
    <Card className={cn('bg-sand-soft', className)} role="status" aria-live="polite">
      <CardContent className="space-y-4">
        <div className="flex items-center gap-2.5 text-sm font-medium text-charcoal-muted">
          <Loader2 className="h-4 w-4 animate-spin text-lavender-deep" aria-hidden="true" />
          <span>{label}</span>
        </div>
        <div className="space-y-2.5" aria-hidden="true">
          {Array.from({ length: rows }).map((_, index) => (
            <div
              key={index}
              className={cn(
                'h-4 bg-sand animate-pulse',
                SKELETON_ROW_WIDTHS[Math.min(index, SKELETON_ROW_WIDTHS.length - 1)],
              )}
            />
          ))}
        </div>
      </CardContent>
    </Card>
  );
}

export interface ErrorStateProps {
  title?: string;
  message: string;
  action?: ReactNode;
  className?: string;
}

export function ErrorState({
  title = 'Unable to load data',
  message,
  action,
  className,
}: ErrorStateProps) {
  return (
    <div
      role="alert"
      aria-live="assertive"
      className={cn(
        'flex flex-wrap items-start justify-between gap-4 border border-terracotta-border bg-terracotta-tint p-5 text-terracotta',
        className,
      )}
    >
      <div className="flex items-start gap-3">
        <AlertTriangle className="mt-0.5 h-5 w-5 shrink-0 text-terracotta" aria-hidden="true" />
        <div>
          <h2 className="font-display text-sm font-bold text-charcoal">{title}</h2>
          <p className="mt-1 text-sm text-terracotta">{message}</p>
        </div>
      </div>
      {action ? <div className="shrink-0">{action}</div> : null}
    </div>
  );
}
