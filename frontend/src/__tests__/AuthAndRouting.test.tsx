import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { ApiClientError } from '../api/client';
import { AuthProvider, useAuth } from '../context/AuthContext';
import { adminService } from '../services/adminService';
import { authService } from '../services/authService';
import { studentLearningService } from '../services/studentLearningService';
import { workspaceService } from '../services/workspaceService';
import type { StudentOfferingSummaryResponse, UserResponse } from '../types/api';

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

vi.mock('../services/studentLearningService', () => ({
  studentLearningService: {
    listOfferings: vi.fn(),
    getWorkspace: vi.fn(),
    getChapterDetail: vi.fn(),
    getQuizDetail: vi.fn(),
    submitQuizAttempt: vi.fn(),
    getQuizAttemptResult: vi.fn(),
    getCodingSubmissions: vi.fn(),
    submitCoding: vi.fn(),
    getCodingSubmissionDetail: vi.fn(),
    cancelCodingSubmission: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedAdminService = vi.mocked(adminService);
const mockedStudentService = vi.mocked(studentLearningService);
const mockedWorkspaceService = vi.mocked(workspaceService);

function renderAppAt(initialPath: string, sharedClient?: QueryClient) {
  const queryClient =
    sharedClient ??
    new QueryClient({
      defaultOptions: {
        queries: { retry: false, refetchOnWindowFocus: false },
      },
    });

  const view = render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialPath]}>
          <AppRoutes />
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );

  return { queryClient, ...view };
}

function createDeferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function buildStudentOffering(id: string, code: string, title: string): StudentOfferingSummaryResponse {
  return {
    offeringId: id,
    courseId: `course-${id}`,
    courseCode: code,
    courseTitle: title,
    offeringTitle: `${title} Section 1`,
    academicTerm: 'Fall 2026',
    offeringStatus: 'ACTIVE',
    offeringVersionId: `ov-${id}`,
    courseVersionId: `cv-${id}`,
    versionNumber: 1,
    courseVersionStatus: 'PUBLISHED',
    enrollmentId: `enr-${id}`,
    enrollmentStatus: 'ACTIVE',
    enrolledAt: '2026-01-01T00:00:00Z',
    endedAt: null,
    endedReason: null,
    totalChapters: 1,
    unlockedChapters: 1,
    nextDeadlineAt: null,
    accessibleForLearning: true,
  };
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

describe('AuthContext QueryClient cache isolation', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuthService.logout.mockResolvedValue();
  });

  it('clears cached student queries on logout and prevents Student A data or workspace fetches for Student B', async () => {
    const user = userEvent.setup();
    const studentA = buildUser({
      id: 'aaaaaaaa-1111-1111-1111-111111111111',
      name: 'Alice Student',
      email: 'alice@university.edu',
      role: 'STUDENT',
    });
    const studentB = buildUser({
      id: 'bbbbbbbb-2222-2222-2222-222222222222',
      name: 'Bob Student',
      email: 'bob@university.edu',
      role: 'STUDENT',
    });

    const offeringA = buildStudentOffering('11111111-aaaa-aaaa-aaaa-111111111111', 'CS-STDA', 'Alice Algorithms');
    const offeringB = buildStudentOffering('22222222-bbbb-bbbb-bbbb-222222222222', 'CS-STDB', 'Bob Systems');

    mockedAuthService.getCurrentUser.mockResolvedValueOnce(studentA);
    mockedWorkspaceService.getStudentOverview.mockResolvedValueOnce({
      role: 'STUDENT',
      message: 'Alice overview summary',
      phaseStatus: 'ACTIVE',
    });
    mockedStudentService.listOfferings.mockResolvedValueOnce([offeringA]);
    mockedStudentService.getWorkspace.mockResolvedValueOnce({
      offering: offeringA,
      completedChapters: 0,
      totalChapters: 1,
      chapters: [],
    });

    const { queryClient } = renderAppAt('/student');

    expect(await screen.findByText('Alice Algorithms')).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll().length).toBeGreaterThan(0);
    expect(mockedStudentService.getWorkspace).toHaveBeenCalledWith(offeringA.offeringId);

    // Prepare Student B login with pending responses so any transient stale render/fetch would be caught
    const deferredOverviewB = createDeferred<{ role: string; message: string; phaseStatus: string }>();
    const deferredOfferingsB = createDeferred<StudentOfferingSummaryResponse[]>();
    mockedAuthService.login.mockResolvedValueOnce(studentB);
    mockedWorkspaceService.getStudentOverview.mockReturnValueOnce(deferredOverviewB.promise);
    mockedStudentService.listOfferings.mockReturnValueOnce(deferredOfferingsB.promise);
    mockedStudentService.getWorkspace.mockResolvedValueOnce({
      offering: offeringB,
      completedChapters: 0,
      totalChapters: 1,
      chapters: [],
    });

    // Sign out Student A
    await user.click(screen.getByRole('button', { name: /Alice Student/i }));
    await user.click(screen.getByRole('menuitem', { name: /Sign out/i }));

    expect(await screen.findByRole('heading', { name: 'Sign in to your account' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);

    // Log in Student B in the same tab (same QueryClient instance)
    await user.type(screen.getByLabelText(/Email address/i), studentB.email);
    await user.type(screen.getByLabelText(/^Password/i), 'ValidStudentPass123!');
    await user.click(screen.getByRole('button', { name: 'Sign In' }));

    expect(await screen.findByText(/Loading student workspace/i)).toBeInTheDocument();
    expect(screen.queryByText('Alice Algorithms')).not.toBeInTheDocument();
    expect(screen.queryByText('Alice overview summary')).not.toBeInTheDocument();
    // Workspace must NEVER be called for Student A's offering ID under Student B's session
    expect(mockedStudentService.getWorkspace).toHaveBeenCalledTimes(1);

    // Complete Student B's queries cleanly
    deferredOverviewB.resolve({
      role: 'STUDENT',
      message: 'Bob overview summary',
      phaseStatus: 'ACTIVE',
    });
    deferredOfferingsB.resolve([offeringB]);

    expect(await screen.findByText('Bob Systems')).toBeInTheDocument();
    expect(mockedStudentService.getWorkspace).toHaveBeenCalledTimes(2);
    expect(mockedStudentService.getWorkspace).toHaveBeenLastCalledWith(offeringB.offeringId);
  });

  it('clears cached Faculty queries on logout so Faculty A overview never renders for Faculty B', async () => {
    const user = userEvent.setup();
    const facultyA = buildUser({
      id: 'ffffffff-1111-1111-1111-111111111111',
      name: 'Prof. Faculty One',
      email: 'fac1@university.edu',
      role: 'FACULTY',
    });
    const facultyB = buildUser({
      id: 'ffffffff-2222-2222-2222-222222222222',
      name: 'Prof. Faculty Two',
      email: 'fac2@university.edu',
      role: 'FACULTY',
    });

    mockedAuthService.getCurrentUser.mockResolvedValueOnce(facultyA);
    mockedWorkspaceService.getFacultyOverview.mockResolvedValueOnce({
      role: 'FACULTY',
      message: 'Confidential Faculty One Overview',
      phaseStatus: 'READY',
    });

    const { queryClient } = renderAppAt('/faculty');
    expect(await screen.findByText('Confidential Faculty One Overview')).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll().length).toBeGreaterThan(0);

    const deferredOverviewB = createDeferred<{ role: string; message: string; phaseStatus: string }>();
    mockedAuthService.login.mockResolvedValueOnce(facultyB);
    mockedWorkspaceService.getFacultyOverview.mockReturnValueOnce(deferredOverviewB.promise);

    await user.click(screen.getByRole('button', { name: /Prof\. Faculty One/i }));
    await user.click(screen.getByRole('menuitem', { name: /Sign out/i }));
    expect(await screen.findByRole('heading', { name: 'Sign in to your account' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);

    await user.type(screen.getByLabelText(/Email address/i), facultyB.email);
    await user.type(screen.getByLabelText(/^Password/i), 'ValidFacultyPass123!');
    await user.click(screen.getByRole('button', { name: 'Sign In' }));

    expect(await screen.findByText(/Loading faculty workspace/i)).toBeInTheDocument();
    expect(screen.queryByText('Confidential Faculty One Overview')).not.toBeInTheDocument();

    deferredOverviewB.resolve({
      role: 'FACULTY',
      message: 'Faculty Two Overview Ready',
      phaseStatus: 'READY',
    });
    expect(await screen.findByText('Faculty Two Overview Ready')).toBeInTheDocument();
  });

  it('clears cached Admin queries on logout so Admin A metrics never render for Admin B', async () => {
    const user = userEvent.setup();
    const adminA = buildUser({
      id: 'aaaaaaaa-9999-1111-1111-111111111111',
      name: 'Admin Alpha',
      email: 'admin1@university.edu',
      role: 'ADMIN',
    });
    const adminB = buildUser({
      id: 'aaaaaaaa-9999-2222-2222-222222222222',
      name: 'Admin Beta',
      email: 'admin2@university.edu',
      role: 'ADMIN',
    });

    mockedAuthService.getCurrentUser.mockResolvedValueOnce(adminA);
    mockedAdminService.getDashboard.mockResolvedValueOnce({
      totalUsers: 777,
      activeUsers: 700,
      invitedUsers: 50,
      inactiveUsers: 20,
      lockedUsers: 7,
      totalAdmins: 3,
      totalFaculty: 40,
      totalStudents: 734,
      activeLockCount: 7,
      recentAuditLogs: [],
    });

    const { queryClient } = renderAppAt('/admin');
    expect(await screen.findByText('777')).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll().length).toBeGreaterThan(0);

    const deferredDashB = createDeferred<Awaited<ReturnType<typeof adminService.getDashboard>>>();
    mockedAuthService.login.mockResolvedValueOnce(adminB);
    mockedAdminService.getDashboard.mockReturnValueOnce(deferredDashB.promise);

    await user.click(screen.getByRole('button', { name: /Admin Alpha/i }));
    await user.click(screen.getByRole('menuitem', { name: /Sign out/i }));
    expect(await screen.findByRole('heading', { name: 'Sign in to your account' })).toBeInTheDocument();
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);

    await user.type(screen.getByLabelText(/Email address/i), adminB.email);
    await user.type(screen.getByLabelText(/^Password/i), 'ValidAdminPass123!');
    await user.click(screen.getByRole('button', { name: 'Sign In' }));

    expect(await screen.findByText(/Loading administrative metrics/i)).toBeInTheDocument();
    expect(screen.queryByText('777')).not.toBeInTheDocument();

    deferredDashB.resolve({
      totalUsers: 12,
      activeUsers: 12,
      invitedUsers: 0,
      inactiveUsers: 0,
      lockedUsers: 0,
      totalAdmins: 2,
      totalFaculty: 4,
      totalStudents: 6,
      activeLockCount: 0,
      recentAuditLogs: [],
    });
    expect(await screen.findByText('12')).toBeInTheDocument();
  });

  it('cancels in-flight queries and still clears cache when backend logout fails or refreshUser switches accounts', async () => {
    const queryClient = new QueryClient({
      defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
    });
    const cancelSpy = vi.spyOn(queryClient, 'cancelQueries');
    const clearSpy = vi.spyOn(queryClient, 'clear');

    const userA = buildUser({
      id: '11111111-1111-1111-1111-111111111111',
      name: 'User One',
      email: 'u1@university.edu',
      role: 'STUDENT',
    });
    const userB = buildUser({
      id: '22222222-2222-2222-2222-222222222222',
      name: 'User Two',
      email: 'u2@university.edu',
      role: 'STUDENT',
    });

    const deferredOfferings = createDeferred<StudentOfferingSummaryResponse[]>();
    mockedAuthService.getCurrentUser.mockResolvedValueOnce(userA);
    mockedWorkspaceService.getStudentOverview.mockResolvedValueOnce({
      role: 'STUDENT',
      message: 'Overview A',
      phaseStatus: 'ACTIVE',
    });
    mockedStudentService.listOfferings.mockReturnValueOnce(deferredOfferings.promise);
    mockedAuthService.logout.mockRejectedValueOnce(new Error('Network offline'));

    let capturedAuth!: ReturnType<typeof useAuth>;
    function AuthProbe() {
      capturedAuth = useAuth();
      return null;
    }

    render(
      <QueryClientProvider client={queryClient}>
        <AuthProvider>
          <AuthProbe />
          <MemoryRouter initialEntries={['/student']}>
            <AppRoutes />
          </MemoryRouter>
        </AuthProvider>
      </QueryClientProvider>,
    );

    await waitFor(() => {
      expect(mockedStudentService.listOfferings).toHaveBeenCalledTimes(1);
      expect(capturedAuth.user?.id).toBe(userA.id);
    });

    // Trigger failing logout while listOfferings is still in-flight
    await act(async () => {
      await expect(capturedAuth.logout()).rejects.toThrow('Network offline');
    });

    await waitFor(() => {
      expect(capturedAuth.user).toBeNull();
    });
    expect(cancelSpy).toHaveBeenCalled();
    expect(clearSpy).toHaveBeenCalled();
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);

    // Even if the in-flight response settles late, cancelled fetch must not repopulate cache
    deferredOfferings.resolve([
      buildStudentOffering('11111111-aaaa-aaaa-aaaa-111111111111', 'CS-LATE', 'Late Arrival'),
    ]);
    await act(async () => {
      await Promise.resolve();
    });
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);

    // Seed an entry under User A, then switch user identity via refreshUser()
    mockedAuthService.login.mockResolvedValueOnce(userA);
    mockedWorkspaceService.getStudentOverview.mockResolvedValue({
      role: 'STUDENT',
      message: 'Overview Default',
      phaseStatus: 'ACTIVE',
    });
    mockedStudentService.listOfferings.mockResolvedValue([]);
    await act(async () => {
      await capturedAuth.login({ email: userA.email, password: 'Password123456' });
    });
    queryClient.setQueryData(['student', 'overview'], { role: 'STUDENT', message: 'User A Cached', phaseStatus: 'ACTIVE' });

    mockedAuthService.getCurrentUser.mockResolvedValueOnce(userB);
    await act(async () => {
      await capturedAuth.refreshUser();
    });

    expect(capturedAuth.user?.id).toBe(userB.id);
    expect(queryClient.getQueryData(['student', 'overview'])).not.toEqual(
      expect.objectContaining({ message: 'User A Cached' }),
    );
  });
});
