import { useEffect, useId, useRef } from 'react';
import { Button } from './ui/Button';

interface ConfirmDialogProps {
  open: boolean;
  title: string;
  description: string;
  confirmLabel: string;
  cancelLabel?: string;
  destructive?: boolean;
  isSubmitting?: boolean;
  children?: React.ReactNode;
  onConfirm: () => void;
  onCancel: () => void;
}

/**
 * Accessible native modal confirmation dialog using HTML <dialog>.showModal().
 * Browser automatically handles top-layer, backdrop, Esc dismissal, focus containment, and focus return.
 */
export function ConfirmDialog({
  open,
  title,
  description,
  confirmLabel,
  cancelLabel = 'Cancel',
  destructive = false,
  isSubmitting = false,
  children,
  onConfirm,
  onCancel,
}: ConfirmDialogProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descId = useId();

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;

    if (open && !dialog.open) {
      dialog.showModal();
    } else if (!open && dialog.open) {
      dialog.close();
    }
  }, [open]);

  return (
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      aria-describedby={descId}
      onCancel={(e) => {
        e.preventDefault();
        if (!isSubmitting) {
          onCancel();
        }
      }}
      className="w-full max-w-md rounded-panel border border-sand-strong bg-cream p-6 text-charcoal shadow-xl"
    >
      <h1 id={titleId} className="font-display text-xl font-bold tracking-tight text-charcoal">
        {title}
      </h1>
      <p id={descId} className="mt-2 text-sm leading-relaxed text-charcoal-muted">
        {description}
      </p>

      {children ? <div className="mt-4">{children}</div> : null}

      <div className="mt-6 flex flex-wrap justify-end gap-2.5">
        <Button
          variant="outline"
          autoFocus={destructive}
          disabled={isSubmitting}
          onClick={onCancel}
        >
          {cancelLabel}
        </Button>
        <Button
          variant={destructive ? 'danger' : 'primary'}
          disabled={isSubmitting}
          onClick={onConfirm}
        >
          {isSubmitting ? 'Processing...' : confirmLabel}
        </Button>
      </div>
    </dialog>
  );
}