import type { ButtonHTMLAttributes } from 'react';
import { cn } from '../../lib/cn';

export type ButtonVariant = 'primary' | 'secondary' | 'outline' | 'ghost' | 'danger' | 'success' | 'mustard' | 'lavender';
export type ButtonSize = 'sm' | 'md' | 'lg';

const VARIANT_CLASSES: Record<ButtonVariant, string> = {
  primary: 'bg-charcoal text-cream border border-charcoal hover:bg-charcoal-ink',
  secondary: 'bg-sand text-charcoal border border-sand-line hover:bg-sand-line/70',
  outline: 'bg-cream text-charcoal border border-sand-strong hover:bg-sand-soft',
  ghost: 'bg-transparent text-charcoal-muted border border-transparent hover:bg-sand/70 hover:text-charcoal',
  danger: 'bg-terracotta text-cream border border-terracotta hover:bg-[#8E2F23]',
  success: 'bg-olive text-cream border border-olive hover:bg-[#25573A]',
  mustard: 'bg-mustard text-charcoal border border-mustard-deep hover:bg-[#F3B00A]',
  lavender: 'bg-lavender text-cream border border-lavender-deep hover:bg-lavender-deep',
};

const SIZE_CLASSES: Record<ButtonSize, string> = {
  sm: 'min-h-[34px] px-3 py-1.5 text-xs',
  md: 'min-h-[40px] px-4 py-2 text-xs',
  lg: 'min-h-[44px] px-5 py-2.5 text-sm',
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
    'inline-flex items-center justify-center gap-2 rounded-control font-semibold transition-colors disabled:pointer-events-none disabled:opacity-50',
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