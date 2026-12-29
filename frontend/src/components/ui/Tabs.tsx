import { useId, useRef, useState } from 'react';
import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';

export interface TabItem {
  id: string;
  label: string;
  badge?: ReactNode;
  content: ReactNode;
}

export interface TabsProps {
  items: TabItem[];
  ariaLabel: string;
  defaultValue?: string;
  value?: string;
  onValueChange?: (tabId: string) => void;
  className?: string;
}

export function Tabs({
  items,
  ariaLabel,
  defaultValue,
  value,
  onValueChange,
  className,
}: TabsProps) {
  const baseId = useId();
  const [internalValue, setInternalValue] = useState(defaultValue ?? items[0]?.id ?? '');
  const selectedId = value ?? internalValue;
  const tabRefs = useRef<Array<HTMLButtonElement | null>>([]);

  const selectTab = (nextId: string) => {
    if (value === undefined) {
      setInternalValue(nextId);
    }
    onValueChange?.(nextId);
  };

  const handleKeyDown = (index: number, event: React.KeyboardEvent<HTMLButtonElement>) => {
    if (items.length === 0) return;

    let nextIndex = -1;
    if (event.key === 'ArrowRight') {
      nextIndex = (index + 1) % items.length;
    } else if (event.key === 'ArrowLeft') {
      nextIndex = (index - 1 + items.length) % items.length;
    } else if (event.key === 'Home') {
      nextIndex = 0;
    } else if (event.key === 'End') {
      nextIndex = items.length - 1;
    }

    if (nextIndex !== -1) {
      event.preventDefault();
      const target = items[nextIndex];
      selectTab(target.id);
      tabRefs.current[nextIndex]?.focus();
    }
  };

  return (
    <div className={className}>
      <div
        role="tablist"
        aria-label={ariaLabel}
        className="flex flex-wrap border-b border-[var(--line)] bg-[var(--paper)]"
      >
        {items.map((item, index) => {
          const selected = item.id === selectedId;
          const tabDomId = `${baseId}-tab-${item.id}`;
          return (
            <button
              key={item.id}
              ref={(el) => {
                tabRefs.current[index] = el;
              }}
              type="button"
              role="tab"
              id={tabDomId}
              aria-selected={selected}
              tabIndex={selected ? 0 : -1}
              onClick={() => selectTab(item.id)}
              onKeyDown={(e) => handleKeyDown(index, e)}
              className={cn(
                'inline-flex shrink-0 items-center gap-2 px-4 py-2.5 text-xs font-semibold transition-colors',
                selected
                  ? 'bg-sand-soft text-charcoal'
                  : 'text-charcoal-muted hover:bg-sand/50 hover:text-charcoal',
              )}
            >
              <span>{item.label}</span>
              {item.badge}
            </button>
          );
        })}
      </div>

      {items.map((item) => {
        const selected = item.id === selectedId;
        const tabDomId = `${baseId}-tab-${item.id}`;
        return (
          <div
            key={item.id}
            role="tabpanel"
            aria-labelledby={tabDomId}
            hidden={!selected}
            tabIndex={selected ? 0 : undefined}
          >
            {selected ? <div className="pt-4">{item.content}</div> : null}
          </div>
        );
      })}
    </div>
  );
}