import { useEffect, useId, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { AccountStatusBadge, LockStatusBadge, RoleBadge } from '../components/StatusBadge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs } from '../components/ui/Tabs';
import { useAuth } from '../context/AuthContext';
import { adminService } from '../services/adminService';
import type { AccountLockResponse, IssuedTokenResponse } from '../types/api';

const LOCK_HISTORY_COLUMNS: Array<DataTableColumn<AccountLockResponse>> = [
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
    id: 'lockedAt',
    header: 'Locked At',
    cell: (lock) => (
      <span className="whitespace-nowrap font-mono text-xs text-charcoal-subtle tabular-nums">
        {new Date(lock.lockedAt).toLocaleString()}
      </span>
    ),
  },
  {
    id: 'resolution',
    header: 'Resolution',
    cell: (lock) => (
      <span className="text-xs text-charcoal-muted">
        {lock.resolutionReason
          ? `${lock.resolutionReason} (by ${lock.unlockedByName ?? 'Admin'})`
          : 'Pending admin review'}
      </span>
    ),
  },
];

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
    return <LoadingState label="Loading user details..." rows={5} />;
  }

  if (error || !data) {
    return (
      <ErrorState
        title="Unable to load user"
        message={error instanceof Error ? error.message : 'User record not found.'}
        action={
          <Link to="/admin/users" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
            Back to Users
          </Link>
        }
      />
    );
  }

  const target = data.user;
  const isSelf = currentUser?.id === target.id;
  const activeLock = data.lockHistory.find((l) => l.status === 'ACTIVE_LOCK');

  return (
    <div className="space-y-6">
      <PageHeader
        eyebrow="User Profile"
        title={target.name}
        description={target.email}
        actions={
          <Link to="/admin/users" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            Back to Users
          </Link>
        }
      />

      {actionError ? <AlertBanner variant="error" message={actionError} /> : null}
      {actionSuccess ? <AlertBanner variant="success" message={actionSuccess} /> : null}

      {issuedToken ? (
        <Card className="border-olive-border bg-olive-tint">
          <CardContent className="space-y-2 p-4">
            <p className="text-sm font-semibold text-olive">
              One-time {issuedToken.tokenType} link (shown once):
            </p>
            <p className="rounded-control border border-olive-border bg-cream p-2.5 font-mono text-xs text-charcoal break-all">
              {`${window.location.origin}/activate?token=${encodeURIComponent(issuedToken.oneTimeToken)}`}
            </p>
          </CardContent>
        </Card>
      ) : null}

      <Card className="bg-sand">
        <CardContent className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
          <div>
            <p className="font-mono text-[10px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">User ID</p>
            <p className="mt-1.5 font-mono text-xs text-charcoal break-all">{target.id}</p>
          </div>
          <div>
            <p className="font-mono text-[10px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">Role</p>
            <div className="mt-1.5">
              <RoleBadge role={target.role} />
            </div>
          </div>
          <div>
            <p className="font-mono text-[10px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">Status</p>
            <div className="mt-1.5">
              <AccountStatusBadge status={target.status} />
            </div>
          </div>
          <div>
            <p className="font-mono text-[10px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">
              Password Rotation Pending
            </p>
            <div className="mt-1.5">
              <StatusPill
                label={target.mustChangePassword ? 'Yes' : 'No'}
                tone={target.mustChangePassword ? 'mustard' : 'neutral'}
              />
            </div>
          </div>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <div>
            <CardTitle>Administrative Controls</CardTitle>
            <CardDescription>Execute audited account status, provisioning, or lock operations.</CardDescription>
          </div>
        </CardHeader>
        <CardContent>
          <div className="flex flex-wrap gap-3">
            {target.status === 'ACTIVE' && !isSelf ? (
              <Button variant="outline" onClick={() => setConfirmStatusAction('INACTIVE')}>
                Deactivate Account
              </Button>
            ) : null}

            {target.status === 'INACTIVE' ? (
              <Button variant="success" onClick={() => setConfirmStatusAction('ACTIVE')}>
                Activate Account
              </Button>
            ) : null}

            {target.status === 'INVITED' || target.status === 'ACTIVE' ? (
              <Button variant="outline" onClick={() => setConfirmReissue(true)}>
                {target.status === 'INVITED' ? 'Reissue Activation Token' : 'Issue Password Reset Token'}
              </Button>
            ) : null}

            {target.status !== 'LOCKED_INTEGRITY' && !isSelf ? (
              <Button variant="danger" onClick={() => setLockDialogOpen(true)}>
                Lock Account
              </Button>
            ) : null}

            {activeLock ? (
              <Button variant="primary" onClick={() => setUnlockTargetId(activeLock.id)}>
                Unlock Active Lock
              </Button>
            ) : null}
          </div>
          {isSelf ? (
            <p className="mt-3 text-xs text-charcoal-subtle">
              Self-deactivation and self-locking are blocked by server policy.
            </p>
          ) : null}
        </CardContent>
      </Card>

      <Tabs
        ariaLabel="User profile inspection sections"
        defaultValue="locks"
        items={[
          {
            id: 'locks',
            label: 'Account Lock History',
            badge: (
              <span className="bg-sand px-1.5 py-0.5 font-mono text-[11px] font-semibold text-charcoal tabular-nums">
                {data.lockHistory.length}
              </span>
            ),
            content: (
              <DataTable
                columns={LOCK_HISTORY_COLUMNS}
                data={data.lockHistory}
                getRowKey={(lock) => lock.id}
                caption="Account lock and unlock history"
                ariaLabel="Account lock history"
                dense
                emptyTitle="No lock events recorded"
                emptyDescription="This user account has no manual or integrity lock records."
              />
            ),
          },
          {
            id: 'metadata',
            label: 'Directory Timestamps',
            content: (
              <Card>
                <CardContent className="grid gap-4 sm:grid-cols-2">
                  <div>
                    <p className="text-xs font-medium text-charcoal-muted">Account Created</p>
                    <p className="mt-1 font-mono text-xs text-charcoal tabular-nums">
                      {new Date(target.createdAt).toLocaleString()}
                    </p>
                  </div>
                  <div>
                    <p className="text-xs font-medium text-charcoal-muted">Last Updated</p>
                    <p className="mt-1 font-mono text-xs text-charcoal tabular-nums">
                      {new Date(target.updatedAt).toLocaleString()}
                    </p>
                  </div>
                </CardContent>
              </Card>
            ),
          },
        ]}
      />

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
          <label htmlFor={lockReasonId} className="block text-xs font-semibold text-charcoal">
            Lock reason <span aria-hidden="true" className="text-terracotta">*</span>
          </label>
          <textarea
            id={lockReasonId}
            rows={3}
            required
            value={lockReason}
            onChange={(e) => setLockReason(e.target.value)}
            placeholder="Describe why this account is being locked..."
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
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
          <label htmlFor={unlockReasonId} className="block text-xs font-semibold text-charcoal">
            Resolution reason <span aria-hidden="true" className="text-terracotta">*</span>
          </label>
          <textarea
            id={unlockReasonId}
            rows={3}
            required
            value={resolutionReason}
            onChange={(e) => setResolutionReason(e.target.value)}
            placeholder="Record the verification/review decision..."
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
          />
        </div>
      </ConfirmDialog>
    </div>
  );
}