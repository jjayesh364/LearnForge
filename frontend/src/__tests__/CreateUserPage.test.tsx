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

  it('provisions a faculty account with role-specific fields and displays activation details', async () => {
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

    // Default STUDENT form shows student academic fields
    expect(screen.getByLabelText(/Registration number/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/Programme/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/Semester/i)).toBeInTheDocument();

    await user.type(screen.getByLabelText(/Full name/i), 'Grace Hopper');
    await user.type(screen.getByLabelText(/Institutional email/i), 'grace@university.edu');
    await user.selectOptions(screen.getByLabelText(/Assigned role/i), 'FACULTY');

    // Student-only fields hidden for FACULTY
    expect(screen.queryByLabelText(/Registration number/i)).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/Programme/i)).not.toBeInTheDocument();

    await user.type(screen.getByLabelText(/Faculty identifier/i), 'FAC2026001');
    await user.type(screen.getByLabelText(/Department/i), 'Computer Science');
    await user.type(screen.getByLabelText(/Designation/i), 'Professor');

    await user.click(screen.getByRole('button', { name: 'Create Account & Send Activation' }));

    await waitFor(() => {
      expect(mockedAdminService.createUser).toHaveBeenCalledWith({
        name: 'Grace Hopper',
        email: 'grace@university.edu',
        role: 'FACULTY',
        facultyIdentifier: 'FAC2026001',
        department: 'Computer Science',
        designation: 'Professor',
      });
    });

    expect(
      await screen.findByText(/Account Provisioned: Grace Hopper \(grace@university\.edu\)/),
    ).toBeInTheDocument();
    expect(
      screen.getByText(/\/activate\?token=one-time-token-value-123/),
    ).toBeInTheDocument();
  });

  it('validates required student fields and submits complete student profile', async () => {
    const user = userEvent.setup();
    mockedAdminService.createUser.mockResolvedValueOnce({
      user: {
        id: '44444444-4444-4444-4444-444444444444',
        name: 'Ada Lovelace',
        email: 'ada@university.edu',
        role: 'STUDENT',
        status: 'INVITED',
        mustChangePassword: true,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      provisioningToken: {
        oneTimeToken: '',
        tokenType: 'ACCOUNT_ACTIVATION',
        expiresAt: '2026-01-02T00:00:00Z',
      },
    });

    render(
      <MemoryRouter>
        <CreateUserPage />
      </MemoryRouter>,
    );

    await user.type(screen.getByLabelText(/Full name/i), 'Ada Lovelace');
    await user.type(screen.getByLabelText(/Institutional email/i), 'ada@university.edu');
    await user.click(screen.getByRole('button', { name: 'Create Account & Send Activation' }));

    expect(await screen.findByText('Student registration number is required.')).toBeInTheDocument();

    await user.type(screen.getByLabelText(/Registration number/i), 'REG2026001');
    await user.type(screen.getByLabelText(/Department/i), 'Computer Science');
    await user.type(screen.getByLabelText(/Programme/i), 'B.Tech CSE');
    await user.selectOptions(screen.getByLabelText(/Semester/i), 'Semester 3');
    await user.type(screen.getByLabelText(/Section \/ Group/i), 'Section A');
    await user.type(screen.getByLabelText(/Academic year/i), '2026-2027');

    await user.click(screen.getByRole('button', { name: 'Create Account & Send Activation' }));

    await waitFor(() => {
      expect(mockedAdminService.createUser).toHaveBeenCalledWith({
        name: 'Ada Lovelace',
        email: 'ada@university.edu',
        role: 'STUDENT',
        registrationNumber: 'REG2026001',
        department: 'Computer Science',
        programme: 'B.Tech CSE',
        semester: 'Semester 3',
        sectionGroup: 'Section A',
        academicYear: '2026-2027',
      });
    });

    expect(
      await screen.findByText(/Account Provisioned: Ada Lovelace \(ada@university\.edu\)/),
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
    await user.type(screen.getByLabelText(/Registration number/i), 'REG-DUP');
    await user.type(screen.getByLabelText(/Department/i), 'CSE');
    await user.type(screen.getByLabelText(/Programme/i), 'B.Tech');
    await user.selectOptions(screen.getByLabelText(/Semester/i), 'Semester 1');
    await user.click(screen.getByRole('button', { name: 'Create Account & Send Activation' }));

    expect(
      await screen.findByText('An account with this email already exists.'),
    ).toBeInTheDocument();
  });
});
