import { apiRequest, resetCsrfCache } from '../api/client';
import type { UserResponse } from '../types/api';

export interface LoginPayload {
  email: string;
  password: string;
}

export interface ChangePasswordPayload {
  currentPassword: string;
  newPassword: string;
}

export interface ActivateAccountPayload {
  token: string;
  newPassword: string;
}

export const authService = {
  async login(payload: LoginPayload): Promise<UserResponse> {
    const user = await apiRequest<UserResponse>('/api/v1/auth/login', {
      method: 'POST',
      body: payload,
    });
    resetCsrfCache();
    return user;
  },

  async logout(): Promise<void> {
    await apiRequest<{ message: string }>('/api/v1/auth/logout', { method: 'POST' });
    resetCsrfCache();
  },

  async getCurrentUser(): Promise<UserResponse> {
    return apiRequest<UserResponse>('/api/v1/auth/me');
  },

  async changePassword(payload: ChangePasswordPayload): Promise<{ message: string }> {
    const result = await apiRequest<{ message: string }>('/api/v1/auth/change-password', {
      method: 'POST',
      body: payload,
    });
    resetCsrfCache();
    return result;
  },

  async activateAccount(payload: ActivateAccountPayload): Promise<UserResponse> {
    return apiRequest<UserResponse>('/api/v1/auth/activate', {
      method: 'POST',
      body: payload,
    });
  },

  async forgotPassword(email: string): Promise<{ message: string }> {
    return apiRequest<{ message: string }>('/api/v1/auth/forgot-password', {
      method: 'POST',
      body: { email },
    });
  },

  async resendActivation(email: string): Promise<{ message: string }> {
    return apiRequest<{ message: string }>('/api/v1/auth/resend-activation', {
      method: 'POST',
      body: { email },
    });
  },
};
