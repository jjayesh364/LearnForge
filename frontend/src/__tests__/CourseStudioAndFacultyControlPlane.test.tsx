import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthProvider } from '../context/AuthContext';
import { AppLayout } from '../layouts/AppLayout';
import { AdminCourseStudioPage } from '../pages/AdminCourseStudioPage';
import { AdminOfferingsPage } from '../pages/AdminOfferingsPage';
import { FacultyControlPlanePage } from '../pages/FacultyControlPlanePage';
import { adminService } from '../services/adminService';
import { authService } from '../services/authService';
import { courseStudioService } from '../services/courseStudioService';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import type { CourseSummaryResponse, OfferingResponse, UserResponse } from '../types/api';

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

vi.mock('../services/courseStudioService', () => ({
  courseStudioService: {
    listCourses: vi.fn(),
    createCourse: vi.fn(),
    archiveCourse: vi.fn(),
    listVersions: vi.fn(),
    previewVersion: vi.fn(),
    listEditPermissions: vi.fn(),
    listAiJobs: vi.fn(),
    createAiJob: vi.fn(),
    uploadAiPdf: vi.fn(),
    uploadAiPresentation: vi.fn(),
    listAiProposalHistory: vi.fn(),
    reviewAiProposal: vi.fn(),
    grantEditPermission: vi.fn(),
    revokeEditPermission: vi.fn(),
    listOfferings: vi.fn(),
    listGroups: vi.fn(),
    listGroupMembers: vi.fn(),
    listOfferingFaculty: vi.fn(),
    listOfferingDeadlines: vi.fn(),
    listOfferingVersions: vi.fn(),
    listOfferingGroups: vi.fn(),
    listOfferingEnrollments: vi.fn(),
    createOffering: vi.fn(),
    createGroup: vi.fn(),
  },
}));

