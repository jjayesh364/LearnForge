import { apiRequest } from '../api/client';
import type {
  AccountLockResponse,
  AccountStatus,
  AdminDashboardResponse,
  AuditLogResponse,
  CreateUserResponse,
  IssuedTokenResponse,
  LockStatus,
  PagedResponse,
  UserDetailResponse,
  UserResponse,
  UserRole,
} from '../types/api';

export interface CreateUserPayload {
  name: string;
  email: string;
  role: UserRole;
}

export interface ListUsersParams {
  role?: UserRole | '';
  status?: AccountStatus | '';
  search?: string;
  page?: number;
  size?: number;
}

export const adminService = {
  getDashboard(): Promise<AdminDashboardResponse> {
    return apiRequest<AdminDashboardResponse>('/api/v1/admin/dashboard');
  },

  listUsers(params: ListUsersParams = {}): Promise<PagedResponse<UserResponse>> {
    const qs = new URLSearchParams();
    if (params.role) qs.set('role', params.role);
    if (params.status) qs.set('status', params.status);
    if (params.search?.trim()) qs.set('search', params.search.trim());
    qs.set('page', String(params.page ?? 0));
    qs.set('size', String(params.size ?? 20));
    return apiRequest<PagedResponse<UserResponse>>(`/api/v1/admin/users?${qs.toString()}`);
  },

  createUser(payload: CreateUserPayload): Promise<CreateUserResponse> {
    return apiRequest<CreateUserResponse>('/api/v1/admin/users', {
      method: 'POST',
      body: payload,
    });
  },

  getUserDetail(id: string): Promise<UserDetailResponse> {
    return apiRequest<UserDetailResponse>(`/api/v1/admin/users/${encodeURIComponent(id)}`);
  },

  updateUserStatus(id: string, status: 'ACTIVE' | 'INACTIVE'): Promise<UserResponse> {
    return apiRequest<UserResponse>(`/api/v1/admin/users/${encodeURIComponent(id)}/status`, {
      method: 'PATCH',
      body: { status },
    });
  },

  reissueToken(id: string): Promise<IssuedTokenResponse> {
    return apiRequest<IssuedTokenResponse>(`/api/v1/admin/users/${encodeURIComponent(id)}/reissue-token`, {
      method: 'POST',
    });
  },

  listLocks(status?: LockStatus | '', page = 0, size = 20): Promise<PagedResponse<AccountLockResponse>> {
    const qs = new URLSearchParams();
    if (status) qs.set('status', status);
    qs.set('page', String(page));
    qs.set('size', String(size));
    return apiRequest<PagedResponse<AccountLockResponse>>(`/api/v1/admin/locks?${qs.toString()}`);
  },

  lockAccount(userId: string, lockReason: string): Promise<AccountLockResponse> {
    return apiRequest<AccountLockResponse>(`/api/v1/admin/users/${encodeURIComponent(userId)}/lock`, {
      method: 'POST',
      body: { lockReason },
    });
  },

  unlockAccount(lockId: string, resolutionReason: string): Promise<AccountLockResponse> {
    return apiRequest<AccountLockResponse>(`/api/v1/admin/locks/${encodeURIComponent(lockId)}/unlock`, {
      method: 'POST',
      body: { resolutionReason },
    });
  },

  listAuditLogs(params: { action?: string; entityType?: string; page?: number; size?: number } = {}): Promise<
    PagedResponse<AuditLogResponse>
  > {
    const qs = new URLSearchParams();
    if (params.action?.trim()) qs.set('action', params.action.trim());
    if (params.entityType?.trim()) qs.set('entityType', params.entityType.trim());
    qs.set('page', String(params.page ?? 0));
    qs.set('size', String(params.size ?? 25));
    return apiRequest<PagedResponse<AuditLogResponse>>(`/api/v1/admin/audit-logs?${qs.toString()}`);
  },
};
