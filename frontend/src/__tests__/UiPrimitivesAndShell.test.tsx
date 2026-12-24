import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { DataTable } from '../components/ui/DataTable';
import { Tabs } from '../components/ui/Tabs';
import { AuthProvider } from '../context/AuthContext';
import { AppLayout } from '../layouts/AppLayout';
import { AdminDashboardPage } from '../pages/AdminDashboardPage';
import { FacultyLandingPage } from '../pages/FacultyLandingPage';
import { StudentLandingPage } from '../pages/StudentLandingPage';
import { adminService } from '../services/adminService';
import { authService } from '../services/authService';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import { studentLearningService } from '../services/studentLearningService';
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

vi.mock('../services/workspaceService', () => ({
  workspaceService: {
    getHealth: vi.fn(),
    getFacultyOverview: vi.fn(),
    getStudentOverview: vi.fn(),
  },
}));

vi.mock('../services/studentLearningService', () => ({
  studentLearningService: {
    listOfferings: vi.fn(),
    getWorkspace: vi.fn(),
  },
}));

vi.mock('../services/facultyControlPlaneService', () => ({
  facultyControlPlaneService: {
    listVisibleCourses: vi.fn(),
    listOfferings: vi.fn(),
    listMyEditPermissions: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedAdminService = vi.mocked(adminService);
const mockedWorkspaceService = vi.mocked(workspaceService);
const mockedStudentLearningService = vi.mocked(studentLearningService);
const mockedFacultyControlPlaneService = vi.mocked(facultyControlPlaneService);

function makeUser(overrides: Partial<UserResponse> = {}): UserResponse {
  return {
    id: '11111111-1111-1111-1111-111111111111',
    name: 'Dr. Alan Turing',
    email: 'turing@university.edu',
    role: 'ADMIN',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
    ...overrides,
  };
}

function renderShellRoute(initialPath: string) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  });

  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialPath]}>
          <Routes>
            <Route element={<AppLayout />}>
              <Route path="/admin" element={<AdminDashboardPage />} />
              <Route path="/admin/users" element={<div>Users Screen</div>} />
              <Route path="/admin/locks" element={<div>Locks Screen</div>} />
              <Route path="/faculty" element={<FacultyLandingPage />} />
              <Route path="/student" element={<StudentLandingPage />} />
              <Route path="/change-password" element={<div>Security Screen</div>} />
            </Route>
            <Route path="/login" element={<div>Signed Out Screen</div>} />
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe('Stage 3.2 UI Primitives & Application Shell', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('supports roving arrow, Home, and End keyboard navigation on Tabs', async () => {
    const user = userEvent.setup();
    render(
      <Tabs
        ariaLabel="Inspection sections"
        items={[
          { id: 'overview', label: 'Overview', content: <div>Overview Panel Content</div> },
          { id: 'locks', label: 'Lock History', content: <div>Lock History Panel Content</div> },
          { id: 'audit', label: 'Audit Meta', content: <div>Audit Meta Panel Content</div> },
        ]}
      />,
    );

    const overviewTab = screen.getByRole('tab', { name: 'Overview' });
    const locksTab = screen.getByRole('tab', { name: 'Lock History' });
    const auditTab = screen.getByRole('tab', { name: 'Audit Meta' });

    expect(overviewTab).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText('Overview Panel Content')).toBeVisible();

    overviewTab.focus();
    await user.keyboard('{ArrowRight}');
    expect(locksTab).toHaveFocus();
    expect(locksTab).toHaveAttribute('aria-selected', 'true');
    expect(screen.getByText('Lock History Panel Content')).toBeVisible();

    await user.keyboard('{End}');
    expect(auditTab).toHaveFocus();
    expect(screen.getByText('Audit Meta Panel Content')).toBeVisible();

    await user.keyboard('{Home}');
    expect(overviewTab).toHaveFocus();
    expect(screen.getByText('Overview Panel Content')).toBeVisible();
  });

  it('renders DataTable semantic headers, empty state, and error state', () => {
    const columns = [
      { id: 'name', header: 'Name', cell: (row: { id: string; name: string }) => row.name },
    ];

    const { rerender } = render(
      <DataTable
        columns={columns}
        data={[]}
        getRowKey={(r) => r.id}
        caption="Sample records"
        emptyTitle="No rows available"
      />,
    );
    expect(screen.getByText('No rows available')).toBeInTheDocument();

    rerender(
      <DataTable
        columns={columns}
        data={[{ id: '1', name: 'Row A' }]}
        getRowKey={(r) => r.id}
        caption="Sample records"
      />,
    );
    expect(screen.getByRole('columnheader', { name: 'Name' })).toBeInTheDocument();
    expect(screen.getByRole('cell', { name: 'Row A' })).toBeInTheDocument();

    rerender(
      <DataTable
        columns={columns}
        data={[]}
        getRowKey={(r) => r.id}
        caption="Sample records"
        errorMessage="Request failed cleanly"
      />,
    );
    expect(screen.getByRole('alert')).toHaveTextContent('Request failed cleanly');
  });

  it('renders breadcrumbs, current-user menu, mobile drawer, and live Admin dashboard', async () => {
    const user = userEvent.setup();
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(makeUser());
    mockedAuthService.logout.mockResolvedValueOnce();
    mockedAdminService.getDashboard.mockResolvedValueOnce({
      totalUsers: 24,
      activeUsers: 19,
      invitedUsers: 3,
      inactiveUsers: 1,
      lockedUsers: 1,
      totalAdmins: 2,
      totalFaculty: 5,
      totalStudents: 17,
      activeLockCount: 1,
      recentAuditLogs: [],
    });

    renderShellRoute('/admin');

    expect(await screen.findByRole('heading', { name: 'Administrative Dashboard' })).toBeInTheDocument();
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Administration');
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Dashboard');
    expect(screen.getByText('24')).toBeInTheDocument();
    const reviewLockLinks = screen.getAllByRole('link', { name: /Review Locks/i });
    expect(reviewLockLinks.length).toBeGreaterThanOrEqual(2);
    reviewLockLinks.forEach((link) => expect(link).toHaveAttribute('href', '/admin/locks'));

    // Open mobile drawer
    const drawerBtn = screen.getByRole('button', { name: 'Open navigation menu' });
    await user.click(drawerBtn);
    expect(screen.getByRole('navigation', { name: 'Mobile' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Close navigation drawer' }));
    await waitFor(() => {
      expect(screen.queryByRole('navigation', { name: 'Mobile' })).not.toBeInTheDocument();
    });

    // Open current-user menu and sign out
    const userMenuTrigger = screen.getByRole('button', { name: /Dr\. Alan Turing/i });
    await user.click(userMenuTrigger);
    const signOutMenuItem = screen.getByRole('menuitem', { name: 'Sign out' });
    await user.click(signOutMenuItem);
    expect(await screen.findByText('Signed Out Screen')).toBeInTheDocument();
  });

  it('renders Student dashboard with student-friendly copy and empty course state', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(
      makeUser({ name: 'Ada Student', email: 'ada@university.edu', role: 'STUDENT' }),
    );
    mockedWorkspaceService.getStudentOverview.mockResolvedValueOnce({
      role: 'STUDENT',
      message: 'Student workspace authorized.',
      phaseStatus: 'ACTIVE',
    });
    mockedStudentLearningService.listOfferings.mockResolvedValueOnce([]);

    renderShellRoute('/student');

    expect(
      await screen.findByRole('heading', { name: 'My Learning Dashboard' }),
    ).toBeInTheDocument();
    expect(screen.queryByText(/Verified Server Role/i)).not.toBeInTheDocument();
    expect(await screen.findByText('No courses yet')).toBeInTheDocument();
  });

  it('renders live Faculty workspace modules without Phase 1 placeholders', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(
      makeUser({ name: 'Dr. Ada Faculty', email: 'faculty@university.edu', role: 'FACULTY' }),
    );
    mockedWorkspaceService.getFacultyOverview.mockResolvedValueOnce({
      role: 'FACULTY',
      message: 'Faculty workspace connected to live offering and assessment services.',
      phaseStatus: 'ACTIVE',
    });
    mockedFacultyControlPlaneService.listVisibleCourses.mockResolvedValueOnce([]);
    mockedFacultyControlPlaneService.listOfferings.mockResolvedValueOnce([]);
    mockedFacultyControlPlaneService.listMyEditPermissions.mockResolvedValueOnce([]);

    renderShellRoute('/faculty');

    expect(
      await screen.findByText('Faculty workspace connected to live offering and assessment services.'),
    ).toBeInTheDocument();
    expect(screen.getByText(/Verified Server Role: FACULTY/i)).toBeInTheDocument();
    expect(screen.getByText('My Courses & Offerings')).toBeInTheDocument();
    expect(screen.getByText('Published Master Courses')).toBeInTheDocument();
    expect(screen.queryByText('Course & Chapter Authoring Not Yet Connected')).not.toBeInTheDocument();
    expect(screen.queryByText('Quiz & Java Assessment Review Unavailable')).not.toBeInTheDocument();
  });
});