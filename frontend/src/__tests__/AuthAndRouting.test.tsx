import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { ApiClientError } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import { authService } from '../services/authService';
import { workspaceService } from '../services/workspaceService';
import type { UserResponse } from '../types/api';

vi.mock('../services/authService', () => ({
  authService: {
    getCurrentUser: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
    changePassword: vi.fn(),
    activateAccount: vi.fn(),
  },
}));

vi.mock('../services/workspaceService', () => ({
  workspaceService: {
    getHealth: vi.fn(),
    getFacultyOverview: vi.fn(),
    getStudentOverview: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedWorkspaceService = vi.mocked(workspaceService);

function renderAppAt(initialPath: string) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false, refetchOnWindowFocus: false },
    },
  });

  return render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialPath]}>
          <AppRoutes />
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

function buildUser(overrides: Partial<UserResponse> = {}): UserResponse {
  return {
    id: '22222222-2222-2222-2222-222222222222',
    name: 'Test User',
    email: 'test@university.edu',
    role: 'STUDENT',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  };
}

describe('AuthAndRouting', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('redirects unauthenticated users accessing protected routes to /login', async () => {
    mockedAuthService.getCurrentUser.mockRejectedValueOnce(
      new ApiClientError({
        status: 401,
        errorCode: 'UNAUTHORIZED',
        message: 'Authentication required.',
      }),
    );

    renderAppAt('/admin');

    expect(
      await screen.findByRole('heading', { name: 'Sign in to your account' }),
    ).toBeInTheDocument();
  });

  it('enforces mandatory password change before accessing role workspaces', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(
      buildUser({ role: 'FACULTY', mustChangePassword: true }),
    );

    renderAppAt('/faculty');

    expect(
      await screen.findByRole('heading', { name: 'Change Password' }),
    ).toBeInTheDocument();
  });

  it('blocks student from /admin and renders unauthorized view with student nav only', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(
      buildUser({ name: 'Ada Student', role: 'STUDENT', mustChangePassword: false }),
    );

    renderAppAt('/admin');

    expect(
      await screen.findByRole('heading', { name: 'Access Denied' }),
    ).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Student Workspace' })).toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Dashboard' })).not.toBeInTheDocument();
    expect(screen.queryByRole('link', { name: 'Users' })).not.toBeInTheDocument();
  });

  it('renders faculty workspace overview from server endpoint for FACULTY role', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(
      buildUser({ name: 'Prof. Lovelace', role: 'FACULTY' }),
    );
    mockedWorkspaceService.getFacultyOverview.mockResolvedValueOnce({
      role: 'FACULTY',
      message: 'Faculty workspace authorized. Course and assessment tools arrive in Phase 2.',
      phaseStatus: 'PHASE_1_FOUNDATION_READY',
    });

    renderAppAt('/faculty');

    expect(
      await screen.findByText(
        'Faculty workspace authorized. Course and assessment tools arrive in Phase 2.',
      ),
    ).toBeInTheDocument();
    expect(screen.getByText(/Verified Server Role: FACULTY/i)).toBeInTheDocument();
  });
});
