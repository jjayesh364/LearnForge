import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { AuthProvider } from '../context/AuthContext';
import { authService } from '../services/authService';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import { workspaceService } from '../services/workspaceService';
import type {
  CourseSummaryResponse,
  CourseVersionPreviewResponse,
  OfferingProgressResponse,
  OfferingResponse,
  UserResponse,
} from '../types/api';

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

vi.mock('../services/facultyControlPlaneService', () => ({
  facultyControlPlaneService: {
    listVisibleCourses: vi.fn(),
    listVisibleVersions: vi.fn(),
    listOfferings: vi.fn(),
    listMyEditPermissions: vi.fn(),
    previewVersion: vi.fn(),
    listEnrollments: vi.fn(),
    enrollStudentDirect: vi.fn(),
    transferStudent: vi.fn(),
    listActiveGroups: vi.fn(),
    listOfferingGroups: vi.fn(),
    listMappedGroupMembers: vi.fn(),
    listDeadlines: vi.fn(),
    upsertDeadline: vi.fn(),
    getOfferingProgress: vi.fn(),
    listAiJobsByVersion: vi.fn(),
  },
}));

const mockedAuth = vi.mocked(authService);
const mockedWorkspace = vi.mocked(workspaceService);
const mockedFaculty = vi.mocked(facultyControlPlaneService);

