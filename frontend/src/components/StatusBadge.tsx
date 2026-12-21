import { CheckCircle2, Clock, Lock, ShieldAlert, Unlock, UserCheck, UserMinus } from 'lucide-react';
import type { AccountStatus, LockStatus, UserRole } from '../types/api';
import { StatusPill, type PillTone } from './ui/StatusPill';

export function RoleBadge({ role }: { role: UserRole }) {
  const toneMap: Record<UserRole, PillTone> = {
    ADMIN: 'charcoal',
    FACULTY: 'lavender',
    STUDENT: 'mustard',
  };
  return <StatusPill label={role} tone={toneMap[role]} />;
}

export function AccountStatusBadge({ status }: { status: AccountStatus }) {
  const config: Record<AccountStatus, { tone: PillTone; icon: JSX.Element }> = {
    ACTIVE: {
      tone: 'success',
      icon: <UserCheck className="h-3 w-3" />,
    },
    INVITED: {
      tone: 'mustard',
      icon: <Clock className="h-3 w-3" />,
    },
    INACTIVE: {
      tone: 'neutral',
      icon: <UserMinus className="h-3 w-3" />,
    },
    LOCKED_INTEGRITY: {
      tone: 'danger',
      icon: <ShieldAlert className="h-3 w-3" />,
    },
  };
  const { tone, icon } = config[status];
  return <StatusPill label={status} tone={tone} icon={icon} />;
}

export function LockStatusBadge({ status }: { status: LockStatus }) {
  if (status === 'ACTIVE_LOCK') {
    return <StatusPill label={status} tone="danger" icon={<Lock className="h-3 w-3" />} />;
  }
  return <StatusPill label={status} tone="success" icon={<Unlock className="h-3 w-3" />} />;
}

export function VerificationBadge({ label }: { label: string }) {
  return <StatusPill label={label} tone="lavender" icon={<CheckCircle2 className="h-3 w-3" />} />;
}