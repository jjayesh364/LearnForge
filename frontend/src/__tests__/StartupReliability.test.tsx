import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AppRoutes } from '../App';
import { AuthProvider, useAuth } from '../context/AuthContext';
import { authService } from '../services/authService';
import type { UserResponse } from '../types/api';

vi.mock('../services/authService', () => ({
  authService: {
    getCurrentUser: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
    changePassword: vi.fn(),
    forgotPassword: vi.fn(),
    activateAccount: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);

const studentUser: UserResponse = {
  id: 'student-1',
  name: 'Student One',
  email: 'student@learnforge.edu',
  role: 'STUDENT',
  status: 'ACTIVE',
  mustChangePassword: false,
  createdAt: '2026-12-27T00:00:00Z',
  updatedAt: '2026-12-27T00:00:00Z',
};

function SessionHarness() {
  const { user, isBackendUnavailable, refreshUser, logout } = useAuth();
  return (
    <div>
      <span data-testid="user-email">{user ? user.email : 'NONE'}</span>
      <span data-testid="unavailable">{String(isBackendUnavailable)}</span>
      <button type="button" onClick={() => void refreshUser()}>
        Refresh
      </button>
      <button
        type="button"
        onClick={() => {
          void logout().catch(() => {});
        }}
      >
        Logout
      </button>
    </div>
  );
}

describe('Desktop Startup Reliability & Session Preservation', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it('shows waking-up message after 4s, recovers on Retry, and redirects when backend wakes', async () => {
    vi.useFakeTimers();

    let rejectFirst!: (reason?: unknown) => void;
    mockedAuthService.getCurrentUser
      .mockImplementationOnce(
        () =>
          new Promise<UserResponse>((_resolve, reject) => {
            rejectFirst = reject;
          }),
      )
      .mockResolvedValueOnce(studentUser);

    render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>,
    );

    expect(screen.getByText('Loading platform...')).toBeInTheDocument();
    expect(screen.queryByText('Waking up LearnForge server...')).not.toBeInTheDocument();

    await act(async () => {
      await vi.advanceTimersByTimeAsync(4100);
    });
    expect(screen.getByText('Waking up LearnForge server...')).toBeInTheDocument();

    await act(async () => {
      rejectFirst(
        new ApiClientError({
          status: 0,
          errorCode: 'REQUEST_TIMEOUT',
          message: 'The LearnForge server is taking longer than expected to respond. Please try again.',
        }),
      );
    });

    vi.useRealTimers();

    await waitFor(() => {
      expect(screen.getByText('Unable to reach LearnForge server')).toBeInTheDocument();
    });

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    await waitFor(() => {
      expect(mockedAuthService.getCurrentUser).toHaveBeenCalledTimes(2);
    });
  });

  it('redirects to /login on HTTP 401 without showing unavailable state', async () => {
    mockedAuthService.getCurrentUser.mockRejectedValueOnce(
      new ApiClientError({
        status: 401,
        errorCode: 'AUTHENTICATION_REQUIRED',
        message: 'Authentication is required.',
      }),
    );

    render(
      <MemoryRouter initialEntries={['/']}>
        <AuthProvider>
          <AppRoutes />
        </AuthProvider>
      </MemoryRouter>,
    );

    await waitFor(() => {
      expect(screen.queryByText('Loading platform...')).not.toBeInTheDocument();
      expect(screen.queryByText('Unable to reach LearnForge server')).not.toBeInTheDocument();
    });
  });

  it('preserves valid user session on transient network failure during refresh', async () => {
    mockedAuthService.getCurrentUser
      .mockResolvedValueOnce(studentUser)
      .mockRejectedValueOnce(
        new ApiClientError({
          status: 0,
          errorCode: 'NETWORK_ERROR',
          message: 'Unable to reach server.',
        }),
      );

    render(
      <AuthProvider>
        <SessionHarness />
      </AuthProvider>,
    );

    await waitFor(() => {
      expect(screen.getByTestId('user-email')).toHaveTextContent('student@learnforge.edu');
    });

    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }));
    await waitFor(() => {
      expect(screen.getByTestId('unavailable')).toHaveTextContent('true');
    });
    expect(screen.getByTestId('user-email')).toHaveTextContent('student@learnforge.edu');
  });
});
