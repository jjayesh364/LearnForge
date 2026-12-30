import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import { FacultyLandingPage } from '../pages/FacultyLandingPage';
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
    getFacultyOverview: vi.fn(),
    getStudentOverview: vi.fn(),
  },
}));

vi.mock('../services/facultyControlPlaneService', () => ({
  facultyControlPlaneService: {
    listVisibleCourses: vi.fn(),
    listOfferings: vi.fn(),
    listMyEditPermissions: vi.fn(),
    previewVersion: vi.fn(),
    listEnrollments: vi.fn(),
    listOfferingGroups: vi.fn(),
    listMappedGroupMembers: vi.fn(),
    listDeadlines: vi.fn(),
    upsertDeadline: vi.fn(),
    getOfferingProgress: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedWorkspaceService = vi.mocked(workspaceService);
const mockedFacultyService = vi.mocked(facultyControlPlaneService);

const facultyUser: UserResponse = {
  id: '11111111-1111-1111-1111-111111111111',
  name: 'Dr. Ada Lovelace',
  email: 'ada@university.edu',
  role: 'FACULTY',
  status: 'ACTIVE',
  mustChangePassword: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

const sampleCourse: CourseSummaryResponse = {
  id: '22222222-2222-2222-2222-222222222222',
  code: 'CS201',
  title: 'Data Structures in Java',
  description: 'Core algorithms and data structures.',
  ownerAdminUserId: '99999999-9999-9999-9999-999999999999',
  creationSource: 'MANUAL',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  versionCount: 1,
  latestVersionNumber: 1,
  latestVersionStatus: 'PUBLISHED',
};

const sampleOffering: OfferingResponse = {
  id: '44444444-4444-4444-4444-444444444444',
  courseId: sampleCourse.id,
  courseCode: 'CS201',
  courseTitle: 'Data Structures in Java',
  currentOfferingVersionId: '55555555-5555-5555-5555-555555555555',
  currentCourseVersionId: '33333333-3333-3333-3333-333333333333',
  currentVersionNumber: 1,
  title: 'CS201 Section A',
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
    id: '33333333-3333-3333-3333-333333333333',
    courseId: sampleCourse.id,
    versionNumber: 1,
    title: 'Initial Release',
    description: 'Complete Java curriculum',
    creationSource: 'MANUAL',
    reviewStatus: 'APPROVED',
    status: 'PUBLISHED',
    createdByUserId: '99999999-9999-9999-9999-999999999999',
    publishedByAdminUserId: '99999999-9999-9999-9999-999999999999',
    publishedAt: '2026-01-02T00:00:00Z',
    archivedByAdminUserId: null,
    archivedAt: null,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  },
  chapters: [
    {
      chapter: {
        id: '66666666-6666-6666-6666-666666666666',
        courseVersionId: '33333333-3333-3333-3333-333333333333',
        lineageId: '77777777-7777-7777-7777-777777777777',
        chapterOrder: 1,
        title: 'Arrays and Linked Lists',
        summary: 'Linear structures in Java.',
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
      },
      lessons: [
        {
          lesson: {
            id: '88888888-8888-8888-8888-888888888888',
            chapterId: '66666666-6666-6666-6666-666666666666',
            lessonOrder: 1,
            title: 'Dynamic Arrays',
            contentMarkdown: '# Arrays',
            createdAt: '2026-01-01T00:00:00Z',
            updatedAt: '2026-01-01T00:00:00Z',
          },
          materials: [
            {
              id: '99999999-1111-1111-1111-111111111111',
              lessonId: '88888888-8888-8888-8888-888888888888',
              materialOrder: 1,
              title: 'Lecture Notes',
              materialType: 'MARKDOWN',
              contentUrl: null,
              contentText: '# Arrays',
              createdAt: '2026-01-01T00:00:00Z',
              updatedAt: '2026-01-01T00:00:00Z',
            },
          ],
        },
      ],
      assessments: [
        {
          id: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
          courseVersionId: '33333333-3333-3333-3333-333333333333',
          chapterId: '66666666-6666-6666-6666-666666666666',
          assessmentType: 'QUIZ',
          title: 'Arrays Checkpoint Quiz',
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
          id: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
          courseVersionId: '33333333-3333-3333-3333-333333333333',
          chapterId: '66666666-6666-6666-6666-666666666666',
          assessmentType: 'CODING',
          title: 'Reverse Array Lab',
          instructionsMarkdown: null,
          passingScorePercent: 100,
          isRequired: true,
          isActive: true,
          codingProblemId: 'pppppppp-pppp-pppp-pppp-pppppppppppp',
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
      id: 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
      offeringId: sampleOffering.id,
      courseId: sampleCourse.id,
      studentUserId: '12121212-1212-1212-1212-121212121212',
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
      id: 'uuuuuuuu-uuuu-uuuu-uuuu-uuuuuuuuuuuu',
      enrollmentId: 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
      studentUserId: '12121212-1212-1212-1212-121212121212',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      courseVersionId: sampleOffering.currentCourseVersionId,
      chapterId: '66666666-6666-6666-6666-666666666666',
      chapterLineageId: '77777777-7777-7777-7777-777777777777',
      unlockReason: 'INITIAL_CHAPTER',
      unlockedAt: '2026-01-05T00:00:00Z',
    },
  ],
  quizAttempts: [
    {
      id: 'qqqqqqqq-qqqq-qqqq-qqqq-qqqqqqqqqqqq',
      assessmentId: 'aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa',
      chapterId: '66666666-6666-6666-6666-666666666666',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      enrollmentId: 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
      studentUserId: '12121212-1212-1212-1212-121212121212',
      studentRegistrationNumber: '2502050107',
      status: 'SUBMITTED',
      rawScore: 8,
      maxScore: 10,
      scorePercent: 80,
      passed: true,
      adjustedScorePercent: null,
      adjustedPassed: null,
      startedAt: '2026-01-06T10:00:00Z',
      submittedAt: '2026-01-06T10:15:00Z',
    },
  ],
  codingSubmissions: [
    {
      id: 'cccccccc-cccc-cccc-cccc-cccccccccccc',
      problemId: 'pppppppp-pppp-pppp-pppp-pppppppppppp',
      assessmentId: 'bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb',
      studentUserId: '12121212-1212-1212-1212-121212121212',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      enrollmentId: 'eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee',
      fileName: 'Main.java',
      status: 'COMPLETED',
      passedCount: 4,
      totalCount: 4,
      scorePercent: 100,
      passed: true,
      submittedAt: '2026-01-06T11:00:00Z',
      startedAt: '2026-01-06T11:00:02Z',
      completedAt: '2026-01-06T11:00:05Z',
    },
  ],
};

function renderPage() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter>
          <FacultyLandingPage />
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe('FacultyLandingPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuthService.getCurrentUser.mockResolvedValue(facultyUser);
    mockedWorkspaceService.getFacultyOverview.mockResolvedValue({
      role: 'FACULTY',
      phaseStatus: 'ACTIVE',
      message: 'Faculty workspace connected to live offering and assessment services.',
    });
    mockedFacultyService.listVisibleCourses.mockResolvedValue([sampleCourse]);
    mockedFacultyService.listOfferings.mockResolvedValue([sampleOffering]);
    mockedFacultyService.listMyEditPermissions.mockResolvedValue([]);
    mockedFacultyService.previewVersion.mockResolvedValue(samplePreview);
    mockedFacultyService.listEnrollments.mockResolvedValue(sampleProgress.enrollments);
    mockedFacultyService.listOfferingGroups.mockResolvedValue([
      {
        id: 'mmmmmmmm-mmmm-mmmm-mmmm-mmmmmmmmmmmm',
        offeringId: sampleOffering.id,
        groupId: 'gggggggg-gggg-gggg-gggg-gggggggggggg',
        groupCode: 'CSE-2026-A',
        groupName: 'CSE Section A',
        status: 'ACTIVE',
        mappedByUserId: facultyUser.id,
        mappedAt: '2026-01-03T00:00:00Z',
        unmappedAt: null,
      },
    ]);
    mockedFacultyService.listMappedGroupMembers.mockResolvedValue([
      {
        id: 'mem-1',
        groupId: 'gggggggg-gggg-gggg-gggg-gggggggggggg',
        studentUserId: '12121212-1212-1212-1212-121212121212',
        status: 'ACTIVE',
        addedByUserId: facultyUser.id,
        addedAt: '2026-01-01T00:00:00Z',
        removedAt: null,
      },
    ]);
    mockedFacultyService.listDeadlines.mockResolvedValue([]);
    mockedFacultyService.upsertDeadline.mockResolvedValue({
      id: 'dddddddd-dddd-dddd-dddd-dddddddddddd',
      offeringId: sampleOffering.id,
      offeringVersionId: sampleOffering.currentOfferingVersionId,
      courseVersionId: sampleOffering.currentCourseVersionId,
      chapterId: '66666666-6666-6666-6666-666666666666',
      chapterOrder: 1,
      chapterTitle: 'Arrays and Linked Lists',
      dueAt: '2026-02-01T23:59:00Z',
      blockAfterDeadline: true,
      updatedByUserId: facultyUser.id,
      createdAt: '2026-01-10T00:00:00Z',
      updatedAt: '2026-01-10T00:00:00Z',
    });
    mockedFacultyService.getOfferingProgress.mockResolvedValue(sampleProgress);
  });

  it('replaces Phase 1 placeholders with live offerings, curriculum, roster, deadlines, and progress', async () => {
    const user = userEvent.setup();
    renderPage();

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Faculty Workspace' })).toBeInTheDocument();
    });

    expect(screen.queryByText(/Not Yet Connected/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/^Upcoming$/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Review Unavailable/i)).not.toBeInTheDocument();

    // Live offerings & curriculum preview
    await waitFor(() => {
      expect(screen.getByText('Arrays and Linked Lists')).toBeInTheDocument();
    });
    expect(screen.getByText('Arrays Checkpoint Quiz')).toBeInTheDocument();
    expect(screen.getByText('Reverse Array Lab')).toBeInTheDocument();

    // Switch to Roster & Groups tab
    await user.click(screen.getByRole('tab', { name: /Roster & Groups/i }));
    await waitFor(() => {
      expect(screen.getByText('CSE-2026-A · CSE Section A')).toBeInTheDocument();
    });
    expect(screen.getAllByText('2502050107').length).toBeGreaterThan(0);
    expect(screen.queryByText('12121212-1212-1212-1212-121212121212')).not.toBeInTheDocument();

    // Switch to Chapter Deadlines tab & save a deadline
    await user.click(screen.getByRole('tab', { name: /Chapter Deadlines/i }));
    await user.selectOptions(
      screen.getByLabelText('Deadline chapter'),
      '66666666-6666-6666-6666-666666666666',
    );
    await user.type(screen.getByLabelText('Deadline due date'), '2026-02-01T23:59');
    await user.click(screen.getByRole('button', { name: 'Save Deadline' }));

    await waitFor(() => {
      expect(mockedFacultyService.upsertDeadline).toHaveBeenCalledWith(
        sampleOffering.id,
        expect.objectContaining({
          chapterId: '66666666-6666-6666-6666-666666666666',
        }),
      );
    });
    expect(screen.getByText('Chapter deadline saved and audited.')).toBeInTheDocument();

    // Switch to Progress & Submissions tab
    await user.click(screen.getByRole('tab', { name: /Progress & Submissions/i }));
    await waitFor(() => {
      expect(screen.getByText('Main.java')).toBeInTheDocument();
    });
    expect(screen.getByText('4/4 (100%)')).toBeInTheDocument();
    expect(screen.getByText('80%')).toBeInTheDocument();
  });

  it('shows helpful empty state when faculty has no assigned offerings', async () => {
    mockedFacultyService.listOfferings.mockResolvedValue([]);
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('No offerings assigned yet')).toBeInTheDocument();
    });
  });

  it('renders an authorization error state when overview endpoint fails with 403', async () => {
    mockedWorkspaceService.getFacultyOverview.mockRejectedValue(
      new ApiClientError({
        status: 403,
        errorCode: 'FORBIDDEN',
        message: 'Forbidden',
        path: '/api/v1/faculty/overview',
        timestamp: '2026-01-01T00:00:00Z',
        fieldErrors: null,
      }),
    );
    renderPage();

    await waitFor(() => {
      expect(screen.getByText('Unable to verify faculty authorization')).toBeInTheDocument();
    });
    expect(
      screen.getByText(/Access denied: you are only authorized to view your assigned offerings/i),
    ).toBeInTheDocument();
  });
});
