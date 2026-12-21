import { useEffect, useId, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { LockStatusBadge } from '../components/StatusBadge';
import { Button } from '../components/ui/Button';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { PageHeader } from '../components/ui/PageHeader';
import { adminService } from '../services/adminService';
import type { AccountLockResponse, LockStatus } from '../types/api';

export function AccountLockManagementPage() {
  const filterId = useId();
  const reasonId = useId();
  const queryClient = useQueryClient();

  const [statusFilter, setStatusFilter] = useState<LockStatus | ''>('ACTIVE_LOCK');
  const [page, setPage] = useState(0);
  const [selectedLock, setSelectedLock] = useState<AccountLockResponse | null>(null);
  const [resolutionReason, setResolutionReason] = useState('');
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  useEffect(() => {
    document.title = 'Account Locks | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['admin', 'locks', statusFilter, page],
    queryFn: () => adminService.listLocks(statusFilter, page, 20),
  });

  const unlockMutation = useMutation({
    mutationFn: ({ lockId, reason }: { lockId: string; reason: string }) =>
      adminService.unlockAccount(lockId, reason),
    onSuccess: async (updated) => {
      setSelectedLock(null);
      setResolutionReason('');
      setFeedback({
        variant: 'success',
        message: `Unlocked ${updated.userEmail}. Audit log and lock history updated.`,
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'locks'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'users'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'dashboard'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to unlock account.',
      });
    },
  });

  const columns: Array<DataTableColumn<AccountLockResponse>> = useMemo(
    () => [
      {
        id: 'user',
        header: 'User',
        cell: (lock) => (
          <div>
            <Link
              to={`/admin/users/${lock.userId}`}
              className="font-semibold text-charcoal underline hover:text-lavender-deep"
            >
              {lock.userName}
            </Link>
            <p className="font-mono text-xs text-charcoal-subtle">{lock.userEmail}</p>
          </div>
        ),
      },
      {
        id: 'status',
        header: 'Status',
        cell: (lock) => <LockStatusBadge status={lock.status} />,
      },
      {
        id: 'source',
        header: 'Source',
        cell: (lock) => <span className="font-mono text-xs text-charcoal-muted">{lock.lockSource}</span>,
      },
      {
        id: 'reason',
        header: 'Lock Reason',
        cell: (lock) => <span className="text-sm text-charcoal">{lock.lockReason}</span>,
      },
      {
        id: 'lockedBy',
        header: 'Locked By / At',
        cell: (lock) => (
          <div className="whitespace-nowrap text-xs text-charcoal-muted tabular-nums">
            <div className="font-medium text-charcoal">{lock.lockedByName ?? 'System'}</div>
            <div className="font-mono text-charcoal-subtle">{new Date(lock.lockedAt).toLocaleString()}</div>
          </div>
        ),
      },
      {
        id: 'resolution',
        header: 'Action / Resolution',
        cell: (lock) =>
          lock.status === 'ACTIVE_LOCK' ? (
            <Button size="sm" variant="primary" onClick={() => setSelectedLock(lock)}>
              Unlock ({lock.userName})
            </Button>
          ) : (
            <div className="text-xs text-charcoal-muted">
              <p className="font-medium text-charcoal">{lock.resolutionReason}</p>
              <p className="font-mono text-charcoal-subtle tabular-nums">
                By {lock.unlockedByName ?? 'Admin'} on{' '}
                {lock.unlockedAt ? new Date(lock.unlockedAt).toLocaleString() : '—'}
              </p>
            </div>
          ),
      },
    ],
    [],
  );

  return (
    <div className="space-y-6">
      <PageHeader
        eyebrow="Security Governance"
        title="Account Lock Management"
        description="Administrator-controlled account locks and audited unlock review trail."
        actions={
          <div className="flex items-center gap-2">
            <label htmlFor={filterId} className="text-xs font-semibold text-charcoal-muted">
              Filter:
            </label>
            <select
              id={filterId}
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value as LockStatus | '');
                setPage(0);
              }}
              className="rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
            >
              <option value="ACTIVE_LOCK">Active locks only</option>
              <option value="UNLOCKED">Unlocked history</option>
              <option value="">All lock records</option>
            </select>
          </div>
        }
      />

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      <DataTable
        columns={columns}
        data={data?.items ?? []}
        getRowKey={(lock) => lock.id}
        caption="Account lock governance records"
        ariaLabel="Account lock records table"
        isLoading={isLoading}
        loadingLabel="Loading lock records..."
        errorMessage={error ? (error instanceof Error ? error.message : 'Failed to load account locks.') : null}
        emptyTitle="No account lock records found"
        emptyDescription="No records match the currently selected lock status filter."
        pagination={
          data
            ? {
                page: data.page,
                totalPages: data.totalPages,
                totalElements: data.totalElements,
                onPageChange: setPage,
              }
            : undefined
        }
      />

      <ConfirmDialog
        open={selectedLock !== null}
        title="Unlock user account"
        description={
          selectedLock
            ? `Record an administrative review reason to unlock ${selectedLock.userEmail}.`
            : ''
        }
        confirmLabel="Confirm Unlock"
        isSubmitting={unlockMutation.isPending}
        onConfirm={() => {
          if (!selectedLock) return;
          if (resolutionReason.trim().length < 5) {
            setFeedback({ variant: 'error', message: 'Resolution reason must be at least 5 characters.' });
            return;
          }
          unlockMutation.mutate({ lockId: selectedLock.id, reason: resolutionReason.trim() });
        }}
        onCancel={() => {
          setSelectedLock(null);
          setResolutionReason('');
        }}
      >
        <div>
          <label htmlFor={reasonId} className="block text-xs font-semibold text-charcoal">
            Resolution reason <span aria-hidden="true" className="text-terracotta">*</span>
          </label>
          <textarea
            id={reasonId}
            rows={3}
            required
            value={resolutionReason}
            onChange={(e) => setResolutionReason(e.target.value)}
            placeholder="Document review outcome before restoring account access..."
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
          />
        </div>
      </ConfirmDialog>
    </div>
  );
}