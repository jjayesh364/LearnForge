export type UserRole = 'ADMIN' | 'FACULTY' | 'STUDENT';

export type AccountStatus = 'INVITED' | 'ACTIVE' | 'INACTIVE' | 'LOCKED_INTEGRITY';

export type AuthTokenType = 'ACCOUNT_ACTIVATION' | 'PASSWORD_RESET';

export type LockSource = 'ADMIN_MANUAL' | 'INTEGRITY_ENGINE';

export type LockStatus = 'ACTIVE_LOCK' | 'UNLOCKED';

export interface UserResponse {
  id: string;
  name: string;
  email: string;
  role: UserRole;
  status: AccountStatus;
  mustChangePassword: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface IssuedTokenResponse {
  oneTimeToken: string;
  tokenType: AuthTokenType;
  expiresAt: string;
}

export interface CreateUserResponse {
  user: UserResponse;
  provisioningToken: IssuedTokenResponse;
}

export interface AccountLockResponse {
  id: string;
  userId: string;
  userName: string;
  userEmail: string;
  lockSource: LockSource;
  lockReason: string;
  status: LockStatus;
  lockedByUserId: string | null;
  lockedByName: string | null;
  lockedAt: string;
  unlockedByUserId: string | null;
  unlockedByName: string | null;
  unlockedAt: string | null;
  resolutionReason: string | null;
}

export interface UserDetailResponse {
  user: UserResponse;
  lockHistory: AccountLockResponse[];
}

export interface AuditLogResponse {
  id: string;
  actorUserId: string | null;
  action: string;
  entityType: string;
  entityId: string | null;
  details: string | null;
  ipAddress: string | null;
  createdAt: string;
}

export interface AdminDashboardResponse {
  totalUsers: number;
  activeUsers: number;
  invitedUsers: number;
  inactiveUsers: number;
  lockedUsers: number;
  totalAdmins: number;
  totalFaculty: number;
  totalStudents: number;
  activeLockCount: number;
  recentAuditLogs: AuditLogResponse[];
}

export interface PagedResponse<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface HealthResponse {
  status: string;
  database: string;
  timestamp: string;
}

export interface RoleOverviewResponse {
  role: string;
  message: string;
  phaseStatus: string;
}

export interface ApiErrorPayload {
  timestamp?: string;
  status: number;
  errorCode: string;
  message: string;
  path?: string;
  fieldErrors?: Record<string, string> | null;
}
