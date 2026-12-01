import { useEffect, useId, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { AccountStatusBadge, LockStatusBadge, RoleBadge } from '../components/StatusBadge';
import { useAuth } from '../context/AuthContext';
import { adminService } from '../services/adminService';
import type { IssuedTokenResponse } from '../types/api';

export function UserDetailsPage() {
  const { id } = useParams<{ id: string }>();
  const { user: currentUser } = useAuth();
  const queryClient = useQueryClient();
  const lockReasonId = useId();
  const unlockReasonId = useId();

  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [issuedToken, setIssuedToken] = useState<IssuedTokenResponse | null>(null);

  const [confirmStatusAction, setConfirmStatusAction] = useState<'ACTIVE' | 'INACTIVE' | null>(null);
  const [confirmReissue, setConfirmReissue] = useState(false);
  const [lockDialogOpen, setLockDialogOpen] = useState(false);
  const [lockReason, setLockReason] = useState('');
  const [unlockTargetId, setUnlockTargetId] = useState<string | null>(null);
  const [resolutionReason, setResolutionReason] = useState('');

  useEffect(() => {
    document.title = 'User Details | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['admin', 'user', id],
    queryFn: () => adminService.getUserDetail(id!),
    enabled: Boolean(id),
  });

  const invalidateUser = async () => {
    await queryClient.invalidateQueries({ queryKey: ['admin', 'user', id] });
    await queryClient.invalidateQueries({ queryKey: ['admin', 'users'] });
    await queryClient.invalidateQueries({ queryKey: ['admin', 'locks'] });
    await queryClient.invalidateQueries({ queryKey: ['admin', 'dashboard'] });
  };

  const statusMutation = useMutation({
    mutationFn: (nextStatus: 'ACTIVE' | 'INACTIVE') => adminService.updateUserStatus(id!, nextStatus),
    onSuccess: async (updated) => {
      setConfirmStatusAction(null);
      setActionError(null);
      setActionSuccess(`Account status updated to ${updated.status}.`);
      await invalidateUser();
    },
    onError: (err) => {
      setConfirmStatusAction(null);
      setActionError(err instanceof ApiClientError ? err.message : 'Status update failed.');
    },
  });

  const reissueMutation = useMutation({
    mutationFn: () => adminService.reissueToken(id!),
    onSuccess: async (token) => {
      setConfirmReissue(false);
      setActionError(null);
      setIssuedToken(token);
      setActionSuccess(`Issued new ${token.tokenType} token. Copy and deliver it securely.`);
      await invalidateUser();
    },
    onError: (err) => {
      setConfirmReissue(false);
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to issue token.');
    },
  });

  const lockMutation = useMutation({
    mutationFn: (reason: string) => adminService.lockAccount(id!, reason),
    onSuccess: async () => {
      setLockDialogOpen(false);
      setLockReason('');
      setActionError(null);
      setActionSuccess('Account locked and all active sessions revoked.');
      await invalidateUser();
    },
    onError: (err) => {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to lock account.');
    },
  });

  const unlockMutation = useMutation({
    mutationFn: ({ lockId, reason }: { lockId: string; reason: string }) =>
      adminService.unlockAccount(lockId, reason),
    onSuccess: async () => {
      setUnlockTargetId(null);
      setResolutionReason('');
      setActionError(null);
      setActionSuccess('Account lock resolved and user access restored.');
      await invalidateUser();
    },
    onError: (err) => {
      setActionError(err instanceof ApiClientError ? err.message : 'Failed to unlock account.');
    },
  });

  if (isLoading) {
    return (
      <div role="status" aria-live="polite" className="rounded-xl border border-slate-200 bg-white p-8 text-sm text-slate-600">
        Loading user details...
      </div>
    );
  }

  if (error || !data) {
    return (
      <AlertBanner
        variant="error"
        title="Unable to load user"
        message={error instanceof Error ? error.message : 'User record not found.'}
      />
    );
  }

  const target = data.user;
  const isSelf = currentUser?.id === target.id;
  const activeLock = data.lockHistory.find((l) => l.status === 'ACTIVE_LOCK');

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">{target.name}</h1>
          <p className="mt-1 font-mono text-sm text-slate-600">{target.email}</p>
        </div>
        <Link to="/admin/users" className="text-sm font-semibold text-navy-900 underline">
          Back to Users
        </Link>
      </div>

      {actionError ? <AlertBanner variant="error" message={actionError} /> : null}
      {actionSuccess ? <AlertBanner variant="success" message={actionSuccess} /> : null}

      {issuedToken ? (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-sm text-emerald-950">
          <p className="font-semibold">One-time {issuedToken.tokenType} link (shown once):</p>
          <p className="mt-2 rounded bg-white p-2.5 font-mono text-xs text-slate-900 break-all">
            {`${window.location.origin}/activate?token=${encodeURIComponent(issuedToken.oneTimeToken)}`}
          </p>
        </div>
      ) : null}

      <section className="grid gap-4 rounded-xl border border-slate-200 bg-white p-6 shadow-sm sm:grid-cols-2 lg:grid-cols-4">
        <div>
          <p className="text-xs font-medium text-slate-500">User ID</p>
          <p className="mt-1 font-mono text-xs text-slate-800">{target.id}</p>
        </div>
        <div>
          <p className="text-xs font-medium text-slate-500">Role</p>
          <div className="mt-1">
            <RoleBadge role={target.role} />
          </div>
        </div>
        <div>
          <p className="text-xs font-medium text-slate-500">Status</p>
          <div className="mt-1">
            <AccountStatusBadge status={target.status} />
          </div>
        </div>
        <div>
          <p className="text-xs font-medium text-slate-500">Password Rotation Pending</p>
          <p className="mt-1 text-sm font-semibold text-slate-900">{target.mustChangePassword ? 'Yes' : 'No'}</p>
        </div>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <h2 className="text-base font-semibold text-slate-900">Administrative Controls</h2>
        <div className="mt-4 flex flex-wrap gap-3">
          {target.status === 'ACTIVE' && !isSelf ? (
            <button
              type="button"
              onClick={() => setConfirmStatusAction('INACTIVE')}
              className="rounded-lg border border-slate-300 bg-white px-4 py-2 text-sm font-medium text-slate-800 hover:bg-slate-50"
            >
              Deactivate Account
            </button>
          ) : null}

          {target.status === 'INACTIVE' ? (
            <button
              type="button"
              onClick={() => setConfirmStatusAction('ACTIVE')}
              className="rounded-lg bg-emerald-700 px-4 py-2 text-sm font-medium text-white hover:bg-emerald-800"
            >
              Activate Account
            </button>
          ) : null}

          {(target.status === 'INVITED' || target.status === 'ACTIVE') ? (
            <button
              type="button"
              onClick={() => setConfirmReissue(true)}
              className="rounded-lg border border-navy-800 bg-white px-4 py-2 text-sm font-medium text-navy-900 hover:bg-slate-50"
            >
              {target.status === 'INVITED' ? 'Reissue Activation Token' : 'Issue Password Reset Token'}
            </button>
          ) : null}

          {target.status !== 'LOCKED_INTEGRITY' && !isSelf ? (
            <button
              type="button"
              onClick={() => setLockDialogOpen(true)}
              className="rounded-lg bg-red-700 px-4 py-2 text-sm font-medium text-white hover:bg-red-800"
            >
              Lock Account
            </button>
          ) : null}

          {activeLock ? (
            <button
              type="button"
              onClick={() => setUnlockTargetId(activeLock.id)}
              className="rounded-lg bg-navy-900 px-4 py-2 text-sm font-medium text-white hover:bg-navy-800"
            >
              Unlock Active Lock
            </button>
          ) : null}
        </div>
        {isSelf ? (
          <p className="mt-3 text-xs text-slate-500">
            Self-deactivation and self-locking are blocked by server policy.
          </p>
        ) : null}
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <h2 id="lock-history-heading" className="text-base font-semibold text-slate-900">
          Account Lock History
        </h2>
        {data.lockHistory.length === 0 ? (
          <p className="mt-3 text-sm text-slate-600">No lock events recorded for this account.</p>
        ) : (
          <div tabIndex={0} role="region" aria-labelledby="lock-history-heading" className="table-region mt-4">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <caption className="visually-hidden">Account lock and unlock history</caption>
              <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                <tr>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Status</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Source</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Lock Reason</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Locked At</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Resolution</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.lockHistory.map((lock) => (
                  <tr key={lock.id}>
                    <td className="px-3 py-2.5">
                      <LockStatusBadge status={lock.status} />
                    </td>
                    <td className="px-3 py-2.5 font-mono text-xs text-slate-700">{lock.lockSource}</td>
                    <td className="px-3 py-2.5 text-slate-800">{lock.lockReason}</td>
                    <td className="whitespace-nowrap px-3 py-2.5 text-xs text-slate-600">
                      {new Date(lock.lockedAt).toLocaleString()}
                    </td>
                    <td className="px-3 py-2.5 text-xs text-slate-700">
                      {lock.resolutionReason
                        ? `${lock.resolutionReason} (by ${lock.unlockedByName ?? 'Admin'})`
                        : 'Pending admin review'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>

      <ConfirmDialog
        open={confirmStatusAction !== null}
        title={confirmStatusAction === 'INACTIVE' ? 'Deactivate user account?' : 'Activate user account?'}
        description={
          confirmStatusAction === 'INACTIVE'
            ? `Deactivating ${target.email} immediately revokes all active sessions and prevents sign-in.`
            : `Restoring ${target.email} to ACTIVE permits sign-in.`
        }
        confirmLabel={confirmStatusAction === 'INACTIVE' ? 'Deactivate' : 'Activate'}
        destructive={confirmStatusAction === 'INACTIVE'}
        isSubmitting={statusMutation.isPending}
        onConfirm={() => confirmStatusAction && statusMutation.mutate(confirmStatusAction)}
        onCancel={() => setConfirmStatusAction(null)}
      />

      <ConfirmDialog
        open={confirmReissue}
        title="Issue new single-use provisioning token?"
        description={`Any previously unused token for ${target.email} will be invalidated immediately.`}
        confirmLabel="Issue Token"
        isSubmitting={reissueMutation.isPending}
        onConfirm={() => reissueMutation.mutate()}
        onCancel={() => setConfirmReissue(false)}
      />

      <ConfirmDialog
        open={lockDialogOpen}
        title="Lock user account"
        description={`Locking ${target.email} sets status to LOCKED_INTEGRITY and revokes all active sessions.`}
        confirmLabel="Lock Account"
        destructive
        isSubmitting={lockMutation.isPending}
        onConfirm={() => {
          if (lockReason.trim().length < 5) {
            setActionError('Lock reason must be at least 5 characters.');
            return;
          }
          lockMutation.mutate(lockReason.trim());
        }}
        onCancel={() => setLockDialogOpen(false)}
      >
        <div>
          <label htmlFor={lockReasonId} className="block text-sm font-medium text-slate-800">
            Lock reason <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <textarea
            id={lockReasonId}
            rows={3}
            required
            value={lockReason}
            onChange={(e) => setLockReason(e.target.value)}
            placeholder="Describe why this account is being locked..."
            className="mt-1.5 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900"
          />
        </div>
      </ConfirmDialog>

      <ConfirmDialog
        open={unlockTargetId !== null}
        title="Unlock account & record resolution"
        description={`Provide an administrative resolution reason before restoring ${target.email}.`}
        confirmLabel="Unlock Account"
        isSubmitting={unlockMutation.isPending}
        onConfirm={() => {
          if (!unlockTargetId) return;
          if (resolutionReason.trim().length < 5) {
            setActionError('Resolution reason must be at least 5 characters.');
            return;
          }
          unlockMutation.mutate({ lockId: unlockTargetId, reason: resolutionReason.trim() });
        }}
        onCancel={() => setUnlockTargetId(null)}
      >
        <div>
          <label htmlFor={unlockReasonId} className="block text-sm font-medium text-slate-800">
            Resolution reason <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <textarea
            id={unlockReasonId}
            rows={3}
            required
            value={resolutionReason}
            onChange={(e) => setResolutionReason(e.target.value)}
            placeholder="Record the verification/review decision..."
            className="mt-1.5 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm text-slate-900"
          />
        </div>
      </ConfirmDialog>
    </div>
  );
}
