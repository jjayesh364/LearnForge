import { useEffect, useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { AlertBanner } from '../components/AlertBanner';
import { PaginationControls } from '../components/PaginationControls';
import { adminService } from '../services/adminService';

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
      <div>
        <h1 className="text-2xl font-bold text-slate-900">Security Audit Logs</h1>
        <p className="mt-1 text-sm text-slate-600">
          Immutable log of authentication, user provisioning, password rotation, and account lock events.
        </p>
      </div>

      <div className="grid gap-4 rounded-xl border border-slate-200 bg-white p-4 shadow-sm sm:grid-cols-2">
        <div>
          <label htmlFor={actionId} className="block text-xs font-semibold text-slate-700">
            Filter by action
          </label>
          <select
            id={actionId}
            value={actionFilter}
            onChange={(e) => {
              setActionFilter(e.target.value);
              setPage(0);
            }}
            className="mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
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
          <label htmlFor={entityId} className="block text-xs font-semibold text-slate-700">
            Filter by entity type
          </label>
          <select
            id={entityId}
            value={entityFilter}
            onChange={(e) => {
              setEntityFilter(e.target.value);
              setPage(0);
            }}
            className="mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
          >
            <option value="">All entities</option>
            <option value="USER">USER</option>
            <option value="ACCOUNT_LOCK">ACCOUNT_LOCK</option>
            <option value="AUTH">AUTH</option>
          </select>
        </div>
      </div>

      {error ? (
        <AlertBanner
          variant="error"
          message={error instanceof Error ? error.message : 'Unable to load audit logs.'}
        />
      ) : null}

      <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
        {isLoading ? (
          <p role="status" aria-live="polite" className="text-sm text-slate-600">
            Loading audit records...
          </p>
        ) : !data || data.items.length === 0 ? (
          <p className="text-sm text-slate-600">No audit records match the selected filters.</p>
        ) : (
          <>
            <div tabIndex={0} role="region" aria-label="Security audit logs table" className="table-region">
              <table className="min-w-full divide-y divide-slate-200 text-left text-xs">
                <caption className="visually-hidden">Security and administrative audit logs</caption>
                <thead className="bg-slate-50 uppercase text-slate-600">
                  <tr>
                    <th scope="col" className="px-3 py-2.5 font-semibold">Timestamp</th>
                    <th scope="col" className="px-3 py-2.5 font-semibold">Action</th>
                    <th scope="col" className="px-3 py-2.5 font-semibold">Actor ID</th>
                    <th scope="col" className="px-3 py-2.5 font-semibold">Entity</th>
                    <th scope="col" className="px-3 py-2.5 font-semibold">Details</th>
                    <th scope="col" className="px-3 py-2.5 font-semibold">IP</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {data.items.map((item) => (
                    <tr key={item.id}>
                      <td className="whitespace-nowrap px-3 py-2.5 text-slate-600">
                        {new Date(item.createdAt).toLocaleString()}
                      </td>
                      <td className="px-3 py-2.5 font-mono font-semibold text-slate-900">{item.action}</td>
                      <td className="px-3 py-2.5 font-mono text-slate-600">
                        {item.actorUserId ?? 'SYSTEM / ANON'}
                      </td>
                      <td className="px-3 py-2.5 text-slate-700">
                        {item.entityType} {item.entityId ? `(${item.entityId})` : ''}
                      </td>
                      <td className="max-w-xs break-words px-3 py-2.5 font-mono text-slate-700">
                        {item.details ?? '—'}
                      </td>
                      <td className="px-3 py-2.5 font-mono text-slate-600">{item.ipAddress ?? '—'}</td>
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
    </div>
  );
}
