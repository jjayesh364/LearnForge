import { useEffect, useId, useRef } from 'react';
import type { ReactNode } from 'react';
import { X } from 'lucide-react';

export interface DrawerProps {
  open: boolean;
  title: string;
  onClose: () => void;
  children: ReactNode;
}

/**
 * Top-layer slide-over navigation drawer built on native <dialog>.showModal().
 * Uses native inert backdrop, Esc handling, and focus restoration.
 */
export function Drawer({ open, title, onClose, children }: DrawerProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();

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
      onCancel={(e) => {
        e.preventDefault();
        onClose();
      }}
      onClick={(e) => {
        const dialog = dialogRef.current;
        if (!dialog) return;
        const rect = dialog.getBoundingClientRect();
        const clickedOutside =
          e.clientX < rect.left ||
          e.clientX > rect.right ||
          e.clientY < rect.top ||
          e.clientY > rect.bottom;
        if (clickedOutside) {
          onClose();
        }
      }}
      className="nav-drawer border-r border-sand-line"
    >
      {open ? (
        <div className="flex h-full flex-col bg-cream text-charcoal">
          <div className="flex h-16 items-center justify-between border-b border-sand-line px-4">
            <h1 id={titleId} className="font-display text-lg font-bold tracking-tight text-charcoal">
              {title}
            </h1>
            <button
              type="button"
              autoFocus
              aria-label="Close navigation drawer"
              onClick={onClose}
              className="inline-flex h-9 w-9 items-center justify-center rounded-control border border-sand-strong bg-cream text-charcoal hover:bg-sand"
            >
              <X className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>
          <div className="flex-1 overflow-y-auto p-4">{children}</div>
        </div>
      ) : null}
    </dialog>
  );
}