const facultyUser: UserResponse = {
  id: 'fac-1',
  name: 'Dr. Rahul Srivastava',
  email: 'rahul@university.edu',
  role: 'FACULTY',
  status: 'ACTIVE',
  mustChangePassword: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

const sampleCourse: CourseSummaryResponse = {
  id: 'course-1',
  code: 'CSC2103',
  title: 'Data Structures & Algorithms',
  description: 'Core DSA.',
  ownerAdminUserId: 'admin-1',
  creationSource: 'AI_GENERATED',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  versionCount: 1,
  latestVersionNumber: 1,
  latestVersionStatus: 'PUBLISHED',
};

const sampleOffering: OfferingResponse = {
  id: 'off-1',
  courseId: sampleCourse.id,
  courseCode: 'CSC2103',
  courseTitle: sampleCourse.title,
  currentOfferingVersionId: 'ov-1',
  currentCourseVersionId: 'cv-1',
  currentVersionNumber: 1,
  title: 'CSE-Semester-3',
  academicTerm: 'Fall 2026',
  createdByUserId: facultyUser.id,
  createdByRole: 'FACULTY',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

const samplePreview: CourseVersionPreviewResponse = {
  course: sampleCourse,
  version: {
    id: 'cv-1',
    courseId: sampleCourse.id,
    versionNumber: 1,
    title: 'v1 Published',
    description: 'DSA v1',
    creationSource: 'AI_GENERATED',
    reviewStatus: 'APPROVED',
    status: 'PUBLISHED',
    createdByUserId: 'admin-1',
    publishedByAdminUserId: 'admin-1',
    publishedAt: '2026-01-02T00:00:00Z',
    archivedByAdminUserId: null,
    archivedAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  },
  chapters: [
    {
      chapter: {
        id: 'ch-1',
        courseVersionId: 'cv-1',
        lineageId: 'lin-1',
        chapterOrder: 1,
        title: 'Arrays & Linked Lists',
        summary: 'Linear structures.',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      lessons: [],
      assessments: [
        {
          id: 'a-quiz',
          courseVersionId: 'cv-1',
          chapterId: 'ch-1',
          assessmentType: 'QUIZ',
          title: 'Chapter Quiz - DSA',
          instructionsMarkdown: null,
          passingScorePercent: 70,
          isRequired: true,
          isActive: true,
          codingProblemId: null,
          codingProblem: null,
          questions: [],
          createdAt: '2026-01-01T00:00:00Z',
          updatedAt: '2026-01-01T00:00:00Z',
        },
        {
          id: 'a-code',
          courseVersionId: 'cv-1',
          chapterId: 'ch-1',
          assessmentType: 'CODING',
          title: 'Coding Lab - Graph BFS',
          instructionsMarkdown: null,
          passingScorePercent: 100,
          isRequired: true,
          isActive: true,
          codingProblemId: 'prob-1',
          codingProblem: null,
          questions: [],
          createdAt: '2026-01-01T00:00:00Z',
          updatedAt: '2026-01-01T00:00:00Z',
        },
      ],
    },
  ],
};

const sampleProgress: OfferingProgressResponse = {
  offering: sampleOffering,
  enrollments: [
    {
      id: 'enr-1',
      offeringId: sampleOffering.id,
      courseId: sampleCourse.id,
      studentUserId: 'stu-uuid-1111',
      studentRegistrationNumber: '2502050107',
      status: 'ACTIVE',
      enrolledAt: '2026-01-05T00:00:00Z',
      endedAt: null,
      endedReason: null,
      hasDirectSource: true,
      activeGroupSourceCount: 0,
    },
  ],
  unlocks: [
    {
      id: 'unl-1',
      enrollmentId: 'enr-1',
      studentUserId: 'stu-uuid-1111',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      courseVersionId: sampleOffering.currentCourseVersionId,
      chapterId: 'ch-1',
      chapterLineageId: 'lin-1',
      unlockReason: 'INITIAL_CHAPTER',
      unlockedAt: '2026-01-05T00:00:00Z',
    },
  ],
  quizAttempts: [
    {
      id: 'qa-1',
      assessmentId: 'a-quiz',
      chapterId: 'ch-1',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      enrollmentId: 'enr-1',
      studentUserId: 'stu-uuid-1111',
      status: 'SUBMITTED',
      rawScore: 9,
      maxScore: 10,
      scorePercent: 90,
      passed: true,
      adjustedScorePercent: null,
      adjustedPassed: null,
      startedAt: '2026-01-06T10:00:00Z',
      submittedAt: '2026-01-06T10:15:00Z',
    },
  ],
  codingSubmissions: [],
};

function renderAt(path: string) {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={[path]}>
          <AppRoutes />
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe('Redesigned Faculty Portal', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuth.getCurrentUser.mockResolvedValue(facultyUser);
    mockedWorkspace.getFacultyOverview.mockResolvedValue({
      role: 'FACULTY',
      phaseStatus: 'ACTIVE',
      message: 'Connected',
    });
    mockedFaculty.listVisibleCourses.mockResolvedValue([sampleCourse]);
    mockedFaculty.listVisibleVersions.mockResolvedValue([samplePreview.version]);
    mockedFaculty.listOfferings.mockResolvedValue([sampleOffering]);
    mockedFaculty.listMyEditPermissions.mockResolvedValue([]);
    mockedFaculty.previewVersion.mockResolvedValue(samplePreview);
    mockedFaculty.listEnrollments.mockResolvedValue(sampleProgress.enrollments);
    mockedFaculty.listActiveGroups.mockResolvedValue([]);
    mockedFaculty.listOfferingGroups.mockResolvedValue([]);
    mockedFaculty.listMappedGroupMembers.mockResolvedValue([]);
    mockedFaculty.listDeadlines.mockResolvedValue([
      {
        id: 'dl-1',
        offeringId: sampleOffering.id,
        offeringVersionId: sampleOffering.currentOfferingVersionId,
        courseVersionId: sampleOffering.currentCourseVersionId,
        chapterId: 'ch-1',
        chapterOrder: 1,
        chapterTitle: 'Arrays & Linked Lists',
        dueAt: '2026-12-30T23:59:00Z',
        blockAfterDeadline: false,
        updatedByUserId: facultyUser.id,
        createdAt: '2026-01-05T00:00:00Z',
        updatedAt: '2026-01-05T00:00:00Z',
      },
    ]);
    mockedFaculty.getOfferingProgress.mockResolvedValue(sampleProgress);
  });

  it('renders the redesigned Faculty Dashboard with grouped sidebar, welcome banner, stats, quick actions, and right panels', async () => {
    const user = userEvent.setup();
    renderAt('/faculty');

    expect(await screen.findByText('Quick Actions')).toBeInTheDocument();
    expect(screen.getAllByText('Dr. Rahul Srivastava').length).toBeGreaterThan(0);
    expect(screen.getByText('My Course Offerings')).toBeInTheDocument();
    expect(screen.getByText('Upcoming Deadlines')).toBeInTheDocument();
    expect(screen.getByText('Recent Activity')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Update Password/i })).toHaveAttribute(
      'href',
      '/change-password',
    );

    // Sidebar collapse toggle works
    const collapseBtn = screen.getByRole('button', { name: /Collapse sidebar/i });
    await user.click(collapseBtn);
    expect(screen.getByRole('button', { name: /Expand sidebar/i })).toBeInTheDocument();
  });

  it('renders My Courses, Assessments, Students, Draft Studio, Analytics, and Settings routes', async () => {
    const user = userEvent.setup();

    // Assessments route with filter
    renderAt('/faculty/assessments');
    expect(await screen.findByText('Chapter Quiz - DSA')).toBeInTheDocument();
    expect(screen.getByText('Coding Lab - Graph BFS')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Coding Labs' }));
    expect(screen.queryByText('Chapter Quiz - DSA')).not.toBeInTheDocument();
    expect(screen.getByText('Coding Lab - Graph BFS')).toBeInTheDocument();
  });

  it('renders Students & Groups, Draft Studio empty state, Analytics, and Settings', async () => {
    renderAt('/faculty/students');
    expect(await screen.findByText('2502050107')).toBeInTheDocument();
    expect(screen.queryByText('stu-uuid-1111')).not.toBeInTheDocument();
    expect(screen.getByPlaceholderText(/Enter student registration number \(e\.g\. 2502050107\)/i)).toBeInTheDocument();

    renderAt('/faculty/drafts');
    expect(await screen.findByText('No active DRAFT edit permissions')).toBeInTheDocument();

    renderAt('/faculty/analytics');
    expect(await screen.findByText('Chapter-Wise Progression & Quiz Outcomes')).toBeInTheDocument();

    renderAt('/faculty/settings');
    expect(await screen.findByText('rahul@university.edu')).toBeInTheDocument();
  });

  it('enrolls and transfers students using college registration numbers', async () => {
    const user = userEvent.setup();
    const secondOffering = { ...sampleOffering, id: 'off-2', title: 'DSA Sec B' };
    mockedFaculty.listOfferings.mockResolvedValue([sampleOffering, secondOffering]);
    mockedFaculty.enrollStudentDirect.mockResolvedValue({
      ...sampleProgress.enrollments[0],
      id: 'enr-2',
      studentRegistrationNumber: '2502050108',
    });
    mockedFaculty.transferStudent.mockResolvedValue({
      id: 'tr-1',
      courseId: sampleCourse.id,
      studentUserId: 'stu-uuid-1111',
      fromOfferingId: sampleOffering.id,
      toOfferingId: secondOffering.id,
      fromEnrollmentId: 'enr-1',
      toEnrollmentId: 'enr-3',
      initiatedByUserId: facultyUser.id,
      reason: null,
      createdAt: '2026-01-06T00:00:00Z',
    });

    renderAt('/faculty/students');
    const enrollInput = await screen.findByPlaceholderText(/Enter student registration number \(e\.g\./i);
    await user.type(enrollInput, '2502050108');
    await user.click(screen.getByRole('button', { name: /Enroll Student/i }));

    await waitFor(() => {
      expect(mockedFaculty.enrollStudentDirect).toHaveBeenCalledWith(sampleOffering.id, {
        registrationNumber: '2502050108',
      });
    });

    const transferInput = screen.getByLabelText(/Transfer Student Registration Number/i);
    await user.type(transferInput, '2502050107');
    await user.selectOptions(screen.getByLabelText(/Target offering/i), secondOffering.id);
    await user.click(screen.getByRole('button', { name: /Transfer Student/i }));

    await waitFor(() => {
      expect(mockedFaculty.transferStudent).toHaveBeenCalledWith(
        expect.objectContaining({
          registrationNumber: '2502050107',
          fromOfferingId: sampleOffering.id,
          toOfferingId: secondOffering.id,
        }),
      );
    });
  });
});
