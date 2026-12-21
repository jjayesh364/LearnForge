import { Button } from './ui/Button';

interface PaginationControlsProps {
  page: number;
  totalPages: number;
  totalElements: number;
  onPageChange: (nextPage: number) => void;
}

export function PaginationControls({
  page,
  totalPages,
  totalElements,
  onPageChange,
}: PaginationControlsProps) {
  if (totalPages <= 1) {
    return (
      <p className="mt-3 font-mono text-[11px] text-charcoal-subtle tabular-nums">
        Showing {totalElements} {totalElements === 1 ? 'record' : 'records'}
      </p>
    );
  }

  return (
    <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-sand-line pt-3 text-sm">
      <p className="font-mono text-[11px] text-charcoal-muted tabular-nums">
        Page <span className="font-semibold text-charcoal">{page + 1}</span> of{' '}
        <span className="font-semibold text-charcoal">{totalPages}</span> ({totalElements} total)
      </p>
      <div className="flex gap-2">
        <Button
          variant="outline"
          size="sm"
          disabled={page <= 0}
          onClick={() => onPageChange(page - 1)}
        >
          Previous
        </Button>
        <Button
          variant="outline"
          size="sm"
          disabled={page + 1 >= totalPages}
          onClick={() => onPageChange(page + 1)}
        >
          Next
        </Button>
      </div>
    </div>
  );
}