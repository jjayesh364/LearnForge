import type { ButtonHTMLAttributes } from 'react';
import { cn } from '../../lib/cn';

export type ButtonVariant = 'primary' | 'secondary' | 'outline' | 'ghost' | 'danger' | 'success' | 'mustard' | 'lavender';
export type ButtonSize = 'sm' | 'md' | 'lg';

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary: 'bg-[var(--accent)] text-[var(--accent-ink)] border border-[var(--accent)] hover:opacity-90',
  secondary: 'bg-[var(--soft)] text-[var(--ink)] border border-[var(--line)] hover:bg-[var(--line)]/60',
  outline: 'bg-[var(--paper)] text-[var(--ink)] border border-[var(--line)] hover:bg-[var(--soft)]',
  ghost: 'bg-transparent text-[var(--muted)] border border-transparent hover:bg-[var(--soft)] hover:text-[var(--ink)]',
  danger: 'bg-[var(--rose-ink)] text-white border border-[var(--rose-ink)] hover:opacity-90',
  success: 'bg-[var(--mint-ink)] text-white border border-[var(--mint-ink)] hover:opacity-90',
  mustard: 'bg-[var(--sand)] text-[var(--sand-ink)] border border-[var(--sand-border)] hover:opacity-90',
  lavender: 'bg-[var(--purple)] text-white border border-[var(--purple)] hover:opacity-90',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: 'min-h-[32px] px-3 py-1.5 text-[11px]',
  md: 'min-h-[36px] px-3.5 py-2 text-xs',
  lg: 'min-h-[42px] px-5 py-2.5 text-sm',
};

export function buttonClasses({
  variant = 'primary',
  size = 'md',
  className,
}: {
  variant?: ButtonVariant;
  size?: ButtonSize;
  className?: string;
} = {}): string {
  return cn(
    'inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-[8px] font-semibold transition-colors disabled:pointer-events-none disabled:opacity-50',
    VARIANT_CLASSES[variant],
    SIZE_CLASSES[size],
    className,
  );
}

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
}

export function Button({
  variant = 'primary',
  size = 'md',
  type = 'button',
  className,
  ...props
}: ButtonProps) {
  return (
    <button
      type={type}
      className={buttonClasses({ variant, size, className })}
      {...props}
    />
  );
}
