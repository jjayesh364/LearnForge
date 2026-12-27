import { apiRequest, apiUpload } from '../api/client';
import { resolveApiUrl } from '../config/runtimeConfig';
import type {
  AccountLockResponse,
  AccountStatus,
  AdminDashboardResponse,
  AuditLogResponse,
  BulkImportDetailResponse,
  BulkImportExecuteRequest,
  BulkImportJobResponse,
  BulkImportPreviewResponse,
  CreateUserResponse,
  EmailOutboxSummaryResponse,
  IssuedTokenResponse,
  LockStatus,
  PagedResponse,
  PendingActivationItem,
  UserDetailResponse,
  UserResponse,
  UserRole,
} from '../types/api';

export interface CreateUserPayload {
  name: string;
  email: string;
  role: UserRole;
  registrationNumber?: string;
  facultyIdentifier?: string;
  department?: string;
  programme?: string;
  semester?: string;
  sectionGroup?: string;
  academicYear?: string;
  designation?: string;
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

  // Bulk Excel Import
  getBulkTemplateUrl(role: 'STUDENT' | 'FACULTY'): string {
    return resolveApiUrl(`/api/v1/admin/bulk-imports/templates/${role.toLowerCase()}`);
  },

  previewBulkImport(targetRole: 'STUDENT' | 'FACULTY', file: File): Promise<BulkImportPreviewResponse> {
    const formData = new FormData();
    formData.append('targetRole', targetRole);
    formData.append('file', file);
    return apiUpload<BulkImportPreviewResponse>('/api/v1/admin/bulk-imports/preview', formData);
  },

  executeBulkImport(payload: BulkImportExecuteRequest): Promise<BulkImportDetailResponse> {
    return apiRequest<BulkImportDetailResponse>('/api/v1/admin/bulk-imports/execute', {
      method: 'POST',
      body: payload,
    });
  },

  listBulkImports(limit = 25): Promise<BulkImportJobResponse[]> {
    return apiRequest<BulkImportJobResponse[]>(`/api/v1/admin/bulk-imports?limit=${limit}`);
  },

  getBulkImportDetail(importId: string): Promise<BulkImportDetailResponse> {
    return apiRequest<BulkImportDetailResponse>(
      `/api/v1/admin/bulk-imports/${encodeURIComponent(importId)}`,
    );
  },

  retryBulkImport(importId: string): Promise<BulkImportDetailResponse> {
    return apiRequest<BulkImportDetailResponse>(
      `/api/v1/admin/bulk-imports/${encodeURIComponent(importId)}/retry`,
      { method: 'POST' },
    );
  },

  getBulkErrorReportUrl(importId: string): string {
    return resolveApiUrl(`/api/v1/admin/bulk-imports/${encodeURIComponent(importId)}/error-report`);
  },

  // Email Outbox & Pending Activations
  listPendingActivations(page = 0, size = 50): Promise<PendingActivationItem[]> {
    return apiRequest<PendingActivationItem[]>(
      `/api/v1/admin/emails/pending-activations?page=${page}&size=${size}`,
    );
  },

  resendPendingActivation(userId: string): Promise<{ message: string; expiresAt: string }> {
    return apiRequest<{ message: string; expiresAt: string }>(
      `/api/v1/admin/emails/pending-activations/${encodeURIComponent(userId)}/resend`,
      { method: 'POST' },
    );
  },

  listEmailOutbox(limit = 50): Promise<EmailOutboxSummaryResponse[]> {
    return apiRequest<EmailOutboxSummaryResponse[]>(`/api/v1/admin/emails/outbox?limit=${limit}`);
  },

  retryEmailOutbox(outboxId: string): Promise<EmailOutboxSummaryResponse> {
    return apiRequest<EmailOutboxSummaryResponse>(
      `/api/v1/admin/emails/outbox/${encodeURIComponent(outboxId)}/retry`,
      { method: 'POST' },
    );
  },
};
