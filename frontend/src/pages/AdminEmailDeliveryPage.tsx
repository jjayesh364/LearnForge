import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Mail, RefreshCw, Send } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button, buttonClasses } from '../components/ui/Button';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { adminService } from '../services/adminService';

function outboxTone(status: string) {
  if (status === 'SENT_TO_SMTP') return 'success' as const;
  if (status === 'FAILED') return 'danger' as const;
  if (status === 'SENDING') return 'mustard' as const;
  return 'lavender' as const;
}

export function AdminEmailDeliveryPage() {
  const queryClient = useQueryClient();
  const [feedback, setFeedback] = useState<{ variant: 'success' | 'error'; message: string } | null>(
    null,
  );

  useEffect(() => {
    document.title = 'Email Delivery & Activations | University Assessment Platform';
  }, []);

  const pendingQuery = useQuery({
    queryKey: ['admin', 'pending-activations'],
    queryFn: () => adminService.listPendingActivations(0, 50),
  });

  const outboxQuery = useQuery({
    queryKey: ['admin', 'email-outbox'],
    queryFn: () => adminService.listEmailOutbox(50),
  });

  const resendMutation = useMutation({
    mutationFn: (userId: string) => adminService.resendPendingActivation(userId),
    onSuccess: async (res) => {
      setFeedback({ variant: 'success', message: res.message });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'pending-activations'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'email-outbox'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to resend activation email.',
      });
    },
  });

  const retryOutboxMutation = useMutation({
    mutationFn: (outboxId: string) => adminService.retryEmailOutbox(outboxId),
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Email re-queued for delivery.' });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'email-outbox'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'pending-activations'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to retry email delivery.',
      });
    },
  });

  const tabs: TabItem[] = [
    {
      id: 'pending',
      label: 'Pending Activations',
      badge: pendingQuery.data?.length ?? 0,
      content: pendingQuery.isLoading ? (
        <LoadingState label="Loading pending activation accounts..." rows={3} />
      ) : pendingQuery.isError ? (
        <ErrorState message="Unable to load pending activation accounts." />
      ) : (pendingQuery.data?.length ?? 0) === 0 ? (
        <EmptyState
          icon={<Mail className="h-5 w-5" aria-hidden="true" />}
          title="No pending activations"
          description="All provisioned student and faculty accounts have completed activation."
        />
      ) : (
        <div className="space-y-2.5">
          {pendingQuery.data!.map((item) => (
            <div
              key={item.userId}
              className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-cream p-3.5 text-xs"
            >
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-semibold text-charcoal">{item.name}</span>
                  <span className="font-mono text-charcoal-muted">{item.email}</span>
                  <StatusPill label={item.role} tone="lavender" />
                  {item.latestEmail ? (
                    <StatusPill
                      label={`Email: ${item.latestEmail.status}`}
                      tone={outboxTone(item.latestEmail.status)}
                    />
                  ) : (
                    <StatusPill label="Email: Not Queued" tone="neutral" />
                  )}
                </div>
                <p className="text-charcoal-muted">
                  Invited {new Date(item.createdAt).toLocaleString()}
                  {item.latestEmail?.lastError ? ` · Last error: ${item.latestEmail.lastError}` : ''}
                </p>
              </div>
              <Button
                size="sm"
                variant="outline"
                disabled={resendMutation.isPending}
                onClick={() => resendMutation.mutate(item.userId)}
              >
                <Send className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Resend Activation</span>
              </Button>
            </div>
          ))}
        </div>
      ),
    },
    {
      id: 'outbox',
      label: 'Email Outbox',
      badge: outboxQuery.data?.length ?? 0,
      content: outboxQuery.isLoading ? (
        <LoadingState label="Loading email outbox..." rows={3} />
      ) : outboxQuery.isError ? (
        <ErrorState message="Unable to load email outbox." />
      ) : (outboxQuery.data?.length ?? 0) === 0 ? (
        <EmptyState
          icon={<Mail className="h-5 w-5" aria-hidden="true" />}
          title="Email outbox is empty"
          description="Activation and password reset emails will appear here with delivery tracking."
        />
      ) : (
        <div className="space-y-2.5">
          {outboxQuery.data!.map((row) => (
            <div
              key={row.id}
              className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-cream p-3.5 text-xs"
            >
              <div className="space-y-1">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="font-mono font-semibold text-charcoal">{row.recipientEmail}</span>
                  <StatusPill label={row.emailType} tone="neutral" />
                  <StatusPill label={row.status} tone={outboxTone(row.status)} />
                  <span className="font-mono text-charcoal-subtle">
                    Attempts: {row.attemptCount}/{row.maxAttempts}
                  </span>
                </div>
                <p className="text-charcoal-muted">
                  {row.subject} · Created {new Date(row.createdAt).toLocaleString()}
                  {row.lastError ? ` · ${row.lastError}` : ''}
                </p>
              </div>
              {row.status === 'FAILED' ? (
                <Button
                  size="sm"
                  variant="primary"
                  disabled={retryOutboxMutation.isPending}
                  onClick={() => retryOutboxMutation.mutate(row.id)}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Retry</span>
                </Button>
              ) : null}
            </div>
          ))}
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        eyebrow="Administration"
        title="Email Delivery & Pending Activations"
        description="Monitor activation and password-reset email delivery, resend expired invitations, and retry failed SMTP jobs."
        actions={
          <Link to="/admin/users" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to Users</span>
          </Link>
        }
      />

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      <Tabs items={tabs} ariaLabel="Email delivery management" defaultValue="pending" />
    </div>
  );
}
