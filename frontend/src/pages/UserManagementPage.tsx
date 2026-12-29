import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { FileSpreadsheet, Search, UserPlus } from 'lucide-react';
import { AccountStatusBadge, RoleBadge } from '../components/StatusBadge';
import { Button, buttonClasses } from '../components/ui/Button';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { PageHeader } from '../components/ui/PageHeader';
import { adminService } from '../services/adminService';
import type { AccountStatus, UserResponse, UserRole } from '../types/api';

const USER_COLUMNS: Array<DataTableColumn<UserResponse>> = [
  {
    id: 'name',
    header: 'Name',
    cell: (u) => <span className="font-semibold text-charcoal">{u.name}</span>,
  },
  {
    id: 'email',
    header: 'Normalized Email',
    cell: (u) => <span className="font-mono text-xs text-charcoal-muted">{u.email}</span>,
  },
  {
    id: 'role',
    header: 'Role',
    cell: (u) => <RoleBadge role={u.role} />,
  },
  {
    id: 'status',
    header: 'Status',
    cell: (u) => <AccountStatusBadge status={u.status} />,
  },
  {
    id: 'created',
    header: 'Created',
    cell: (u) => (
      <span className="whitespace-nowrap font-mono text-xs text-charcoal-subtle tabular-nums">
        {new Date(u.createdAt).toLocaleDateString()}
      </span>
    ),
  },
  {
    id: 'action',
    header: 'Action',
    align: 'right',
    cell: (u) => (
      <Link
        to={`/admin/users/${u.id}`}
        className="text-xs font-semibold text-lavender-deep underline hover:text-charcoal"
      >
        Manage ({u.name})
      </Link>
    ),
  },
];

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
      <PageHeader
        eyebrow="Administration"
        title="User Management"
        description="Manage administrator, faculty, and student accounts across the institution."
        actions={
          <div className="flex flex-wrap gap-2">
            <Link to="/admin/users/bulk-import" className={buttonClasses({ variant: 'outline' })}>
              <FileSpreadsheet className="h-4 w-4" aria-hidden="true" />
              Bulk Import
            </Link>
            <Link to="/admin/users/new" className={buttonClasses({ variant: 'primary' })}>
              <UserPlus className="h-4 w-4" aria-hidden="true" />
              Create User
            </Link>
          </div>
        }
      />

      <search>
        <form
          onSubmit={handleFilterSubmit}
          className="grid gap-4 border border-sand-line bg-sand p-4 sm:grid-cols-4 sm:items-end sm:p-5"
        >
          <div>
            <label htmlFor={searchId} className="block text-xs font-semibold text-charcoal">
              Search name or email
            </label>
            <input
              id={searchId}
              type="search"
              spellCheck={false}
              value={searchInput}
              onChange={(e) => setSearchInput(e.target.value)}
              placeholder="e.g. student@university.edu"
              className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal placeholder:text-charcoal-subtle focus:border-charcoal"
            />
          </div>

          <div>
            <label htmlFor={roleId} className="block text-xs font-semibold text-charcoal">
              Role
            </label>
            <select
              id={roleId}
              value={role}
              onChange={(e) => {
                setRole(e.target.value as UserRole | '');
                setPage(0);
              }}
              className="mt-1.5 block h-[38px] w-full rounded-control border border-sand-strong bg-cream px-3 text-sm text-charcoal focus:border-charcoal"
            >
              <option value="">All roles</option>
              <option value="ADMIN">ADMIN</option>
              <option value="FACULTY">FACULTY</option>
              <option value="STUDENT">STUDENT</option>
            </select>
          </div>

          <div>
            <label htmlFor={statusId} className="block text-xs font-semibold text-charcoal">
              Account status
            </label>
            <select
              id={statusId}
              value={status}
              onChange={(e) => {
                setStatus(e.target.value as AccountStatus | '');
                setPage(0);
              }}
              className="mt-1.5 block h-[38px] w-full rounded-control border border-sand-strong bg-cream px-3 text-sm text-charcoal focus:border-charcoal"
            >
              <option value="">All statuses</option>
              <option value="INVITED">INVITED</option>
              <option value="ACTIVE">ACTIVE</option>
              <option value="INACTIVE">INACTIVE</option>
              <option value="LOCKED_INTEGRITY">LOCKED_INTEGRITY</option>
            </select>
          </div>

          <Button type="submit" variant="primary" className="w-full sm:w-auto">
            <Search className="h-4 w-4" aria-hidden="true" />
            Apply Filters
          </Button>
        </form>
      </search>

      <DataTable
        columns={USER_COLUMNS}
        data={data?.items ?? []}
        getRowKey={(u) => u.id}
        caption="Registered platform users"
        ariaLabel="User directory table"
        isLoading={isLoading}
        loadingLabel="Loading user directory..."
        errorMessage={error ? (error instanceof Error ? error.message : 'Failed to load users.') : null}
        emptyTitle="No users matched the current filters"
        emptyDescription="Adjust search keywords, role, or account status filters to view matching records."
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