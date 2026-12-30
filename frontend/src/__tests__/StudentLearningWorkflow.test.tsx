import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { SafeMarkdown } from '../components/student/SafeMarkdown';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ProtectedRoute } from '../components/ProtectedRoute';
import { AuthProvider } from '../context/AuthContext';
import { AppLayout } from '../layouts/AppLayout';
import { ApiClientError } from '../api/client';
import { StudentCourseWorkspacePage } from '../pages/StudentCourseWorkspacePage';
import { StudentLandingPage } from '../pages/StudentLandingPage';
import { authService } from '../services/authService';
import { studentLearningService } from '../services/studentLearningService';
import { workspaceService } from '../services/workspaceService';
import type {
  CodingAssessmentSubmissionsResponse,
  StudentChapterDetailResponse,
  StudentCodingSubmissionDetailResponse,
  StudentOfferingSummaryResponse,
  StudentQuizAttemptResultResponse,
  StudentQuizDetailResponse,
  StudentWorkspaceResponse,
  UserResponse,
} from '../types/api';

vi.mock('../services/authService', () => ({
  authService: {
    getCurrentUser: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
    activate: vi.fn(),
    changePassword: vi.fn(),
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
    runCodingPreview: vi.fn(),
    submitCodingSolution: vi.fn(),
    listCodingSubmissions: vi.fn(),
    getCodingSubmissionDetail: vi.fn(),
    cancelCodingSubmission: vi.fn(),
    evaluateChapterUnlock: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedWorkspaceService = vi.mocked(workspaceService);
const mockedStudentService = vi.mocked(studentLearningService);

function makeStudentUser(): UserResponse {
  return {
    id: 'stu-001',
    name: 'Ananya Sharma',
    email: 'ananya@university.edu',
    role: 'STUDENT',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: '2026-09-01T00:00:00Z',
    updatedAt: '2026-09-01T00:00:00Z',
  };
}

function makeActiveOffering(): StudentOfferingSummaryResponse {
  return {
    offeringId: 'off-cs301',
    courseId: 'crs-cs301',
    courseCode: 'CS-301',
    courseTitle: 'Data Structures & Algorithms',
    offeringTitle: 'Fall 2026 · Section A',
    academicTerm: 'Fall 2026',
    offeringStatus: 'ACTIVE',
    offeringVersionId: 'ov-001',
    courseVersionId: 'cv-001',
    versionNumber: 1,
    courseVersionStatus: 'PUBLISHED',
    enrollmentId: 'enr-001',
    enrollmentStatus: 'ACTIVE',
    enrolledAt: '2026-09-01T08:00:00Z',
    endedAt: null,
    endedReason: null,
    totalChapters: 2,
    unlockedChapters: 1,
    nextDeadlineAt: '2026-12-20T23:59:00Z',
    accessibleForLearning: true,
  };
}

function makeHistoricalOffering(): StudentOfferingSummaryResponse {
  return {
    offeringId: 'off-cs101-old',
    courseId: 'crs-cs101',
    courseCode: 'CS-101',
    courseTitle: 'Introductory Programming',
    offeringTitle: 'Spring 2026 · Archive',
    academicTerm: 'Spring 2026',
    offeringStatus: 'ARCHIVED',
    offeringVersionId: 'ov-old',
    courseVersionId: 'cv-old',
    versionNumber: 1,
    courseVersionStatus: 'PUBLISHED',
    enrollmentId: 'enr-old',
    enrollmentStatus: 'DROPPED',
    enrolledAt: '2026-01-10T08:00:00Z',
    endedAt: '2026-03-15T12:00:00Z',
    endedReason: 'Section transfer',
    totalChapters: 1,
    unlockedChapters: 1,
    nextDeadlineAt: null,
    accessibleForLearning: false,
  };
}

function makeWorkspace(overrides?: Partial<StudentWorkspaceResponse>): StudentWorkspaceResponse {
  return {
    offering: makeActiveOffering(),
    completedChapters: 0,
    totalChapters: 2,
    chapters: [
      {
        chapterId: 'ch-1',
        courseVersionId: 'cv-001',
        lineageId: 'lin-1',
        chapterOrder: 1,
        title: 'Balanced Trees & Asymptotics',
        summary: 'Core tree invariants and Java implementations.',
        unlocked: true,
        unlockedAt: '2026-09-01T08:00:00Z',
        unlockReason: 'FIRST_CHAPTER',
        deadline: {
          id: 'dl-1',
          dueAt: '2026-12-20T23:59:00Z',
          blockAfterDeadline: false,
        },
        assessments: [
          {
            assessmentId: 'quiz-1',
            chapterId: 'ch-1',
            courseVersionId: 'cv-001',
            assessmentType: 'QUIZ',
            title: 'AVL Rotation Quiz',
            instructionsMarkdown: 'Verify rotation invariants.',
            passingScorePercent: 75,
            required: true,
            active: true,
            codingProblemId: null,
            attemptCount: 1,
            bestEffectiveScorePercent: 85,
            passedEffectively: true,
            latestCodingStatus: null,
          },
          {
            assessmentId: 'code-1',
            chapterId: 'ch-1',
            courseVersionId: 'cv-001',
            assessmentType: 'CODING',
            title: 'Balanced Preorder Java Lab',
            instructionsMarkdown: 'Implement preorder traversal in Main.java.',
            passingScorePercent: 70,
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
      {
        chapterId: 'ch-2',
        courseVersionId: 'cv-001',
        lineageId: 'lin-2',
        chapterOrder: 2,
        title: 'Heaps & Priority Queues',
        summary: 'Binary heap percolate operations.',
        unlocked: false,
        unlockedAt: null,
        unlockReason: 'LOCKED_PREDECESSOR_INCOMPLETE',
        deadline: null,
        assessments: [],
      },
    ],
    ...overrides,
  };
}

function makeChapter1Detail(): StudentChapterDetailResponse {
  return {
    offeringId: 'off-cs301',
    offeringVersionId: 'ov-001',
    courseVersionId: 'cv-001',
    chapterId: 'ch-1',
    lineageId: 'lin-1',
    chapterOrder: 1,
    title: 'Balanced Trees & Asymptotics',
    summary: 'Core tree invariants and Java implementations.',
    unlocked: true,
    unlockedAt: '2026-09-01T08:00:00Z',
    unlockReason: 'FIRST_CHAPTER',
    deadline: {
      id: 'dl-1',
      dueAt: '2026-12-20T23:59:00Z',
      blockAfterDeadline: false,
    },
    lessons: [
      {
        id: 'les-1',
        chapterId: 'ch-1',
        lessonOrder: 1,
        title: 'Tree Rotations',
        contentMarkdown:
          '# AVL Fundamentals\n\nUse **single** and `double` rotations.\n\n- Check height diff\n- Rebalance root\n\n```java\nint h = Math.max(left, right) + 1;\n```\n\n<script>alert("xss")</script>',
        materials: [
          {
            id: 'mat-safe',
            lessonId: 'les-1',
            materialOrder: 1,
            materialType: 'ARTICLE',
            title: 'AVL Visual Guide',
            contentUrl: 'https://university.edu/avl-guide',
            contentText: 'Walkthrough of LL and LR rotations.',
          },
          {
            id: 'mat-unsafe',
            lessonId: 'les-1',
            materialOrder: 2,
            materialType: 'LINK',
            title: 'Malicious Link',
            contentUrl: 'javascript:alert(1)',
            contentText: null,
          },
        ],
      },
    ],
    quizzes: makeWorkspace().chapters[0].assessments.filter((a) => a.assessmentType === 'QUIZ'),
    codingAssessments: [
      {
        assessmentId: 'code-1',
        chapterId: 'ch-1',
        title: 'Balanced Preorder Java Lab',
        instructionsMarkdown: 'Write a Java 21 solution in Main.java.',
        passingScorePercent: 70,
        required: true,
        active: true,
        problem: {
          id: 'prob-1',
          chapterId: 'ch-1',
          title: 'Balanced Preorder Serializer',
          promptMarkdown: 'Read integers from stdin and print preorder.',
          starterCode: 'public class Main {\n  public static void main(String[] args) {\n    System.out.println("starter");\n  }\n}\n',
          passingScorePercent: 70,
          timeLimitMs: 1000,
          memoryLimitMb: 256,
          publicTestCases: [
            {
              id: 'tc-pub-1',
              problemId: 'prob-1',
              caseOrder: 1,
              inputData: '3\n2 1 3',
              expectedOutput: '2 1 3',
              weight: 10,
            },
          ],
        },
        latestSubmission: null,
      },
    ],
  };
}

function makeQuizDetail(): StudentQuizDetailResponse {
  return {
    offeringId: 'off-cs301',
    offeringVersionId: 'ov-001',
    courseVersionId: 'cv-001',
    chapterId: 'ch-1',
    assessmentId: 'quiz-1',
    title: 'AVL Rotation Quiz',
    instructionsMarkdown: 'Select carefully; partial credit applies to multiple-choice items.',
    passingScorePercent: 75,
    required: true,
    active: true,
    canSubmit: true,
    deadline: {
      id: 'dl-1',
      dueAt: '2026-12-20T23:59:00Z',
      blockAfterDeadline: false,
    },
    questions: [
      {
        id: 'q-1',
        assessmentId: 'quiz-1',
        questionOrder: 1,
        questionType: 'SINGLE_CHOICE',
        promptMarkdown: 'Which rotation restores Left-Left imbalance?',
        points: 2,
        options: [
          { id: 'opt-1a', questionId: 'q-1', optionOrder: 1, optionText: 'Right rotation' },
          { id: 'opt-1b', questionId: 'q-1', optionOrder: 2, optionText: 'Left rotation' },
        ],
      },
      {
        id: 'q-2',
        assessmentId: 'quiz-1',
        questionOrder: 2,
        questionType: 'MULTIPLE_CHOICE',
        promptMarkdown: 'Select true statements about AVL trees.',
        points: 4,
        options: [
          { id: 'opt-2a', questionId: 'q-2', optionOrder: 1, optionText: 'Height is O(log n)' },
          { id: 'opt-2b', questionId: 'q-2', optionOrder: 2, optionText: 'Balance factor in [-1, 1]' },
          { id: 'opt-2c', questionId: 'q-2', optionOrder: 3, optionText: 'No rotations ever needed' },
        ],
      },
    ],
    attemptHistory: [
      {
        id: 'att-prev',
        assessmentId: 'quiz-1',
        offeringId: 'off-cs301',
        offeringVersionId: 'ov-001',
        enrollmentId: 'enr-001',
        attemptKey: 'prev-key-1',
        status: 'GRADED',
        rawScore: 3,
        maxScore: 6,
        scorePercent: 50,
        passed: false,
        effectiveScorePercent: 85,
        effectivePassed: true,
        adjustedAt: '2026-11-10T10:00:00Z',
        adjustmentReason: 'Approved rubric appeal',
        startedAt: '2026-11-09T09:00:00Z',
        submittedAt: '2026-11-09T09:10:00Z',
      },
    ],
  };
}

function makeCodingSubmissionsResponse(
  submissions: StudentCodingSubmissionDetailResponse[] = [],
  canSubmit = true,
): CodingAssessmentSubmissionsResponse {
  const detail = makeChapter1Detail().codingAssessments[0];
  return {
    offeringId: 'off-cs301',
    offeringVersionId: 'ov-001',
    assessmentId: 'code-1',
    chapterId: 'ch-1',
    title: 'Balanced Preorder Java Lab',
    instructionsMarkdown: 'Write Main.java cleanly.',
    passingScorePercent: 70,
    required: true,
    active: true,
    canSubmit,
    deadline: {
      id: 'dl-1',
      dueAt: '2026-12-20T23:59:00Z',
      blockAfterDeadline: false,
    },
    problem: detail.problem,
    submissions,
    nextChapterUnlock: null,
  };
}

function renderStudentRoute(initialEntry: string) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });

  return render(
    <QueryClientProvider client={queryClient}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialEntry]}>
          <Routes>
            <Route
              element={
                <ProtectedRoute allowedRoles={['STUDENT']}>
                  <AppLayout />
                </ProtectedRoute>
              }
            >
              <Route path="/student" element={<StudentLandingPage />} />
              <Route path="/student/offerings/:offeringId" element={<StudentCourseWorkspacePage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();
  mockedAuthService.getCurrentUser.mockResolvedValue(makeStudentUser());
  mockedWorkspaceService.getStudentOverview.mockResolvedValue({
    role: 'STUDENT',
    message: 'Student workspace authorized.',
    phaseStatus: 'PHASE_3_ACTIVE',
  });
});

afterEach(() => {
  vi.useRealTimers();
});

describe('Student Learning Dashboard & Course Workspace (Stage 3.3B-3C)', () => {
  it('renders Student dashboard error + retry recovery and then active/historical offerings with recent results', async () => {
    mockedStudentService.listOfferings
      .mockRejectedValueOnce(
        new ApiClientError({
          status: 503,
          errorCode: 'SERVICE_UNAVAILABLE',
          message: 'Database temporarily busy',
        }),
      )
      .mockResolvedValueOnce([makeActiveOffering(), makeHistoricalOffering()]);

    mockedStudentService.getWorkspace.mockImplementation(async (id) => {
      if (id === 'off-cs301') return makeWorkspace();
      return {
        offering: makeHistoricalOffering(),
        completedChapters: 0,
        totalChapters: 1,
        chapters: [],
      };
    });

    renderStudentRoute('/student');

    expect(await screen.findByText('Unable to load your dashboard')).toBeInTheDocument();
    expect(screen.getByText('Database temporarily busy')).toBeInTheDocument();

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('Data Structures & Algorithms')).toBeInTheDocument();
    expect(screen.getByText('Introductory Programming')).toBeInTheDocument();
    expect(screen.getByText(/0 of 2 chapters completed/i)).toBeInTheDocument();
    expect(screen.getByText(/Chapter 1 · Balanced Trees & Asymptotics/i)).toBeInTheDocument();
    expect(screen.getByText('Recent Quiz Results')).toBeInTheDocument();
    expect(screen.getByText('85% · Passed')).toBeInTheDocument();
    expect(screen.getAllByRole('link', { name: /Continue Learning/i })[1]).toHaveAttribute(
      'href',
      '/student/offerings/off-cs301',
    );
    expect(screen.getByRole('link', { name: /View Past Results/i })).toHaveAttribute(
      'href',
      '/student/offerings/off-cs101-old',
    );
  });

  it('shows Dual-Gate status, protects locked chapters, safely renders Markdown/links, and evaluates chapter unlock', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());
    mockedStudentService.evaluateChapterUnlock.mockResolvedValue({
      offeringId: 'off-cs301',
      chapterId: 'ch-2',
      unlocked: false,
      unlockedAt: null,
      reasonCode: 'MISSING_CODING_PASS',
    });

    renderStudentRoute('/student/offerings/off-cs301');

    expect(await screen.findByRole('heading', { name: 'Data Structures & Algorithms' })).toBeInTheDocument();
    // Breadcrumbs in AppLayout
    expect(screen.getByRole('navigation', { name: 'Breadcrumb' })).toHaveTextContent('Course Workspace');

    // Chapter completion indicators
    expect(screen.getByText('Quiz: 1/1 Passed')).toBeInTheDocument();
    expect(screen.getByText('Coding: 0/1 Passed')).toBeInTheDocument();

    // Safe Markdown renders structured elements without raw HTML script injection
    expect(await screen.findByText('Tree Rotations')).toBeInTheDocument();
    expect(screen.getByRole('heading', { name: 'AVL Fundamentals' })).toBeInTheDocument();
    expect(document.querySelector('script')).toBeNull();

    // Safe HTTPS material link rendered; javascript: link blocked with friendly message
    const safeLink = screen.getByRole('link', { name: /Open Reference Resource/i });
    expect(safeLink).toHaveAttribute('href', 'https://university.edu/avl-guide');
    expect(
      screen.getByText('This link could not be opened because its web address is invalid.'),
    ).toBeInTheDocument();

    // Selecting locked Chapter 2 hides content and calls evaluateChapterUnlock
    const lockedBtn = screen.getByRole('button', { name: /Heaps & Priority Queues/i });
    fireEvent.click(lockedBtn);

    expect(
      await screen.findByText(/Chapter 2: Heaps & Priority Queues is Locked/i),
    ).toBeInTheDocument();
    expect(mockedStudentService.getChapterDetail).toHaveBeenCalledTimes(1);

    fireEvent.click(screen.getByRole('button', { name: /Check Chapter Access/i }));
    await waitFor(() => {
      expect(mockedStudentService.evaluateChapterUnlock).toHaveBeenCalledWith('off-cs301', 'ch-2');
    });
    expect(
      await screen.findByText('Pass the coding assessment in the previous chapter to unlock this chapter.'),
    ).toBeInTheDocument();
  });

  it('handles quiz selection, confirmation modal, idempotent retry, partial credit, Admin adjustment display, and retakes', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());
    mockedStudentService.getQuizDetail.mockResolvedValue(makeQuizDetail());

    const gradedResult: StudentQuizAttemptResultResponse = {
      id: 'att-new-1',
      assessmentId: 'quiz-1',
      chapterId: 'ch-1',
      courseVersionId: 'cv-001',
      offeringId: 'off-cs301',
      offeringVersionId: 'ov-001',
      enrollmentId: 'enr-001',
      attemptKey: 'mock-key',
      status: 'GRADED',
      rawScore: 4,
      maxScore: 6,
      scorePercent: 67,
      passed: false,
      effectiveScorePercent: 80,
      effectivePassed: true,
      startedAt: '2026-12-01T10:00:00Z',
      submittedAt: '2026-12-01T10:02:00Z',
      adjustments: [
        {
          id: 'adj-1',
          previousScorePercent: 67,
          newScorePercent: 80,
          previousPassed: false,
          newPassed: true,
          adjustmentReason: 'Accepted partial proof answer',
          adjustedAt: '2026-12-01T11:00:00Z',
        },
      ],
      answers: [
        {
          id: 'ans-1',
          attemptId: 'att-new-1',
          questionId: 'q-1',
          selectedOptionIds: ['opt-1a'],
          questionPoints: 2,
          earnedPoints: 2,
          fullyCorrect: true,
          answeredAt: '2026-12-01T10:02:00Z',
        },
        {
          id: 'ans-2',
          attemptId: 'att-new-1',
          questionId: 'q-2',
          selectedOptionIds: ['opt-2a'],
          questionPoints: 4,
          earnedPoints: 2,
          fullyCorrect: false,
          answeredAt: '2026-12-01T10:02:00Z',
        },
      ],
      nextChapterUnlock: {
        offeringId: 'off-cs301',
        chapterId: 'ch-2',
        unlocked: false,
        unlockedAt: null,
        reasonCode: 'MISSING_CODING_PASS',
      },
    };

    mockedStudentService.submitQuizAttempt
      .mockRejectedValueOnce(new Error('Network timeout'))
      .mockResolvedValueOnce(gradedResult)
      .mockResolvedValueOnce({ ...gradedResult, id: 'att-retake-2' });
    mockedStudentService.getQuizAttemptDetail.mockResolvedValue(gradedResult);

    renderStudentRoute('/student/offerings/off-cs301');

    const quizTab = await screen.findByRole('tab', { name: /Chapter Quiz/i });
    fireEvent.click(quizTab);

    expect(await screen.findByText('Which rotation restores Left-Left imbalance?')).toBeInTheDocument();
    // Previous attempts shows updated score pill
    expect(screen.getByText('Updated from 50%')).toBeInTheDocument();
    expect(screen.getByText(/Note: Approved rubric appeal/)).toBeInTheDocument();

    // Select single choice radio and multiple choice checkbox
    fireEvent.click(screen.getByLabelText('Right rotation'));
    fireEvent.click(screen.getByLabelText('Height is O(log n)'));

    // Open confirmation dialog and confirm
    fireEvent.click(screen.getByRole('button', { name: /Submit Quiz Attempt/i }));
    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/2 of 2 questions/i)).toBeInTheDocument();
    fireEvent.click(within(dialog).getByRole('button', { name: 'Submit Quiz' }));

    // Network failure retains same attemptKey for retry
    expect(await screen.findByRole('button', { name: /Try Again/i })).toBeInTheDocument();
    const firstAttemptKey = mockedStudentService.submitQuizAttempt.mock.calls[0][2].attemptKey;

    fireEvent.click(screen.getByRole('button', { name: /Try Again/i }));

    await waitFor(() => {
      expect(mockedStudentService.submitQuizAttempt).toHaveBeenCalledTimes(2);
    });
    const retryAttemptKey = mockedStudentService.submitQuizAttempt.mock.calls[1][2].attemptKey;
    expect(retryAttemptKey).toBe(firstAttemptKey);

    // Displays simplified Quiz Completed summary, Admin adjustment & Correct / Partially correct review
    expect(await screen.findByText('Quiz Completed')).toBeInTheDocument();
    expect(screen.getByText('4 / 6')).toBeInTheDocument();
    expect(screen.getByText('80%')).toBeInTheDocument();
    expect(screen.getByText('Good job! You passed the quiz.')).toBeInTheDocument();
    expect(screen.getByText('Admin Score Adjustment Applied')).toBeInTheDocument();
    expect(screen.getByText('Correct')).toBeInTheDocument();
    expect(screen.getByText('Partially correct')).toBeInTheDocument();
    expect(screen.queryByText('Full Credit')).not.toBeInTheDocument();
    expect(screen.queryByText(/Effective: PASSED/i)).not.toBeInTheDocument();
    expect(screen.queryByText(/Original auto-graded score/i)).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /Submit Quiz Attempt/i })).not.toBeInTheDocument();

    // Unlimited retake generates a fresh attemptKey
    fireEvent.click(screen.getByRole('button', { name: /Start New Attempt/i }));
    fireEvent.click(screen.getByLabelText('Right rotation'));
    fireEvent.click(screen.getByRole('button', { name: /Submit Quiz Attempt/i }));
    fireEvent.click(within(screen.getByRole('dialog')).getByRole('button', { name: 'Submit Quiz' }));

    await waitFor(() => {
      expect(mockedStudentService.submitQuizAttempt).toHaveBeenCalledTimes(3);
    });
    const retakeKey = mockedStudentService.submitQuizAttempt.mock.calls[2][2].attemptKey;
    expect(retakeKey).not.toBe(firstAttemptKey);
  });

  it('displays 100% score celebration and handles incorrect answers with retake restriction cleanly', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());
    mockedStudentService.getQuizDetail.mockResolvedValue({
      ...makeQuizDetail(),
      canSubmit: false,
      attemptHistory: [
        {
          id: 'att-100',
          assessmentId: 'quiz-1',
          offeringId: 'off-cs301',
          offeringVersionId: 'ov-001',
          enrollmentId: 'enr-001',
          attemptKey: 'key-100',
          status: 'GRADED',
          rawScore: 6,
          maxScore: 6,
          scorePercent: 100,
          passed: true,
          effectiveScorePercent: 100,
          effectivePassed: true,
          adjustedAt: null,
          adjustmentReason: null,
          startedAt: '2026-12-01T10:00:00Z',
          submittedAt: '2026-12-01T10:01:00Z',
        },
        {
          id: 'att-fail',
          assessmentId: 'quiz-1',
          offeringId: 'off-cs301',
          offeringVersionId: 'ov-001',
          enrollmentId: 'enr-001',
          attemptKey: 'key-fail',
          status: 'GRADED',
          rawScore: 2,
          maxScore: 6,
          scorePercent: 33,
          passed: false,
          effectiveScorePercent: 33,
          effectivePassed: false,
          adjustedAt: null,
          adjustmentReason: null,
          startedAt: '2026-12-01T09:00:00Z',
          submittedAt: '2026-12-01T09:01:00Z',
        },
      ],
    });

    const perfectResult: StudentQuizAttemptResultResponse = {
      id: 'att-100',
      assessmentId: 'quiz-1',
      chapterId: 'ch-1',
      courseVersionId: 'cv-001',
      offeringId: 'off-cs301',
      offeringVersionId: 'ov-001',
      enrollmentId: 'enr-001',
      attemptKey: 'key-100',
      status: 'GRADED',
      rawScore: 6,
      maxScore: 6,
      scorePercent: 100,
      passed: true,
      effectiveScorePercent: 100,
      effectivePassed: true,
      startedAt: '2026-12-01T10:00:00Z',
      submittedAt: '2026-12-01T10:01:00Z',
      adjustments: [],
      answers: [
        {
          id: 'ans-100-1',
          attemptId: 'att-100',
          questionId: 'q-1',
          selectedOptionIds: ['opt-1a'],
          questionPoints: 2,
          earnedPoints: 2,
          fullyCorrect: true,
          answeredAt: '2026-12-01T10:01:00Z',
        },
        {
          id: 'ans-100-2',
          attemptId: 'att-100',
          questionId: 'q-2',
          selectedOptionIds: ['opt-2a'],
          questionPoints: 4,
          earnedPoints: 4,
          fullyCorrect: true,
          answeredAt: '2026-12-01T10:01:00Z',
        },
      ],
      nextChapterUnlock: {
        offeringId: 'off-cs301',
        chapterId: 'ch-2',
        unlocked: true,
        unlockedAt: '2026-12-01T10:01:00Z',
        reasonCode: 'DUAL_GATE_PASSED',
      },
    };

    const failResult: StudentQuizAttemptResultResponse = {
      ...perfectResult,
      id: 'att-fail',
      rawScore: 2,
      scorePercent: 33,
      passed: false,
      effectiveScorePercent: 33,
      effectivePassed: false,
      answers: [
        {
          id: 'ans-fail-1',
          attemptId: 'att-fail',
          questionId: 'q-1',
          selectedOptionIds: ['opt-1a'],
          questionPoints: 2,
          earnedPoints: 2,
          fullyCorrect: true,
          answeredAt: '2026-12-01T09:01:00Z',
        },
        {
          id: 'ans-fail-2',
          attemptId: 'att-fail',
          questionId: 'q-2',
          selectedOptionIds: ['opt-2b'],
          questionPoints: 4,
          earnedPoints: 0,
          fullyCorrect: false,
          answeredAt: '2026-12-01T09:01:00Z',
        },
      ],
      nextChapterUnlock: null,
    };

    mockedStudentService.getQuizAttemptDetail
      .mockResolvedValueOnce(perfectResult)
      .mockResolvedValueOnce(failResult);

    renderStudentRoute('/student/offerings/off-cs301');
    fireEvent.click(await screen.findByRole('tab', { name: /Chapter Quiz/i }));

    const inspectButtons = await screen.findAllByRole('button', { name: 'View Results' });
    fireEvent.click(inspectButtons[0]);

    expect(
      await screen.findByText('Excellent work! You answered all questions correctly.'),
    ).toBeInTheDocument();
    expect(screen.getByText('6 / 6')).toBeInTheDocument();
    expect(screen.getByText('Next chapter unlocked')).toBeInTheDocument();
    expect(screen.queryByText(/DUAL_GATE_PASSED/)).not.toBeInTheDocument();
    expect(screen.getByText('Retakes are currently unavailable for this quiz.')).toBeInTheDocument();

    fireEvent.click(inspectButtons[1]);
    expect(
      await screen.findByText('Review the answers below and try again when you are ready.'),
    ).toBeInTheDocument();
    expect(screen.getByText('2 / 6')).toBeInTheDocument();
    expect(screen.getByText('Incorrect')).toBeInTheDocument();
  });

  it('handles coding submission validation, idempotent retry, live polling to PASSED, public results, and zero hidden test exposure', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());

    const queuedSub: StudentCodingSubmissionDetailResponse = {
      id: 'sub-101',
      assessmentId: 'code-1',
      problemId: 'prob-1',
      offeringId: 'off-cs301',
      offeringVersionId: 'ov-001',
      enrollmentId: 'enr-001',
      fileName: 'Main.java',
      status: 'QUEUED',
      scorePercent: 0,
      passed: false,
      compilerOutput: null,
      submittedAt: '2026-12-01T12:00:00Z',
      startedAt: null,
      completedAt: null,
      sourceCode: 'public class Main { public static void main(String[] a) { System.out.println("2 1 3"); } }',
      publicTestCaseResults: [],
      nextChapterUnlock: null,
    };

    const passedSub: StudentCodingSubmissionDetailResponse = {
      ...queuedSub,
      status: 'PASSED',
      scorePercent: 100,
      passed: true,
      compilerOutput: 'javac Main.java: exit 0',
      completedAt: '2026-12-01T12:00:05Z',
      publicTestCaseResults: [
        {
          id: 'res-pub-1',
          submissionId: 'sub-101',
          testCaseId: 'tc-pub-1',
          caseOrder: 1,
          outcome: 'PASSED',
          passed: true,
          executionTimeMs: 14,
          actualOutputExcerpt: '2 1 3',
          errorExcerpt: null,
        },
      ],
      nextChapterUnlock: {
        offeringId: 'off-cs301',
        chapterId: 'ch-2',
        unlocked: true,
        unlockedAt: '2026-12-01T12:00:05Z',
        reasonCode: 'UNLOCKED_DUAL_GATE',
      },
    };

    mockedStudentService.listCodingSubmissions
      .mockResolvedValueOnce(makeCodingSubmissionsResponse([]))
      .mockResolvedValueOnce(makeCodingSubmissionsResponse([queuedSub]))
      .mockResolvedValue(makeCodingSubmissionsResponse([passedSub]));

    mockedStudentService.submitCodingSolution
      .mockRejectedValueOnce(
        new ApiClientError({
          status: 504,
          errorCode: 'GATEWAY_TIMEOUT',
          message: 'Gateway timeout',
        }),
      )
      .mockResolvedValueOnce(queuedSub);

    mockedStudentService.getCodingSubmissionDetail
      .mockResolvedValueOnce(queuedSub)
      .mockResolvedValue(passedSub);

    renderStudentRoute('/student/offerings/off-cs301');

    const codingTab = await screen.findByRole('tab', { name: /Coding Assessment/i });
    fireEvent.click(codingTab);

    const editor = await screen.findByLabelText(/Source Editor \(Main\.java\)/i);
    expect((editor as HTMLTextAreaElement).value).toContain('System.out.println("starter");');
    // Explicit light-on-dark editor contrast classes (prevents invisible var(--paper) text in dark mode)
    expect(editor.className).toContain('bg-charcoal-editor');
    expect(editor.className).toContain('text-[#f5f5f4]');
    expect(editor.className).not.toContain('text-cream');

    // Switching dark/light theme on <html> never clears or resets edited user code
    document.documentElement.setAttribute('data-theme', 'dark');
    fireEvent.change(editor, { target: { value: 'public class Main { /* dark edit */ }' } });
    document.documentElement.setAttribute('data-theme', 'light');
    expect((editor as HTMLTextAreaElement).value).toBe('public class Main { /* dark edit */ }');
    document.documentElement.removeAttribute('data-theme');

    // Problem statement renders once without duplicate instructions or technical jargon
    expect(screen.getAllByText('Read integers from stdin and print preorder.')).toHaveLength(1);
    expect(screen.queryByText('Write Main.java cleanly.')).not.toBeInTheDocument();
    expect(screen.queryByText(/Java 21 Sandbox Lab/i)).not.toBeInTheDocument();
    expect(screen.getByText('Pass: 70%')).toBeInTheDocument();
    expect(screen.queryByText('1000 ms')).not.toBeInTheDocument();
    expect(screen.queryByText('256 MB')).not.toBeInTheDocument();
    expect(screen.getByText('Sample 1')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Reset Code/i })).toBeInTheDocument();

    // Enforce size limit client-side with friendly message
    const hugeSource = 'a'.repeat(65_537);
    fireEvent.change(editor, { target: { value: hugeSource } });
    expect(await screen.findByText(/Your code exceeds the maximum allowed size/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Submit Assessment/i })).toBeDisabled();

    // Valid source submission + idempotent retry
    const validCode = queuedSub.sourceCode;
    fireEvent.change(editor, { target: { value: validCode } });
    fireEvent.click(screen.getByRole('button', { name: /Submit Assessment/i }));

    expect(await screen.findByRole('button', { name: /Try Again/i })).toBeInTheDocument();
    const firstIdemKey = mockedStudentService.submitCodingSolution.mock.calls[0][2].idempotencyKey;
    expect(mockedStudentService.submitCodingSolution.mock.calls[0][2].fileName).toBe('Main.java');

    fireEvent.click(screen.getByRole('button', { name: /Try Again/i }));

    await waitFor(() => {
      expect(mockedStudentService.submitCodingSolution).toHaveBeenCalledTimes(2);
    });
    expect(mockedStudentService.submitCodingSolution.mock.calls[1][2].idempotencyKey).toBe(firstIdemKey);

    expect(await screen.findByText('Your code is being checked...')).toBeInTheDocument();
    expect(screen.getByText('Your code is being checked. This may take a few moments.')).toBeInTheDocument();
    expect(await screen.findByRole('button', { name: /Cancel Submission/i })).toBeInTheDocument();

    // Advance interval so polling transitions submission to PASSED and displays friendly results
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2200);
    });
    expect(await screen.findByText('Great work! All tests passed.')).toBeInTheDocument();
    expect(screen.getByText('javac Main.java: exit 0')).toBeInTheDocument();
    expect(screen.getByText('Test 1 — Passed')).toBeInTheDocument();
    expect(screen.getByText('Next chapter unlocked')).toBeInTheDocument();
    expect(screen.getByText('View Your Submitted Code')).toBeInTheDocument();
    expect(screen.getByText('Previous Submissions')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /View Code/i })).toBeInTheDocument();
    // Never renders hidden test weights or counts
    expect(screen.queryByText(/Hidden Case #/i)).not.toBeInTheDocument();
  });

  it('supports cancelling an in-flight coding submission and surfacing 409 conflict errors', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());

    const queuedSub: StudentCodingSubmissionDetailResponse = {
      id: 'sub-202',
      assessmentId: 'code-1',
      problemId: 'prob-1',
      offeringId: 'off-cs301',
      offeringVersionId: 'ov-001',
      enrollmentId: 'enr-001',
      fileName: 'Main.java',
      status: 'RUNNING',
      scorePercent: 0,
      passed: false,
      compilerOutput: null,
      submittedAt: '2026-12-01T12:05:00Z',
      startedAt: '2026-12-01T12:05:01Z',
      completedAt: null,
      sourceCode: 'public class Main { public static void main(String[] a) {} }',
      publicTestCaseResults: [],
      nextChapterUnlock: null,
    };
    const cancelledSub: StudentCodingSubmissionDetailResponse = {
      ...queuedSub,
      status: 'CANCELLED',
      completedAt: '2026-12-01T12:05:03Z',
    };

    mockedStudentService.listCodingSubmissions
      .mockResolvedValueOnce(makeCodingSubmissionsResponse([queuedSub]))
      .mockResolvedValueOnce(makeCodingSubmissionsResponse([cancelledSub]));
    mockedStudentService.getCodingSubmissionDetail
      .mockResolvedValueOnce(queuedSub)
      .mockResolvedValueOnce(cancelledSub);
    mockedStudentService.cancelCodingSubmission.mockResolvedValueOnce({
      cancelledOrSignalled: true,
      submission: cancelledSub,
    });
    mockedStudentService.submitCodingSolution.mockRejectedValueOnce(
      new ApiClientError({
        status: 409,
        errorCode: 'DEADLINE_PASSED',
        message: 'Submission blocked by hard deadline cutoff.',
      }),
    );

    renderStudentRoute('/student/offerings/off-cs301');

    fireEvent.click(await screen.findByRole('tab', { name: /Coding Assessment/i }));

    const cancelBtn = await screen.findByRole('button', { name: /Cancel Submission/i });
    fireEvent.click(cancelBtn);

    await waitFor(() => {
      expect(mockedStudentService.cancelCodingSubmission).toHaveBeenCalledWith('sub-202');
    });
    expect(await screen.findByText('Submission Cancelled')).toBeInTheDocument();

    // After cancellation completes, submit triggers 409 error cleanly
    fireEvent.click(screen.getByRole('button', { name: /Submit Assessment/i }));
    expect(await screen.findByText('Submission blocked by hard deadline cutoff.')).toBeInTheDocument();
  });

  it('displays friendly feedback for unsuccessful coding submissions', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());

    const failedSub: StudentCodingSubmissionDetailResponse = {
      id: 'sub-303',
      assessmentId: 'code-1',
      problemId: 'prob-1',
      offeringId: 'off-cs301',
      offeringVersionId: 'ov-001',
      enrollmentId: 'enr-001',
      fileName: 'Main.java',
      status: 'WRONG_ANSWER',
      scorePercent: 50,
      passed: false,
      compilerOutput: null,
      submittedAt: '2026-12-01T12:10:00Z',
      startedAt: '2026-12-01T12:10:01Z',
      completedAt: '2026-12-01T12:10:02Z',
      sourceCode: 'public class Main { public static void main(String[] a) {} }',
      publicTestCaseResults: [
        {
          id: 'tcr-1',
          submissionId: 'sub-303',
          testCaseId: 'tc-pub-1',
          caseOrder: 1,
          outcome: 'WRONG_ANSWER',
          passed: false,
          executionTimeMs: 42,
          actualOutputExcerpt: '1 2 3',
          errorExcerpt: null,
        },
      ],
      nextChapterUnlock: null,
    };

    mockedStudentService.listCodingSubmissions.mockResolvedValue(makeCodingSubmissionsResponse([failedSub]));

    renderStudentRoute('/student/offerings/off-cs301');
    fireEvent.click(await screen.findByRole('tab', { name: /Coding Assessment/i }));

    expect(
      await screen.findByText("Some tests didn't pass. Review your code and try again."),
    ).toBeInTheDocument();
    expect(screen.getByText('Incorrect Output')).toBeInTheDocument();
    expect(screen.getByText('Test 1 — Incorrect Output')).toBeInTheDocument();
    expect(screen.getByText('Needs Improvement')).toBeInTheDocument();
  });

  it('renders read-only historical review mode cleanly with submissions disabled for dropped enrollments', async () => {
    const historicalWs = makeWorkspace({
      offering: makeHistoricalOffering(),
      completedChapters: 0,
      totalChapters: 1,
      chapters: [
        {
          ...makeWorkspace().chapters[0],
          assessments: [makeWorkspace().chapters[0].assessments[0]],
        },
      ],
    });
    mockedStudentService.getWorkspace.mockResolvedValue(historicalWs);
    mockedStudentService.getQuizDetail.mockResolvedValue({
      ...makeQuizDetail(),
      canSubmit: false,
    });

    renderStudentRoute('/student/offerings/off-cs101-old');

    expect(await screen.findByText(/now in read-only mode/i)).toBeInTheDocument();
    expect(await screen.findByText(/Previous Attempts \(1\)/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Submit Quiz Attempt/i })).toBeDisabled();
    expect(mockedStudentService.getChapterDetail).not.toHaveBeenCalled();
  });

  it('runs Java 25 preview code with custom stdin, displays console output, and handles provider unavailability', async () => {
    mockedStudentService.getWorkspace.mockResolvedValue(makeWorkspace());
    mockedStudentService.getChapterDetail.mockResolvedValue(makeChapter1Detail());
    mockedStudentService.listCodingSubmissions.mockResolvedValue(makeCodingSubmissionsResponse([]));
    mockedStudentService.runCodingPreview
      .mockResolvedValueOnce({
        status: 'SUCCESS',
        stdout: 'Sum=15\n',
        stderr: '',
        exitCode: 0,
        executionTimeMs: 42,
        memoryKb: 16384,
        outputTruncated: false,
        timedOut: false,
        memoryExceeded: false,
        message: 'Execution completed.',
      })
      .mockRejectedValueOnce(
        new ApiClientError({
          status: 503,
          errorCode: 'CODE_EXECUTION_TRANSIENT_PROVIDER_ERROR',
          message: 'Code execution provider is temporarily unavailable.',
        }),
      );

    renderStudentRoute('/student/offerings/off-cs301');

    const codingTab = await screen.findByRole('tab', { name: /Coding Assessment/i });
    fireEvent.click(codingTab);

    const stdinBox = await screen.findByLabelText(/Custom Input \(stdin\)/i);
    fireEvent.change(stdinBox, { target: { value: '5 10\n' } });

    const runBtn = screen.getByRole('button', { name: /Run Code/i });
    fireEvent.click(runBtn);

    expect(await screen.findByText(/Console Output \(Java 25\)/i)).toBeInTheDocument();
    expect(screen.getByText(/Sum=15/)).toBeInTheDocument();
    expect(screen.getByText(/42 ms/i)).toBeInTheDocument();
    expect(mockedStudentService.runCodingPreview).toHaveBeenCalledWith(
      'off-cs301',
      'code-1',
      expect.objectContaining({
        fileName: 'Main.java',
        stdin: '5 10\n',
      }),
    );

    // Provider outage shows safe error message without claiming compilation error
    fireEvent.click(runBtn);
    expect(await screen.findByText(/Execution unavailable/i)).toBeInTheDocument();
  });

  it('renders Markdown fenced code blocks and inline code visibly in both light and dark themes', () => {
    const lessonMarkdown = [
      '## Java Loop Example',
      '',
      'Use `int sum = 0;` before the loop:',
      '',
      '```java',
      'public class Demo {',
      '  public static void main(String[] args) {',
      '    System.out.println("Hello LearnForge");',
      '  }',
      '}',
      '```',
    ].join('\n');

    document.documentElement.setAttribute('data-theme', 'dark');
    const { rerender } = render(<SafeMarkdown content={lessonMarkdown} />);

    const codeEl = screen.getByText(/System\.out\.println\("Hello LearnForge"\);/);
    expect(codeEl).toBeInTheDocument();
    expect(codeEl.className).toContain('text-[#f5f5f4]');
    expect(screen.getByText('int sum = 0;')).toBeInTheDocument();
    expect(screen.getByText('Code')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Copy/i })).toBeInTheDocument();

    document.documentElement.setAttribute('data-theme', 'light');
    rerender(<SafeMarkdown content={lessonMarkdown} />);
    expect(screen.getByText(/System\.out\.println\("Hello LearnForge"\);/)).toBeInTheDocument();
    document.documentElement.removeAttribute('data-theme');
  });
});
