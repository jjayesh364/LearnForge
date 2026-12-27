import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../App';
import { SafeMarkdown } from '../components/student/SafeMarkdown';
import { AuthProvider } from '../context/AuthContext';
import { authService } from '../services/authService';
import { studentLearningService } from '../services/studentLearningService';
import { workspaceService } from '../services/workspaceService';
import type {
  StudentOfferingSummaryResponse,
  StudentWorkspaceResponse,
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

vi.mock('../services/studentLearningService', () => ({
  studentLearningService: {
    listOfferings: vi.fn(),
    getWorkspace: vi.fn(),
    getChapterDetail: vi.fn(),
    getQuizDetail: vi.fn(),
    submitQuizAttempt: vi.fn(),
    getQuizAttemptDetail: vi.fn(),
    submitCodingSolution: vi.fn(),
    listCodingSubmissions: vi.fn(),
    getCodingSubmissionDetail: vi.fn(),
    cancelCodingSubmission: vi.fn(),
    evaluateChapterUnlock: vi.fn(),
  },
}));

const mockedAuth = vi.mocked(authService);
const mockedWorkspace = vi.mocked(workspaceService);
const mockedStudent = vi.mocked(studentLearningService);

const studentUser: UserResponse = {
  id: 'stu-1',
  name: 'Rohit Singh',
  email: 'rohit.singh@university.edu',
  role: 'STUDENT',
  status: 'ACTIVE',
  mustChangePassword: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

const activeOffering: StudentOfferingSummaryResponse = {
  offeringId: 'off-1',
  courseId: 'c-1',
  courseCode: 'CSC2103',
  courseTitle: 'Data Structures & Algorithms',
  offeringTitle: 'CSE-Semester-3',
  academicTerm: 'Fall 2026',
  offeringStatus: 'ACTIVE',
  offeringVersionId: 'ov-1',
  courseVersionId: 'cv-1',
  versionNumber: 1,
  courseVersionStatus: 'PUBLISHED',
  enrollmentId: 'enr-1',
  enrollmentStatus: 'ACTIVE',
  enrolledAt: '2026-01-01T00:00:00Z',
  endedAt: null,
  endedReason: null,
  accessibleForLearning: true,
  totalChapters: 5,
  unlockedChapters: 2,
  nextDeadlineAt: '2026-12-30T23:59:00Z',
};

const sampleWorkspace: StudentWorkspaceResponse = {
  offering: activeOffering,
  completedChapters: 1,
  totalChapters: 5,
  chapters: [
    {
      chapterId: 'ch-1',
      courseVersionId: 'cv-1',
      lineageId: 'lin-1',
      chapterOrder: 1,
      title: 'Introduction to DSA',
      summary: 'Asymptotics and arrays.',
      unlocked: true,
      unlockReason: 'INITIAL_CHAPTER',
      unlockedAt: '2026-01-05T00:00:00Z',
      deadline: {
        id: 'dl-1',
        dueAt: '2026-12-30T23:59:00Z',
        blockAfterDeadline: false,
      },
      assessments: [
        {
          assessmentId: 'a-1',
          chapterId: 'ch-1',
          courseVersionId: 'cv-1',
          assessmentType: 'QUIZ',
          title: 'Chapter Quiz - DSA',
          instructionsMarkdown: null,
          passingScorePercent: 70,
          required: true,
          active: true,
          codingProblemId: null,
          attemptCount: 1,
          bestEffectiveScorePercent: 100,
          passedEffectively: true,
          latestCodingStatus: null,
        },
        {
          assessmentId: 'a-2',
          chapterId: 'ch-1',
          courseVersionId: 'cv-1',
          assessmentType: 'CODING',
          title: 'ADT Sequence Processor',
          instructionsMarkdown: null,
          passingScorePercent: 100,
          required: true,
          active: true,
          codingProblemId: 'prob-1',
          attemptCount: 0,
          bestEffectiveScorePercent: null,
          passedEffectively: null,
          latestCodingStatus: null,
        },
      ],
    },
  ],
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

describe('Redesigned Student Portal', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuth.getCurrentUser.mockResolvedValue(studentUser);
    mockedWorkspace.getStudentOverview.mockResolvedValue({
      role: 'STUDENT',
      phaseStatus: 'ACTIVE',
      message: 'Connected',
    });
    mockedStudent.listOfferings.mockResolvedValue([activeOffering]);
    mockedStudent.getWorkspace.mockResolvedValue(sampleWorkspace);
  });

  it('renders redesigned Student Dashboard with collapsible sidebar, welcome banner, stats, courses, and right panels', async () => {
    const user = userEvent.setup();
    renderAt('/student');

    expect(await screen.findByText('Active Courses')).toBeInTheDocument();
    expect(screen.getAllByText('Rohit Singh').length).toBeGreaterThan(0);
    expect(screen.getByText('Pending Assessments')).toBeInTheDocument();
    expect(screen.getByText('Completed Assessments')).toBeInTheDocument();
    expect(screen.getByText('Best Score')).toBeInTheDocument();
    expect(screen.getByText('Upcoming Assessments')).toBeInTheDocument();
    expect(screen.getByText('Recent Activity')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: /Update Password/i })).toHaveAttribute(
      'href',
      '/change-password',
    );

    const collapseBtn = screen.getByRole('button', { name: /Collapse sidebar/i });
    await user.click(collapseBtn);
    expect(screen.getByRole('button', { name: /Expand sidebar/i })).toBeInTheDocument();
  });

  it('renders My Courses, Assessments, Results, and Settings routes', async () => {
    const user = userEvent.setup();

    renderAt('/student/courses');
    expect(await screen.findByText('Data Structures & Algorithms')).toBeInTheDocument();

    renderAt('/student/assessments');
    expect(await screen.findByText('ADT Sequence Processor')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Coding Labs' }));
    expect(screen.queryByText('Chapter Quiz - DSA')).not.toBeInTheDocument();
    expect(screen.getByText('ADT Sequence Processor')).toBeInTheDocument();

    renderAt('/student/results');
    expect(await screen.findByText('Results & Submissions Summary')).toBeInTheDocument();
    expect(screen.getByText('100%')).toBeInTheDocument();

    renderAt('/student/settings');
    expect(await screen.findByText('rohit.singh@university.edu')).toBeInTheDocument();
  });

  it('renders inline and display LaTeX math expressions cleanly without raw dollar signs', () => {
    render(
      <SafeMarkdown
        content={
          'Array access runs in $O(1)$ while merge sort runs in $O(N \\log N)$.\n\n$$T(N) = 2T(N/2) + O(N)$$\n\nUse `System.out.println` to print.'
        }
      />,
    );

    expect(screen.queryByText(/\$O\(1\)\$/)).not.toBeInTheDocument();
    expect(screen.getByText('O(1)')).toBeInTheDocument();
    expect(screen.getByText(/O\(N log N\)/)).toBeInTheDocument();
    expect(screen.getByText('T(N) = 2T(N/2) + O(N)')).toBeInTheDocument();
    expect(screen.getByText('System.out.println')).toBeInTheDocument();
  });
});
