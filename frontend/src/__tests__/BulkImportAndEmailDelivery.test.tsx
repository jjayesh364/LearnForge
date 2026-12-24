import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AdminBulkImportPage } from '../pages/AdminBulkImportPage';
import { AdminEmailDeliveryPage } from '../pages/AdminEmailDeliveryPage';
import { ForgotPasswordPage } from '../pages/ForgotPasswordPage';
import { adminService } from '../services/adminService';
import { authService } from '../services/authService';

vi.mock('../services/adminService', () => ({
  adminService: {
    getBulkTemplateUrl: vi.fn((role: string) => `/api/v1/admin/bulk-imports/templates/${role.toLowerCase()}`),
    getBulkErrorReportUrl: vi.fn((id: string) => `/api/v1/admin/bulk-imports/${id}/error-report`),
    previewBulkImport: vi.fn(),
    executeBulkImport: vi.fn(),
    listBulkImports: vi.fn(),
    getBulkImportDetail: vi.fn(),
    retryBulkImport: vi.fn(),
    listPendingActivations: vi.fn(),
    resendPendingActivation: vi.fn(),
    listEmailOutbox: vi.fn(),
    retryEmailOutbox: vi.fn(),
  },
}));

vi.mock('../services/authService', () => ({
  authService: {
    forgotPassword: vi.fn(),
    resendActivation: vi.fn(),
  },
}));

const mockedAdmin = vi.mocked(adminService);
const mockedAuth = vi.mocked(authService);

function renderWithQuery(ui: React.ReactNode) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <MemoryRouter>{ui}</MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('Bulk Import, Email Delivery, and Account Recovery', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAdmin.listBulkImports.mockResolvedValue([]);
    mockedAdmin.listPendingActivations.mockResolvedValue([]);
    mockedAdmin.listEmailOutbox.mockResolvedValue([]);
  });

  it('previews and executes a student Excel bulk import and handles partial failures', async () => {
    const user = userEvent.setup();
    mockedAdmin.previewBulkImport.mockResolvedValue({
      targetRole: 'STUDENT',
      filename: 'students.xlsx',
      totalRows: 2,
      validCount: 1,
      invalidCount: 1,
      rows: [
        {
          rowNumber: 2,
          fullName: 'Ada Lovelace',
          email: 'ada@university.edu',
          identifier: 'REG-1',
          department: 'CSE',
          programme: 'B.Tech',
          semester: '3',
          sectionGroup: 'A',
          academicYear: '2026',
          designation: null,
          valid: true,
          errors: [],
        },
        {
          rowNumber: 3,
          fullName: 'Bad Row',
          email: 'bad',
          identifier: '',
          department: 'CSE',
          programme: null,
          semester: null,
          sectionGroup: null,
          academicYear: null,
          designation: null,
          valid: false,
          errors: ['Valid email address is required.'],
        },
      ],
    });
    mockedAdmin.executeBulkImport.mockResolvedValue({
      job: {
        id: 'imp-1',
        targetRole: 'STUDENT',
        originalFilename: 'students.xlsx',
        uploadedByUserId: 'admin-1',
        status: 'PARTIAL_FAILURE',
        totalRows: 2,
        createdCount: 1,
        failedCount: 1,
        skippedCount: 0,
        createdAt: '2026-12-24T10:00:00Z',
      },
      rows: [],
    });

    renderWithQuery(<AdminBulkImportPage />);

    expect(screen.getByRole('link', { name: /Student Template/i })).toHaveAttribute(
      'href',
      '/api/v1/admin/bulk-imports/templates/student',
    );
    expect(screen.getByRole('link', { name: /Faculty Template/i })).toHaveAttribute(
      'href',
      '/api/v1/admin/bulk-imports/templates/faculty',
    );

    const fileInput = screen.getByLabelText(/Excel workbook/i);
    const file = new File(['xlsx'], 'students.xlsx', {
      type: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    });
    await user.upload(fileInput, file);
    await user.click(screen.getByRole('button', { name: /Preview Excel Rows/i }));

    expect(await screen.findByText('Ada Lovelace')).toBeInTheDocument();
    expect(screen.getByText('Valid email address is required.')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Confirm & Import Users/i }));
    await waitFor(() => {
      expect(mockedAdmin.executeBulkImport).toHaveBeenCalledTimes(1);
    });
    expect(
      await screen.findByText(/Import completed: 1 created, 1 failed/i),
    ).toBeInTheDocument();
  });

  it('displays pending activations, allows resending, and retries failed outbox emails', async () => {
    const user = userEvent.setup();
    mockedAdmin.listPendingActivations.mockResolvedValue([
      {
        userId: 'u-1',
        name: 'Grace Hopper',
        email: 'grace@university.edu',
        role: 'FACULTY',
        createdAt: '2026-12-24T09:00:00Z',
        latestEmail: {
          id: 'out-1',
          recipientUserId: 'u-1',
          recipientEmail: 'grace@university.edu',
          emailType: 'FACULTY_ACTIVATION',
          subject: 'Welcome',
          status: 'FAILED',
          attemptCount: 5,
          maxAttempts: 5,
          nextAttemptAt: null,
          lastAttemptAt: '2026-12-24T09:05:00Z',
          sentAt: null,
          failureCategory: 'TRANSIENT_SMTP_ERROR',
          lastError: 'Temporary SMTP delivery failure.',
          createdAt: '2026-12-24T09:00:00Z',
        },
      },
    ]);
    mockedAdmin.resendPendingActivation.mockResolvedValue({
      message: 'Activation email queued for delivery.',
      expiresAt: '2026-12-25T09:00:00Z',
    });

    renderWithQuery(<AdminEmailDeliveryPage />);

    expect(screen.getByRole('tab', { name: /Pending Activations/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Email Outbox/i })).toBeInTheDocument();
    expect(screen.queryByRole('tab', { name: /Dev Mail Capture/i })).not.toBeInTheDocument();
    expect(screen.queryByText(/Dev Mail Capture/i)).not.toBeInTheDocument();

    expect(await screen.findByText('Grace Hopper')).toBeInTheDocument();
    expect(screen.getByText('Email: FAILED')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Resend Activation/i }));
    await waitFor(() => {
      expect(mockedAdmin.resendPendingActivation).toHaveBeenCalledWith('u-1');
    });
    expect(await screen.findByText('Activation email queued for delivery.')).toBeInTheDocument();
  });

  it('submits self-service password reset and activation resend requests', async () => {
    const user = userEvent.setup();
    mockedAuth.forgotPassword.mockResolvedValue({
      message: 'If an active account exists for that email address, password reset instructions have been sent.',
    });
    mockedAuth.resendActivation.mockResolvedValue({
      message: 'If an account awaiting activation exists for that email address, a new activation email has been sent.',
    });

    renderWithQuery(<ForgotPasswordPage />);

    await user.type(screen.getByLabelText(/Institutional email address/i), 'student@university.edu');
    await user.click(screen.getByRole('button', { name: /Send Reset Link/i }));
    expect(
      await screen.findByText(/password reset instructions have been sent/i),
    ).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Resend Activation' }));
    await user.type(screen.getByLabelText(/Institutional email address/i), 'invited@university.edu');
    await user.click(screen.getByRole('button', { name: /Resend Activation Email/i }));
    expect(
      await screen.findByText(/new activation email has been sent/i),
    ).toBeInTheDocument();
  });
});
