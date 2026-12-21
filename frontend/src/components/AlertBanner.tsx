import { AlertCircle, CheckCircle2, Info } from 'lucide-react';
import { cn } from '../lib/cn';

interface AlertBannerProps {
  variant: 'error' | 'success' | 'info';
  title?: string;
  message: string;
  className?: string;
}

export function AlertBanner({ variant, title, message, className }: AlertBannerProps) {
  const styles = {
    error: 'border-terracotta-border bg-terracotta-tint text-terracotta',
    success: 'border-olive-border bg-olive-tint text-olive',
    info: 'border-l-4 border-l-lavender border-y border-r border-sand-line bg-mustard-tint text-charcoal',
  }[variant];

  const Icon = variant === 'error' ? AlertCircle : variant === 'success' ? CheckCircle2 : Info;

  return (
    <div
      role={variant === 'error' ? 'alert' : 'status'}
      aria-live={variant === 'error' ? 'assertive' : 'polite'}
      className={cn(
        'flex items-start gap-3 rounded-card border p-3.5 text-sm leading-snug',
        styles,
        className,
      )}
    >
      <Icon className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
      <div className="min-w-0">
        {title ? <p className="font-semibold text-charcoal">{title}</p> : null}
        <p className={title ? 'mt-0.5' : undefined}>{message}</p>
      </div>
    </div>
  );
}