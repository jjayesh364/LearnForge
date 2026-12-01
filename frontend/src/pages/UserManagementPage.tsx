import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { UserPlus } from 'lucide-react';
import { AlertBanner } from '../components/AlertBanner';
import { PaginationControls } from '../components/PaginationControls';
import { AccountStatusBadge, RoleBadge } from '../components/StatusBadge';
import { adminService } from '../services/adminService';
import type { AccountStatus, UserRole } from '../types/api';

export function UserManagementPage() {
  const searchId = useId();
  const roleId = useId();
  const statusId = useId();

  const [role, setRole] = useState<UserRole | ''>('');
  const [status, setStatus] = useState<AccountStatus | ''>('');
  const [searchInput, setSearchInput] = useState('');
  const [searchTerm, setSearchTerm] = useState('');
  const [page, setPage] = useState(0);

  useEffect(() => {
    document.title = 'User Management | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['admin', 'users', role, status, searchTerm, page],
    queryFn: () => adminService.listUsers({ role, status, search: searchTerm, page, size: 15 }),
  });

  const handleFilterSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setPage(0);
    setSearchTerm(searchInput);
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">User Management</h1>
          <p className="mt-1 text-sm text-slate-600">
            Manage administrator, faculty, and student accounts.
          </p>
        </div>
        <Link
          to="/admin/users/new"
          className="inline-flex items-center gap-2 rounded-lg bg-navy-900 px-4 py-2.5 text-sm font-semibold text-white hover:bg-navy-800"
        >
          <UserPlus className="h-4 w-4" aria-hidden="true" />
          Create User
        </Link>
      </div>

      <search>
        <form
          onSubmit={handleFilterSubmit}
          className="grid gap-4 rounded-xl border border-slate-200 bg-white p-4 shadow-sm sm:grid-cols-4 sm:items-end"
        >
          <div>
            <label htmlFor={searchId} className="block text-xs font-semibold text-slate-700">
              Search name or email
            </label>
            <input
              id={searchId}
              type="search"
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              placeholder="e.g. student@university.edu"
              className="mt-1 block w-full rounded-lg border border-slate-300 px-3 py-2 text-sm"
            />
          </div>

          <div>
            <label htmlFor={roleId} className="block text-xs font-semibold text-slate-700">
              Role
            </label>
            <select
              id={roleId}
              value={role}
              onChange={(e) => {
                setRole(e.target.value as UserRole | '');
                setPage(0);
              }}
              className="mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
            >
              <option value="">All roles</option>
              <option value="ADMIN">ADMIN</option>
              <option value="FACULTY">FACULTY</option>
              <option value="STUDENT">STUDENT</option>
            </select>
          </div>

          <div>
            <label htmlFor={statusId} className="block text-xs font-semibold text-slate-700">
              Account status
            </label>
            <select
              id={statusId}
              value={status}
              onChange={(e) => {
                setStatus(e.target.value as AccountStatus | '');
                setPage(0);
              }}
              className="mt-1 block w-full rounded-lg border border-slate-300 bg-white px-3 py-2 text-sm"
            >
              <option value="">All statuses</option>
              <option value="INVITED">INVITED</option>
              <option value="ACTIVE">ACTIVE</option>
              <option value="INACTIVE">INACTIVE</option>
              <option value="LOCKED_INTEGRITY">LOCKED_INTEGRITY</option>
            </select>
          </div>

          <button
            type="submit"
            className="rounded-lg bg-slate-900 px-4 py-2 text-sm font-semibold text-white hover:bg-slate-800"
          >
            Apply Filters
          </button>
        </form>
      </search>

      {error ? (
        <AlertBanner
          variant="error"
          message={error instanceof Error ? error.message : 'Failed to load users.'}
        />
      ) : null}

      <div className="rounded-xl border border-slate-200 bg-white p-5 shadow-sm">
        {isLoading ? (
          <p role="status" aria-live="polite" className="text-sm text-slate-600">
            Loading user directory...
          </p>
        ) : !data || data.items.length === 0 ? (
          <p className="text-sm text-slate-600">No users matched the current filters.</p>
        ) : (
          <>
            <div tabIndex={0} role="region" aria-label="User directory table" className="table-region">
              <table className="min-w-full divide-y divide-slate-200 text-left text-sm">
                <caption className="visually-hidden">Registered platform users</caption>
                <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                  <tr>
                    <th scope="col" className="px-3 py-3 font-semibold">Name</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Normalized Email</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Role</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Status</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Created</th>
                    <th scope="col" className="px-3 py-3 font-semibold">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {data.items.map((u) => (
                    <tr key={u.id} className="hover:bg-slate-50">
                      <th scope="row" className="px-3 py-3 font-medium text-slate-900">
                        {u.name}
                      </th>
                      <td className="px-3 py-3 font-mono text-xs text-slate-700">{u.email}</td>
                      <td className="px-3 py-3">
                        <RoleBadge role={u.role} />
                      </td>
                      <td className="px-3 py-3">
                        <AccountStatusBadge status={u.status} />
                      </td>
                      <td className="whitespace-nowrap px-3 py-3 text-xs text-slate-600">
                        {new Date(u.createdAt).toLocaleDateString()}
                      </td>
                      <td className="px-3 py-3">
                        <Link
                          to={`/admin/users/${u.id}`}
                          className="text-xs font-semibold text-navy-900 underline hover:text-navy-800"
                        >
                          Manage ({u.name})
                        </Link>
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
    </div>
  );
}
