import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import { LoginPage } from '../pages/LoginPage';
import { authService } from '../services/authService';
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

const mockedAuthService = vi.mocked(authService);

function renderLogin() {
  return render(
    <AuthProvider>
      <MemoryRouter initialEntries={['/login']}>
        <Routes>
          <Route path="/login" element={<LoginPage />} />
          <Route path="/admin" element={<div>Admin Home</div>} />
          <Route path="/change-password" element={<div>Change Password Flow</div>} />
        </Routes>
      </MemoryRouter>
    </AuthProvider>,
  );
}

describe('LoginPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuthService.getCurrentUser.mockRejectedValue(
      new ApiClientError({
        status: 401,
        errorCode: 'UNAUTHORIZED',
        message: 'Not signed in.',
      }),
    );
  });

  it('validates email and password fields on blur and submit', async () => {
    const user = userEvent.setup();
    renderLogin();

    const emailInput = await screen.findByLabelText(/Email address/i);
    await user.type(emailInput, 'not-an-email');
    await user.tab();

    expect(
      screen.getByText('Please enter a valid institutional email address.'),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Sign In' }));
    expect(screen.getByText('Please enter your password.')).toBeInTheDocument();
    expect(mockedAuthService.login).not.toHaveBeenCalled();
  });

  it('displays backend authentication errors without leaking sensitive details', async () => {
    const user = userEvent.setup();
    mockedAuthService.login.mockRejectedValueOnce(
      new ApiClientError({
        status: 401,
        errorCode: 'AUTHENTICATION_FAILED',
        message: 'Invalid email or password.',
      }),
    );

    renderLogin();

    await user.type(await screen.findByLabelText(/Email address/i), 'user@university.edu');
    await user.type(screen.getByLabelText(/^Password/i), 'WrongPassword123!');
    await user.click(screen.getByRole('button', { name: 'Sign In' }));

    expect(await screen.findByText('Invalid email or password.')).toBeInTheDocument();
  });

  it('redirects authenticated user to role workspace or mandatory password change', async () => {
    const user = userEvent.setup();
    const adminUser: UserResponse = {
      id: '11111111-1111-1111-1111-111111111111',
      name: 'Platform Admin',
      email: 'admin@university.edu',
      role: 'ADMIN',
      status: 'ACTIVE',
      mustChangePassword: false,
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
    };
    mockedAuthService.login.mockResolvedValueOnce(adminUser);

    renderLogin();

    await user.type(await screen.findByLabelText(/Email address/i), '  admin@university.edu ');
    await user.type(screen.getByLabelText(/^Password/i), 'StrongPass123!');
    await user.click(screen.getByRole('button', { name: 'Sign In' }));

    await waitFor(() => {
      expect(mockedAuthService.login).toHaveBeenCalledWith({
        email: 'admin@university.edu',
        password: 'StrongPass123!',
      });
    });
    expect(await screen.findByText('Admin Home')).toBeInTheDocument();
  });
});
