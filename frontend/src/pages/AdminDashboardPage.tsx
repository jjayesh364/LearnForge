import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, ArrowUpRight, FileText, Lock, UserPlus, Users } from 'lucide-react';
import {
  ArchitecturalCodeArt,
  GovernanceLedgerArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { buttonClasses } from '../components/ui/Button';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { useAuth } from '../context/AuthContext';
import { adminService } from '../services/adminService';
import type { AuditLogResponse } from '../types/api';

const AUDIT_COLUMNS: Array<DataTableColumn<AuditLogResponse>> = [
  {
    id: 'createdAt',
    header: 'Timestamp',
    cell: (entry) => (
      <span className="whitespace-nowrap font-mono text-xs text-charcoal-muted tabular-nums">
        {new Date(entry.createdAt).toLocaleString()}
      </span>
    ),
  },
  {
    id: 'action',
    header: 'Action',
    cell: (entry) => (
      <span className="font-mono text-xs font-semibold text-charcoal">{entry.action}</span>
    ),
  },
  {
    id: 'entity',
    header: 'Entity',
    cell: (entry) => (
      <span className="text-xs text-charcoal-muted">
        {entry.entityType}{' '}
        {entry.entityId ? (
          <span className="font-mono text-charcoal-subtle">({entry.entityId.slice(0, 8)}…)</span>
        ) : null}
      </span>
    ),
  },
  {
    id: 'ipAddress',
    header: 'IP Address',
    cell: (entry) => (
      <span className="font-mono text-xs text-charcoal-subtle tabular-nums">
        {entry.ipAddress ?? '—'}
      </span>
    ),
  },
];

export function AdminDashboardPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Admin Dashboard | University Assessment Platform';
  }, []);

  const { data, isLoading, error, refetch } = useQuery({
    queryKey: ['admin', 'dashboard'],
    queryFn: () => adminService.getDashboard(),
  });

  if (isLoading) {
    return <LoadingState label="Loading administrative metrics..." rows={6} />;
  }

  if (error || !data) {
    return (
      <ErrorState
        title="Unable to load dashboard"
        message={error instanceof Error ? error.message : 'Failed to load administrative overview.'}
        action={
          <button
            type="button"
            onClick={() => void refetch()}
            className={buttonClasses({ variant: 'outline', size: 'sm' })}
          >
            Retry
          </button>
        }
      />
    );
  }

  return (
    <div className="space-y-8">
      {/* Large Editorial Sand Hero with Real Phase 1 Directory Metrics */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">
              Welcome{user ? `, ${user.name}` : ''} · Office of the Registrar
            </p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              Administrative Dashboard
            </h1>
            <p className="mt-3 text-sm leading-relaxed text-charcoal-muted">
              <strong className="font-display text-charcoal tabular-nums">{data.totalUsers}</strong>{' '}
              registered accounts across the university portal ({data.activeUsers} active,{' '}
              {data.invitedUsers} invited pending activation, and {data.lockedUsers} locked).
            </p>

            <div className="mt-6 flex flex-wrap gap-2.5">
              <Link to="/admin/users/new" className={buttonClasses({ variant: 'primary' })}>
                <UserPlus className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Create User</span>
                <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
              <Link to="/admin/locks" className={buttonClasses({ variant: 'outline' })}>
                <Lock className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Review Locks</span>
              </Link>
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01 · ACCOUNTS</p>
                <p className="mt-1 font-display text-2xl font-bold text-charcoal tabular-nums">
                  {data.totalUsers} Total
                </p>
                <p className="mt-0.5 font-mono text-[11px] text-charcoal-muted tabular-nums">
                  {data.activeUsers} Active · {data.invitedUsers} Invited · {data.inactiveUsers} Inactive
                </p>
              </div>
              <div className="mt-3">
                <GovernanceLedgerArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02 · ROLES</p>
                <p className="mt-1 font-display text-2xl font-bold text-charcoal tabular-nums">
                  {data.totalFaculty} Faculty · {data.totalStudents} Students
                </p>
                <p className="mt-0.5 font-mono text-[11px] text-charcoal/80 tabular-nums">
                  {data.totalAdmins} Administrators
                </p>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03 · GOVERNANCE</p>
                <p className="mt-1 font-display text-2xl font-bold tabular-nums">
                  {data.activeLockCount} Active Locks
                </p>
                <p className="mt-0.5 font-mono text-[11px] text-cream/85 tabular-nums">
                  {data.lockedUsers} Locked Accounts
                </p>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* Asymmetric Split: Recent Audit Table + Quick Governance Links */}
      <div className="grid gap-8 lg:grid-cols-12">
        <section aria-labelledby="recent-audit-heading" className="space-y-4 lg:col-span-8">
          <div className="flex items-center justify-between gap-4 border-b border-sand-line pb-3">
            <h2 id="recent-audit-heading" className="font-display text-xl font-bold text-charcoal">
              Recent Security Audit Events
            </h2>
            <Link
              to="/admin/audit-logs"
              className="text-xs font-semibold text-lavender-deep underline hover:text-charcoal"
            >
              View all logs
            </Link>
          </div>

          <DataTable
            columns={AUDIT_COLUMNS}
            data={data.recentAuditLogs}
            getRowKey={(entry) => entry.id}
            caption="Recent security audit events"
            ariaLabelledBy="recent-audit-heading"
            dense
            emptyTitle="No audit events recorded yet"
            emptyDescription="Security, provisioning, and lock events will appear here as activity occurs."
          />
        </section>

        <aside className="space-y-4 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7" aria-label="Quick navigation">
          <div className="flex items-center justify-between">
            <h2 className="font-display text-xl font-bold text-charcoal">Governance Modules</h2>
            <span className="font-mono text-[11px] text-charcoal-subtle">Live APIs</span>
          </div>

          <Link to="/admin/users" className="block bg-sand p-4 transition-colors hover:bg-sand-soft">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-2 font-display text-sm font-bold text-charcoal">
                <Users className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                User Management
              </span>
              <ArrowRight className="h-3.5 w-3.5 text-charcoal" aria-hidden="true" />
            </div>
            <p className="mt-1.5 text-xs leading-relaxed text-charcoal-muted">
              Search directory accounts, update statuses, and reissue activation tokens.
            </p>
          </Link>

          <Link to="/admin/locks" className="block bg-sand p-4 transition-colors hover:bg-sand-soft">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-2 font-display text-sm font-bold text-charcoal">
                <Lock className="h-4 w-4 text-terracotta" aria-hidden="true" />
                Account Lock Governance
              </span>
              <ArrowRight className="h-3.5 w-3.5 text-charcoal" aria-hidden="true" />
            </div>
            <p className="mt-1.5 text-xs leading-relaxed text-charcoal-muted">
              Review active locks, revoke active sessions, and record unlock decisions.
            </p>
          </Link>

          <Link to="/admin/audit-logs" className="block bg-sand p-4 transition-colors hover:bg-sand-soft">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-2 font-display text-sm font-bold text-charcoal">
                <FileText className="h-4 w-4 text-charcoal" aria-hidden="true" />
                Security Audit Trail
              </span>
              <ArrowRight className="h-3.5 w-3.5 text-charcoal" aria-hidden="true" />
            </div>
            <p className="mt-1.5 text-xs leading-relaxed text-charcoal-muted">
              Inspect immutable authentication, provisioning, and lock audit events.
            </p>
          </Link>
        </aside>
      </div>
    </div>
  );
}