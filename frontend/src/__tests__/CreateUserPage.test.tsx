import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { CreateUserPage } from '../pages/CreateUserPage';
import { adminService } from '../services/adminService';

vi.mock('../services/adminService', () => ({
  adminService: {
    getDashboard: vi.fn(),
    listUsers: vi.fn(),
    createUser: vi.fn(),
    getUserDetail: vi.fn(),
    updateUserStatus: vi.fn(),
    reissueToken: vi.fn(),
    listLocks: vi.fn(),
    lockAccount: vi.fn(),
    unlockAccount: vi.fn(),
    listAuditLogs: vi.fn(),
  },
}));

const mockedAdminService = vi.mocked(adminService);

describe('CreateUserPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('provisions an invited user and displays the one-time activation link', async () => {
    const user = userEvent.setup();
    mockedAdminService.createUser.mockResolvedValueOnce({
      user: {
        id: '33333333-3333-3333-3333-333333333333',
        name: 'Grace Hopper',
        email: 'grace@university.edu',
        role: 'FACULTY',
        status: 'INVITED',
        mustChangePassword: true,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      provisioningToken: {
        oneTimeToken: 'one-time-token-value-123',
        tokenType: 'ACCOUNT_ACTIVATION',
        expiresAt: '2026-01-02T00:00:00Z',
      },
    });

    render(
      <MemoryRouter>
        <CreateUserPage />
      </MemoryRouter>,
    );

    await user.type(screen.getByLabelText(/Full name/i), 'Grace Hopper');
    await user.type(screen.getByLabelText(/Institutional email/i), 'grace@university.edu');
    await user.selectOptions(screen.getByLabelText(/Assigned role/i), 'FACULTY');
    await user.click(screen.getByRole('button', { name: 'Create Account & Generate Token' }));

    await waitFor(() => {
      expect(mockedAdminService.createUser).toHaveBeenCalledWith({
        name: 'Grace Hopper',
        email: 'grace@university.edu',
        role: 'FACULTY',
      });
    });

    expect(
      await screen.findByText(/Account Provisioned: Grace Hopper \(grace@university\.edu\)/),
    ).toBeInTheDocument();
    expect(
      screen.getByText(/\/activate\?token=one-time-token-value-123/),
    ).toBeInTheDocument();
  });

  it('renders API conflict error when institutional email already exists', async () => {
    const user = userEvent.setup();
    mockedAdminService.createUser.mockRejectedValueOnce(
      new ApiClientError({
        status: 409,
        errorCode: 'DUPLICATE_RESOURCE',
        message: 'An account with this email already exists.',
      }),
    );

    render(
      <MemoryRouter>
        <CreateUserPage />
      </MemoryRouter>,
    );

    await user.type(screen.getByLabelText(/Full name/i), 'Duplicate Student');
    await user.type(screen.getByLabelText(/Institutional email/i), 'dup@university.edu');
    await user.click(screen.getByRole('button', { name: 'Create Account & Generate Token' }));

    expect(
      await screen.findByText('An account with this email already exists.'),
    ).toBeInTheDocument();
  });
});
