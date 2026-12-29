import type { ReactNode } from 'react';
import { cn } from '../../lib/cn';
import { PaginationControls } from '../PaginationControls';
import { EmptyState } from './EmptyState';
import { ErrorState, LoadingState } from './LoadingState';

export interface DataTableColumn<T> {
  id: string;
  header: ReactNode;
  cell: (row: T) => ReactNode;
  align?: 'left' | 'right';
  numeric?: boolean;
  headerClassName?: string;
  cellClassName?: string;
}

export interface DataTableProps<T> {
  columns: Array<DataTableColumn<T>>;
  data: T[];
  getRowKey: (row: T) => string;
  caption: string;
  ariaLabel?: string;
  ariaLabelledBy?: string;
  isLoading?: boolean;
  loadingLabel?: string;
  errorMessage?: string | null;
  emptyTitle?: string;
  emptyDescription?: string;
  emptyAction?: ReactNode;
  dense?: boolean;
  pagination?: {
    page: number;
    totalPages: number;
    totalElements: number;
    onPageChange: (nextPage: number) => void;
  };
  className?: string;
}

export function DataTable<T>({
  columns,
  data,
  getRowKey,
  caption,
  ariaLabel,
  ariaLabelledBy,
  isLoading = false,
  loadingLabel = 'Loading records...',
  errorMessage,
  emptyTitle = 'No matching records',
  emptyDescription,
  emptyAction,
  dense = false,
  pagination,
  className,
}: DataTableProps<T>) {
  if (isLoading) {
    return <LoadingState label={loadingLabel} rows={5} className={className} />;
  }

  if (errorMessage) {
    return <ErrorState message={errorMessage} className={className} />;
  }

  if (data.length === 0) {
    return (
      <EmptyState
        title={emptyTitle}
        description={emptyDescription}
        action={emptyAction}
        className={className}
      />
    );
  }

  const cellPad = dense ? 'px-3.5 py-2.5' : 'px-4 py-3';

  return (
    <div className={cn('overflow-hidden rounded-[11px] border border-[var(--line)] bg-[var(--paper)]', className)}>
      <div
        tabIndex={0}
        role="region"
        aria-label={ariaLabel}
        aria-labelledby={ariaLabelledBy}
        className="table-region"
      >
        <table className="min-w-full divide-y divide-[var(--line)] text-left text-[12px] leading-snug">
          <caption className="visually-hidden">{caption}</caption>
          <thead className="bg-[var(--soft)] text-[10px] font-semibold uppercase tracking-[0.04em] text-[var(--muted)]">
            <tr>
              {columns.map((col) => (
                <th
                  key={col.id}
                  scope="col"
                  className={cn(
                    cellPad,
                    'whitespace-nowrap font-semibold',
                    col.align === 'right' ? 'text-right' : 'text-left',
                    col.headerClassName,
                  )}
                >
                  {col.header}
                </th>
              ))}
            </tr>
          </thead>
          <tbody className="divide-y divide-sand-line/80 bg-cream">
            {data.map((row) => (
              <tr key={getRowKey(row)} className="transition-colors hover:bg-sand-soft">
                {columns.map((col) => (
                  <td
                    key={col.id}
                    className={cn(
                      cellPad,
                      col.align === 'right' ? 'text-right' : 'text-left',
                      col.numeric ? 'font-mono tabular-nums' : '',
                      col.cellClassName,
                    )}
                  >
                    {col.cell(row)}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {pagination ? (
        <div className="px-4 pb-3.5 sm:px-5">
          <PaginationControls
            page={pagination.page}
            totalPages={pagination.totalPages}
            totalElements={pagination.totalElements}
            onPageChange={pagination.onPageChange}
          />
        </div>
      ) : null}
    </div>
  );
}