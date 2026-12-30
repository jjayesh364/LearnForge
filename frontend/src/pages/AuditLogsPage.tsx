import { useEffect, useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { PageHeader } from '../components/ui/PageHeader';
import { adminService } from '../services/adminService';
import type { AuditLogResponse } from '../types/api';

const AUDIT_LOG_COLUMNS: Array<DataTableColumn<AuditLogResponse>> = [
  {
    id: 'createdAt',
    header: 'Timestamp',
    cell: (item) => (
      <span className="whitespace-nowrap font-mono text-xs text-charcoal-muted tabular-nums">
        {new Date(item.createdAt).toLocaleString()}
      </span>
    ),
  },
  {
    id: 'action',
    header: 'Action',
    cell: (item) => <span className="font-mono text-xs font-semibold text-charcoal">{item.action}</span>,
  },
  {
    id: 'actor',
    header: 'Actor',
    cell: (item) => (
      <span className="text-xs text-charcoal-subtle">
        {item.actorDisplay ?? (item.actorUserId ? 'Platform account' : 'System / Anonymous')}
      </span>
    ),
  },
  {
    id: 'entity',
    header: 'Entity',
    cell: (item) => (
      <span className="text-xs text-charcoal-muted">
        {item.entityType}
        {item.entityDisplay ? ` · ${item.entityDisplay}` : item.entityId ? ' · Internal record' : ''}
      </span>
    ),
  },
  {
    id: 'details',
    header: 'Details',
    cell: (item) => (
      <span className="block max-w-xs break-words font-mono text-xs text-charcoal-muted">
        {item.details ?? '—'}
      </span>
    ),
  },
  {
    id: 'ip',
    header: 'IP',
    cell: (item) => (
      <span className="font-mono text-xs text-charcoal-subtle tabular-nums">{item.ipAddress ?? '—'}</span>
    ),
  },
];

export function AuditLogsPage() {
  const actionId = useId();
  const entityId = useId();

  const [actionFilter, setActionFilter] = useState('');
  const [entityFilter, setEntityFilter] = useState('');
  const [page, setPage] = useState(0);

  useEffect(() => {
    document.title = 'Audit Logs | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['admin', 'audit-logs', actionFilter, entityFilter, page],
    queryFn: () =>
      adminService.listAuditLogs({
        action: actionFilter || undefined,
        entityType: entityFilter || undefined,
        page,
        size: 25,
      }),
  });

  return (
    <div className="space-y-6">
      <PageHeader
        eyebrow="Security Telemetry"
        title="Security Audit Logs"
        description="Immutable log of authentication, user provisioning, password rotation, and account lock events."
      />

      <div className="grid gap-4 border border-sand-line bg-sand p-4 sm:grid-cols-2 sm:p-5">
        <div>
          <label htmlFor={actionId} className="block text-xs font-semibold text-charcoal">
            Filter by action
          </label>
          <select
            id={actionId}
            value={actionFilter}
            onChange={(e) => {
              setActionFilter(e.target.value);
              setPage(0);
            }}
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
          >
            <option value="">All actions</option>
            <option value="AUTH_LOGIN_SUCCESS">AUTH_LOGIN_SUCCESS</option>
            <option value="AUTH_LOGIN_FAILURE">AUTH_LOGIN_FAILURE</option>
            <option value="AUTH_LOGIN_RATE_LIMITED">AUTH_LOGIN_RATE_LIMITED</option>
            <option value="AUTH_LOGOUT">AUTH_LOGOUT</option>
            <option value="AUTH_ACCOUNT_ACTIVATED">AUTH_ACCOUNT_ACTIVATED</option>
            <option value="AUTH_PASSWORD_CHANGED">AUTH_PASSWORD_CHANGED</option>
            <option value="USER_CREATED">USER_CREATED</option>
            <option value="USER_ACTIVATED">USER_ACTIVATED</option>
            <option value="USER_DEACTIVATED">USER_DEACTIVATED</option>
            <option value="ACCOUNT_LOCKED">ACCOUNT_LOCKED</option>
            <option value="ACCOUNT_UNLOCKED">ACCOUNT_UNLOCKED</option>
          </select>
        </div>

        <div>
          <label htmlFor={entityId} className="block text-xs font-semibold text-charcoal">
            Filter by entity type
          </label>
          <select
            id={entityId}
            value={entityFilter}
            onChange={(e) => {
              setEntityFilter(e.target.value);
              setPage(0);
            }}
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal focus:border-charcoal"
          >
            <option value="">All entities</option>
            <option value="USER">USER</option>
            <option value="ACCOUNT_LOCK">ACCOUNT_LOCK</option>
            <option value="AUTH">AUTH</option>
          </select>
        </div>
      </div>

      <DataTable
        columns={AUDIT_LOG_COLUMNS}
        data={data?.items ?? []}
        getRowKey={(item) => item.id}
        caption="Security and administrative audit logs"
        ariaLabel="Security audit logs table"
        dense
        isLoading={isLoading}
        loadingLabel="Loading audit records..."
        errorMessage={error ? (error instanceof Error ? error.message : 'Unable to load audit logs.') : null}
        emptyTitle="No audit records match the selected filters"
        emptyDescription="Clear or adjust the action and entity filters to inspect additional security events."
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
    </div>
  );
}