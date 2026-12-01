import type { AccountStatus, LockStatus, UserRole } from '../types/api';

export function RoleBadge({ role }: { role: UserRole }) {
  const styles: Record<UserRole, string> = {
    ADMIN: 'bg-indigo-50 text-indigo-800 border-indigo-200',
    FACULTY: 'bg-sky-50 text-sky-800 border-sky-200',
    STUDENT: 'bg-slate-100 text-slate-800 border-slate-200',
  };
  return (
    <span className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-semibold ${styles[role]}`}>
      {role}
    </span>
  );
}

export function AccountStatusBadge({ status }: { status: AccountStatus }) {
  const styles: Record<AccountStatus, string> = {
    ACTIVE: 'bg-emerald-50 text-emerald-800 border-emerald-200',
    INVITED: 'bg-amber-50 text-amber-800 border-amber-200',
    INACTIVE: 'bg-slate-100 text-slate-700 border-slate-300',
    LOCKED_INTEGRITY: 'bg-red-50 text-red-800 border-red-200',
  };
  return (
    <span className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-semibold ${styles[status]}`}>
      {status}
    </span>
  );
}

export function LockStatusBadge({ status }: { status: LockStatus }) {
  const style =
    status === 'ACTIVE_LOCK'
      ? 'bg-red-50 text-red-800 border-red-200'
      : 'bg-emerald-50 text-emerald-800 border-emerald-200';
  return (
    <span className={`inline-flex items-center rounded-md border px-2 py-0.5 text-xs font-semibold ${style}`}>
      {status}
    </span>
  );
}
