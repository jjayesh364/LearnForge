import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { PaginationControls } from '../components/PaginationControls';
import { LockStatusBadge } from '../components/StatusBadge';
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

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Account Lock Management</h1>
          <p className="mt-1 text-sm text-slate-600">
            Administrator-controlled account locks and unlock review audit trail.
          </p>
        </div>
        <div>
          <label htmlFor={filterId} className="mr-2 text-xs font-semibold text-slate-700">
            Filter:
          </label>
          <select
            id={filterId}
            value={statusFilter}
            onChange={(e) => {
              setStatusFilter(e.target.value as LockStatus | '');
              setPage(0);
            }}
            className="rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
          >
            <option value="ACTIVE_LOCK">Active locks only</option>
            <option value="UNLOCKED">Unlocked history</option>
            <option value="">All lock records</option>
          </select>
        </div>
      </div>

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}
      {error ? (
        <AlertBanner
          variant="error"
          message={error instanceof Error ? error.message : 'Failed to load account locks.'}
        />
      ) : null}

      <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
        {isLoading ? (
          <p role="status" aria-live="polite" className="text-sm text-slate-600">
            Loading lock records...
          </p>
        ) : !data || data.items.length === 0 ? (
          <p className="text-sm text-slate-600">No account lock records found for the selected filter.</p>
        ) : (
          <>
            <div tabIndex={0} role="region" aria-label="Account lock records table" className="table-region">
              <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
                <caption className="visually-hidden">Account lock governance records</caption>
                <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                  <tr>
                    <th scope="col" className="px-3 py-3 font-semibold">User</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Status</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Source</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Lock Reason</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Locked By / At</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Action / Resolution</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {data.items.map((lock) => (
                    <tr key={lock.id}>
                      <th scope="row" className="px-3 py-3 font-medium text-slate-900">
                        <Link to={`/admin/users/${lock.userId}`} className="underline hover:text-navy-800">
                          {lock.userName}
                        </Link>
                        <p className="font-mono text-xs font-normal text-slate-600">{lock.userEmail}</p>
                      </th>
                      <td className="px-3 py-3">
                        <LockStatusBadge status={lock.status} />
                      </td>
                      <td className="px-3 py-3 font-mono text-xs text-slate-700">{lock.lockSource}</td>
                      <td className="px-3 py-3 text-slate-800">{lock.lockReason}</td>
                      <td className="whitespace-nowrap px-3 py-3 text-xs text-slate-600">
                        <div>{lock.lockedByName ?? 'System'}</div>
                        <div>{new Date(lock.lockedAt).toLocaleString()}</div>
                      </td>
                      <td className="px-3 py-3 text-xs">
                        {lock.status === 'ACTIVE_LOCK' ? (
                          <button
                            type="button"
                            onClick={() => setSelectedLock(lock)}
                            className="rounded-lg bg-navy-900 px-3 py-1.5 font-semibold text-white hover:bg-navy-800"
                          >
                            Unlock ({lock.userName})
                          </button>
                        ) : (
                          <div className="text-slate-700">
                            <p className="font-medium">{lock.resolutionReason}</p>
                            <p className="text-slate-500">
                              By {lock.unlockedByName ?? 'Admin'} on{' '}
                              {lock.unlockedAt ? new Date(lock.unlockedAt).toLocaleString() : '—'}
                            </p>
                          </div>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <PaginationControls
              page={data.page}
              totalPages={data.totalPages}
              totalElements={data.totalElements}
              onPageChange={setPage}
            />
          </>
        )}
      </div>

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
          <label htmlFor={reasonId} className="block text-sm font-medium text-slate-800">
            Resolution reason <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <textarea
            id={reasonId}
            rows={3}
            required
            value={resolutionReason}
            onChange={(e) => setResolutionReason(e.target.value)}
            placeholder="Document review outcome before restoring account access..."
            className="mt-1.5 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900"
          />
        </div>
      </ConfirmDialog>
    </div>
  );
}
