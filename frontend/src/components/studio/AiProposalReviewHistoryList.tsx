import { History } from 'lucide-react';
import { EmptyState } from '../ui/EmptyState';
import { ErrorState, LoadingState } from '../ui/LoadingState';
import { StatusPill } from '../ui/StatusPill';
import type { AiProposalReviewHistoryResponse } from '../../types/api';
import { getReviewStatusMeta } from './aiReviewHelpers';

export interface AiProposalReviewHistoryListProps {
  history: AiProposalReviewHistoryResponse[];
  isLoading?: boolean;
  isError?: boolean;
  errorMessage?: string;
  onRetry?: () => void;
}

export function AiProposalReviewHistoryList({
  history,
  isLoading = false,
  isError = false,
  errorMessage,
  onRetry,
}: AiProposalReviewHistoryListProps) {
  if (isLoading) {
    return <LoadingState label="Loading review history timeline..." rows={2} />;
  }

  if (isError) {
    return (
      <ErrorState
        message={errorMessage || 'Unable to load proposal review history.'}
        action={
          onRetry ? (
            <button
              type="button"
              onClick={onRetry}
              className="rounded-control border border-sand-strong bg-cream px-3 py-1 text-xs font-semibold text-charcoal hover:bg-sand"
            >
              Retry
            </button>
          ) : undefined
        }
      />
    );
  }

  if (history.length === 0) {
    return (
      <EmptyState
        icon={<History className="h-4 w-4" aria-hidden="true" />}
        title="No review history recorded yet"
        description="This proposal has not received any Faculty or Admin review transitions."
        className="py-6"
      />
    );
  }

  return (
    <div aria-label="Proposal review history timeline" className="space-y-2">
      <p className="font-mono text-[11px] font-bold uppercase tracking-wide text-charcoal-muted">
        Append-Only Review Timeline ({history.length})
      </p>
      <ol className="space-y-2">
        {history.map((entry) => {
          const prevMeta = getReviewStatusMeta(entry.previousStatus);
          const nextMeta = getReviewStatusMeta(entry.newStatus);

          return (
            <li
              key={entry.id}
              className="rounded-control border border-sand-line bg-cream p-3 text-xs"
            >
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex flex-wrap items-center gap-1.5">
                  <StatusPill
                    label={entry.reviewerRole}
                    tone={entry.reviewerRole === 'ADMIN' ? 'charcoal' : 'lavender'}
                  />
                  <StatusPill label={prevMeta.label} tone="neutral" />
                  <span className="font-mono text-charcoal-muted" aria-hidden="true">
                    →
                  </span>
                  <StatusPill label={nextMeta.label} tone={nextMeta.tone} />
                </div>
                <time
                  dateTime={entry.reviewedAt}
                  className="font-mono text-[11px] text-charcoal-muted"
                >
                  {new Date(entry.reviewedAt).toLocaleString()}
                </time>
              </div>
              {entry.reviewNotes ? (
                <p className="mt-2 rounded-control border border-sand-line bg-sand-soft px-2.5 py-1.5 text-xs text-charcoal">
                  {entry.reviewNotes}
                </p>
              ) : null}
            </li>
          );
        })}
      </ol>
    </div>
  );
}