vi.mock('../services/facultyControlPlaneService', () => ({
  facultyControlPlaneService: {
    listVisibleCourses: vi.fn(),
    listVisibleVersions: vi.fn(),
    previewVersion: vi.fn(),
    listMyEditPermissions: vi.fn(),
    listOfferings: vi.fn(),
    listActiveGroups: vi.fn(),
    createOffering: vi.fn(),
    upgradeOffering: vi.fn(),
    listDeadlines: vi.fn(),
    listDeadlineHistory: vi.fn(),
    listOfferingGroups: vi.fn(),
    listEnrollments: vi.fn(),
    getOfferingProgress: vi.fn(),
    listAiJobsByVersion: vi.fn(),
    getAiJob: vi.fn(),
    listAiProposalHistory: vi.fn(),
    reviewAiProposal: vi.fn(),
    requestAiRegeneration: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedAdminService = vi.mocked(adminService);
const mockedStudio = vi.mocked(courseStudioService);
const mockedFaculty = vi.mocked(facultyControlPlaneService);

const sampleCourse: CourseSummaryResponse = {
  id: '22222222-2222-2222-2222-222222222222',
  code: 'CS-301',
  title: 'Data Structures & Algorithms',
  description: 'Core algorithms course',
  ownerAdminUserId: '11111111-1111-1111-1111-111111111111',
  creationSource: 'MANUAL',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  versionCount: 1,
  latestVersionNumber: 1,
  latestVersionStatus: 'PUBLISHED',
};

const sampleOffering: OfferingResponse = {
  id: '33333333-3333-3333-3333-333333333333',
  courseId: sampleCourse.id,
  courseCode: 'CS-301',
  courseTitle: 'Data Structures & Algorithms',
  currentOfferingVersionId: '44444444-4444-4444-4444-444444444444',
  currentCourseVersionId: '55555555-5555-5555-5555-555555555555',
  currentVersionNumber: 1,
  title: 'Section A — Fall Cohort',
  academicTerm: 'Fall 2026',
  createdByUserId: '66666666-6666-6666-6666-666666666666',
  createdByRole: 'FACULTY',
  status: 'ACTIVE',
  createdAt: '2026-01-02T00:00:00Z',
  updatedAt: '2026-01-02T00:00:00Z',
};

function makeUser(role: UserResponse['role']): UserResponse {
  return {
    id: '11111111-1111-1111-1111-111111111111',
    name: role === 'ADMIN' ? 'Registrar Admin' : 'Dr. Kavita Iyer',
    email: `${role.toLowerCase()}@university.edu`,
    role,
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  };
}

function renderWithRouter(initialPath: string) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialPath]}>
          <Routes>
            <Route element={<AppLayout />}>
              <Route path="/admin/courses" element={<AdminCourseStudioPage />} />
              <Route path="/admin/offerings" element={<AdminOfferingsPage />} />
              <Route path="/faculty/control-plane" element={<FacultyControlPlanePage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe('Stage 3.3B-2 Admin Course Studio and Faculty Control Plane UI', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAdminService.listUsers.mockResolvedValue({
      items: [],
      page: 0,
      size: 100,
      totalElements: 0,
      totalPages: 0,
    });
    mockedStudio.listCourses.mockResolvedValue([sampleCourse]);
    mockedStudio.listVersions.mockResolvedValue([
      {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Fall Syllabus',
        description: null,
        creationSource: 'MANUAL',
        reviewStatus: 'NOT_APPLICABLE',
        status: 'PUBLISHED',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: '11111111-1111-1111-1111-111111111111',
        publishedAt: '2026-01-01T00:00:00Z',
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    mockedStudio.previewVersion.mockResolvedValue({
      course: sampleCourse,
      version: {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Fall Syllabus',
        description: null,
        creationSource: 'MANUAL',
        reviewStatus: 'NOT_APPLICABLE',
        status: 'PUBLISHED',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: '11111111-1111-1111-1111-111111111111',
        publishedAt: '2026-01-01T00:00:00Z',
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      chapters: [],
    });
    mockedStudio.listEditPermissions.mockResolvedValue([]);
    mockedStudio.listAiJobs.mockResolvedValue([]);
    mockedStudio.listAiProposalHistory.mockResolvedValue([]);
    mockedStudio.listOfferings.mockResolvedValue([sampleOffering]);
    mockedStudio.listGroups.mockResolvedValue([]);
    mockedStudio.listOfferingFaculty.mockResolvedValue([]);
    mockedStudio.listOfferingDeadlines.mockResolvedValue([]);
    mockedStudio.listOfferingVersions.mockResolvedValue([]);
    mockedStudio.listOfferingGroups.mockResolvedValue([]);
    mockedStudio.listOfferingEnrollments.mockResolvedValue([]);

    mockedFaculty.listVisibleCourses.mockResolvedValue([sampleCourse]);
    mockedFaculty.listVisibleVersions.mockResolvedValue([
      {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Fall Syllabus',
        description: null,
        creationSource: 'MANUAL',
        reviewStatus: 'NOT_APPLICABLE',
        status: 'PUBLISHED',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: '11111111-1111-1111-1111-111111111111',
        publishedAt: '2026-01-01T00:00:00Z',
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    mockedFaculty.listMyEditPermissions.mockResolvedValue([]);
    mockedFaculty.listOfferings.mockResolvedValue([sampleOffering]);
    mockedFaculty.listActiveGroups.mockResolvedValue([]);
    mockedFaculty.previewVersion.mockResolvedValue({
      course: sampleCourse,
      version: {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Fall Syllabus',
        description: null,
        creationSource: 'MANUAL',
        reviewStatus: 'NOT_APPLICABLE',
        status: 'PUBLISHED',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: '11111111-1111-1111-1111-111111111111',
        publishedAt: '2026-01-01T00:00:00Z',
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      chapters: [],
    });
    mockedFaculty.listDeadlines.mockResolvedValue([]);
    mockedFaculty.listOfferingGroups.mockResolvedValue([]);
    mockedFaculty.listEnrollments.mockResolvedValue([
      {
        id: '77777777-7777-7777-7777-777777777777',
        offeringId: sampleOffering.id,
        courseId: sampleCourse.id,
        studentUserId: '88888888-8888-8888-8888-888888888888',
        studentRegistrationNumber: '2502050107',
        status: 'ACTIVE',
        enrolledAt: '2026-01-03T00:00:00Z',
        endedAt: null,
        endedReason: null,
        hasDirectSource: true,
        activeGroupSourceCount: 0,
      },
    ]);
    mockedFaculty.getOfferingProgress.mockResolvedValue({
      offering: sampleOffering,
      enrollments: [],
      unlocks: [],
      quizAttempts: [],
      codingSubmissions: [],
    });
  });

  it('renders Admin Course Studio workspace with navigation links and course creation', async () => {
    const user = userEvent.setup();
    mockedAuthService.getCurrentUser.mockResolvedValue(makeUser('ADMIN'));
    mockedStudio.createCourse.mockResolvedValue({
      ...sampleCourse,
      id: '99999999-9999-9999-9999-999999999999',
      code: 'CS-401',
      title: 'Distributed Systems',
    });

    renderWithRouter('/admin/courses');

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'AI-First Course Studio' })).toBeInTheDocument();
      expect(screen.getAllByText('Course Studio').length).toBeGreaterThan(0);
      expect(screen.getAllByText('Offerings & Groups').length).toBeGreaterThan(0);
    });

    // Legacy manual curriculum forms & raw proposal JSON tools must not be shown
    expect(screen.queryByRole('tab', { name: /Versions & Curriculum/i })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Create Version/i })).not.toBeInTheDocument();

    await user.type(screen.getByLabelText('Course Code'), 'CS-401');
    await user.type(screen.getByLabelText('Course Title'), 'Distributed Systems');
    await user.click(screen.getByRole('button', { name: /Create Master Course/i }));

    await waitFor(() => {
      expect(mockedStudio.createCourse).toHaveBeenCalledWith({
        code: 'CS-401',
        title: 'Distributed Systems',
        description: undefined,
        creationSource: 'AI_GENERATED',
      });
      expect(screen.getByText(/Next Step · Ready for AI Generation/i)).toBeInTheDocument();
    });
  });

  it('renders Admin Offerings & Groups page and loads active offerings and tabs', async () => {
    const user = userEvent.setup();
    mockedAuthService.getCurrentUser.mockResolvedValue(makeUser('ADMIN'));

    renderWithRouter('/admin/offerings');

    await waitFor(() => {
      expect(
        screen.getByRole('heading', { name: /Course Offerings, Groups & Enrollments/i }),
      ).toBeInTheDocument();
    });

    await waitFor(() => {
      expect(screen.getAllByText(/Section A — Fall Cohort/i).length).toBeGreaterThan(0);
    });
    await user.click(screen.getByRole('tab', { name: /Student Groups/i }));
    expect(screen.getByRole('heading', { name: 'Create Student Group' })).toBeInTheDocument();
  });

  it('renders Faculty Control Plane with UUID-only student roster and no directory leaks', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValue(makeUser('FACULTY'));

    renderWithRouter('/faculty/control-plane');

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Faculty Control Plane' })).toBeInTheDocument();
      expect(screen.getAllByText('2502050107').length).toBeGreaterThan(0);
    });
    expect(screen.queryByText('88888888-8888-8888-8888-888888888888')).not.toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /^Offering Progress$/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Permitted Draft Studio/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /AI Proposal Review/i })).toBeInTheDocument();
  });

  it('renders AI Course Versions & Review links and removes raw manual authoring tabs', async () => {
    mockedAuthService.getCurrentUser.mockResolvedValue(makeUser('ADMIN'));
    mockedStudio.listVersions.mockResolvedValue([
      {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Draft AI Course',
        description: null,
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);

    renderWithRouter('/admin/courses');

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /AI Course Versions & Review/i })).toBeInTheDocument();
    });

    const generateLinks = screen.getAllByRole('link', { name: /Generate(?: Course)? with AI/i });
    expect(generateLinks.length).toBeGreaterThan(0);
    expect(generateLinks[0]).toHaveAttribute('href', `/admin/courses/${sampleCourse.id}/generate`);

    const reviewLink = screen.getByRole('link', { name: /Open Course Review Studio/i });
    expect(reviewLink).toHaveAttribute(
      'href',
      `/admin/courses/${sampleCourse.id}/versions/55555555-5555-5555-5555-555555555555/review`,
    );
  });

  it('supports version-scoped Faculty Edit Permissions from the AI-First Course Studio', async () => {
    const user = userEvent.setup();
    mockedAuthService.getCurrentUser.mockResolvedValue(makeUser('ADMIN'));
    mockedAdminService.listUsers.mockResolvedValue({
      items: [makeUser('FACULTY')],
      page: 0,
      size: 100,
      totalElements: 1,
      totalPages: 1,
    });
    mockedStudio.listVersions.mockResolvedValue([
      {
        id: '55555555-5555-5555-5555-555555555555',
        courseId: sampleCourse.id,
        versionNumber: 1,
        title: 'v1 Draft AI Course',
        description: null,
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: '11111111-1111-1111-1111-111111111111',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
    ]);
    mockedStudio.grantEditPermission.mockResolvedValue({
      id: 'perm-1',
      courseId: sampleCourse.id,
      courseVersionId: '55555555-5555-5555-5555-555555555555',
      facultyUserId: '11111111-1111-1111-1111-111111111111',
      grantedByAdminUserId: '11111111-1111-1111-1111-111111111111',
      status: 'ACTIVE',
      grantedAt: '2026-01-02T00:00:00Z',
      expiresAt: null,
      revokedAt: null,
      revokedByAdminUserId: null,
      notes: 'v1 review only',
    });

    renderWithRouter('/admin/courses');

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /Faculty Edit Permissions/i })).toBeInTheDocument();
    });

    // Version-scoped permission grant
    await user.click(screen.getByRole('tab', { name: /Faculty Edit Permissions/i }));
    await user.selectOptions(screen.getByLabelText('Faculty Member'), '11111111-1111-1111-1111-111111111111');
    await user.selectOptions(
      screen.getByLabelText('Target Version Scope (Optional)'),
      '55555555-5555-5555-5555-555555555555',
    );
    await user.type(screen.getByLabelText('Scope Notes'), 'v1 review only');
    await user.click(screen.getByRole('button', { name: /Grant Edit Access/i }));

    await waitFor(() => {
      expect(mockedStudio.grantEditPermission).toHaveBeenCalledWith(sampleCourse.id, {
        facultyUserId: '11111111-1111-1111-1111-111111111111',
        courseVersionId: '55555555-5555-5555-5555-555555555555',
        expiresAt: null,
        notes: 'v1 review only',
      });
    });
  });
});
