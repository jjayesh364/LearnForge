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
      <p className="mt-3 text-xs text-slate-600">
        Showing {totalElements} {totalElements === 1 ? 'record' : 'records'}
      </p>
    );
  }

  return (
    <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-slate-200 pt-3 text-sm">
      <p className="text-slate-600">
        Page <span className="font-medium text-slate-900">{page + 1}</span> of{' '}
        <span className="font-medium text-slate-900">{totalPages}</span> ({totalElements} total)
      </p>
      <div className="flex gap-2">
        <button
          type="button"
          disabled={page <= 0}
          onClick={() => onPageChange(page - 1)}
          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-40"
        >
          Previous
        </button>
        <button
          type="button"
          disabled={page + 1 >= totalPages}
          onClick={() => onPageChange(page + 1)}
          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-40"
        >
          Next
        </button>
      </div>
    </div>
  );
}
