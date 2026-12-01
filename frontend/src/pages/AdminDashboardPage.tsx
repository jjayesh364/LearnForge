import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Lock, UserPlus, Users, FileText } from 'lucide-react';
import { AlertBanner } from '../components/AlertBanner';
import { adminService } from '../services/adminService';

export function AdminDashboardPage() {
  useEffect(() => {
    document.title = 'Admin Dashboard | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['admin', 'dashboard'],
    queryFn: () => adminService.getDashboard(),
  });

  if (isLoading) {
    return (
      <div role="status" aria-live="polite" className="rounded-xl border border-slate-200 bg-white p-8 text-sm text-slate-600">
        Loading administrative metrics...
      </div>
    );
  }

  if (error || !data) {
    return (
      <AlertBanner
        variant="error"
        title="Unable to load dashboard"
        message={error instanceof Error ? error.message : 'Failed to load administrative overview.'}
      />
    );
  }

  const statCards = [
    { label: 'Total Users', value: data.totalUsers },
    { label: 'Active Accounts', value: data.activeUsers },
    { label: 'Invited (Pending)', value: data.invitedUsers },
    { label: 'Inactive Accounts', value: data.inactiveUsers },
    { label: 'Locked Accounts', value: data.lockedUsers },
    { label: 'Active Lock Records', value: data.activeLockCount },
    { label: 'Faculty', value: data.totalFaculty },
    { label: 'Students', value: data.totalStudents },
  ];

  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Administrative Dashboard</h1>
          <p className="mt-1 text-sm text-slate-600">
            Live Phase 1 identity, access, lock governance, and security audit summary.
          </p>
        </div>
        <div className="flex flex-wrap gap-2.5">
          <Link
            to="/admin/users/new"
            className="inline-flex items-center gap-2 rounded-lg bg-navy-900 px-4 py-2.5 text-sm font-semibold text-white hover:bg-navy-800"
          >
            <UserPlus className="h-4 w-4" aria-hidden="true" />
            Create User
          </Link>
          <Link
            to="/admin/locks"
            className="inline-flex items-center gap-2 rounded-lg border border-slate-300 bg-white px-4 py-2.5 text-sm font-semibold text-slate-800 hover:bg-slate-50"
          >
            <Lock className="h-4 w-4" aria-hidden="true" />
            Review Locks
          </Link>
        </div>
      </div>

      <section aria-labelledby="metrics-heading">
        <h2 id="metrics-heading" className="text-sm font-semibold uppercase tracking-wider text-slate-500">
          Directory &amp; Security Totals
        </h2>
        <div className="mt-3 grid grid-cols-2 gap-4 sm:grid-cols-4">
          {statCards.map((card) => (
            <div key={card.label} className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
              <p className="text-xs font-medium text-slate-500">{card.label}</p>
              <p className="mt-1 text-2xl font-bold text-slate-900">{card.value}</p>
            </div>
          ))}
        </div>
      </section>

      <section className="grid gap-4 sm:grid-cols-3" aria-label="Quick navigation">
        <Link
          to="/admin/users"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm transition hover:border-navy-800"
        >
          <Users className="h-5 w-5 text-navy-900" aria-hidden="true" />
          <h2 className="mt-3 text-base font-semibold text-slate-900">User Management</h2>
          <p className="mt-1 text-sm text-slate-600">
            Search users, inspect profiles, activate/deactivate accounts, and reissue provisioning tokens.
          </p>
        </Link>
        <Link
          to="/admin/locks"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm transition hover:border-navy-800"
        >
          <Lock className="h-5 w-5 text-navy-900" aria-hidden="true" />
          <h2 className="mt-3 text-base font-semibold text-slate-900">Account Lock Governance</h2>
          <p className="mt-1 text-sm text-slate-600">
            Review active locks, revoke user sessions on lock, and record audited unlock resolutions.
          </p>
        </Link>
        <Link
          to="/admin/audit-logs"
          className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm transition hover:border-navy-800"
        >
          <FileText className="h-5 w-5 text-navy-900" aria-hidden="true" />
          <h2 className="mt-3 text-base font-semibold text-slate-900">Security Audit Trail</h2>
          <p className="mt-1 text-sm text-slate-600">
            Inspect immutable login, password change, user provisioning, and lock review logs.
          </p>
        </Link>
      </section>

      <section className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <div className="flex items-center justify-between gap-4">
          <h2 id="recent-audit-heading" className="text-base font-semibold text-slate-900">
            Recent Security Audit Events
          </h2>
          <Link to="/admin/audit-logs" className="text-sm font-medium text-navy-900 underline">
            View all logs
          </Link>
        </div>

        {data.recentAuditLogs.length === 0 ? (
          <p className="mt-4 text-sm text-slate-600">No audit events recorded yet.</p>
        ) : (
          <div tabIndex={0} role="region" aria-labelledby="recent-audit-heading" className="table-region mt-4">
            <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
              <caption className="visually-hidden">Recent security audit events</caption>
              <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                <tr>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Timestamp</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Action</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">Entity</th>
                  <th scope="col" className="px-3 py-2.5 font-semibold">IP Address</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {data.recentAuditLogs.map((entry) => (
                  <tr key={entry.id}>
                    <td className="whitespace-nowrap px-3 py-2 text-xs text-slate-600">
                      {new Date(entry.createdAt).toLocaleString()}
                    </td>
                    <td className="px-3 py-2 font-mono text-xs font-semibold text-slate-900">{entry.action}</td>
                    <td className="px-3 py-2 text-xs text-slate-700">
                      {entry.entityType} {entry.entityId ? `(${entry.entityId.slice(0, 8)}...)` : ''}
                    </td>
                    <td className="px-3 py-2 font-mono text-xs text-slate-600">{entry.ipAddress ?? '—'}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  );
}
