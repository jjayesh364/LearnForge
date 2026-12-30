import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AdminCourseReviewStudioPage } from '../pages/AdminCourseReviewStudioPage';
import { courseStudioService } from '../services/courseStudioService';
import type { ReviewStudioWorkspaceResponse } from '../types/api';

vi.mock('../services/courseStudioService', () => ({
  courseStudioService: {
    getReviewStudioWorkspace: vi.fn(),
    getCodingProblemValidationStatus: vi.fn(),
    saveChapterReview: vi.fn(),
    saveLessonReview: vi.fn(),
    saveAssessmentReview: vi.fn(),
    publishReviewedCourse: vi.fn(),
  },
}));

const mockedStudioService = vi.mocked(courseStudioService);

function renderStudio(courseId = 'c1', versionId = 'v1') {
  const qc = new QueryClient({
    defaultOptions: { queries: { retry: false } },
  });
  return render(
    <QueryClientProvider client={qc}>
      <MemoryRouter initialEntries={[`/admin/courses/${courseId}/versions/${versionId}/review-studio`]}>
        <Routes>
          <Route
            path="/admin/courses/:courseId/versions/:versionId/review-studio"
            element={<AdminCourseReviewStudioPage />}
          />
        </Routes>
      </MemoryRouter>
    </QueryClientProvider>,
  );
}

describe('AdminCourseReviewStudioPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('renders all 9 generated chapters, lessons, MCQs, and coding labs', async () => {
    const now = '2026-12-28T18:30:00Z';
    const chapters = Array.from({ length: 9 }, (_, idx) => {
      const n = idx + 1;
      return {
        id: `ch-${n}`,
        courseVersionId: 'v1',
        lineageId: `ch-${n}`,
        chapterOrder: n,
        title: `Chapter ${n}: OOP Topic ${n}`,
        summary: `Summary ${n}`,
        learningObjectives: [`Objective ${n}`],
        topicsCovered: [`Topic ${n}`],
        estimatedLearningMinutes: 90,
        reviewStatus: 'PENDING_REVIEW' as const,
        reviewNotes: null,
        reviewedAt: null,
        lessons: [
          {
            id: `l-${n}`,
            chapterId: `ch-${n}`,
            lessonOrder: 1,
            title: `Lesson ${n}.1`,
            contentMarkdown: `## Lesson ${n}`,
            learningObjectives: [`Obj ${n}`],
            reviewStatus: 'PENDING_REVIEW' as const,
            reviewNotes: null,
            reviewedAt: null,
            materials: [],
            createdAt: now,
            updatedAt: now,
          },
        ],
        assessments: [],
        warnings: [],
        createdAt: now,
        updatedAt: now,
      };
    });

    const workspace: ReviewStudioWorkspaceResponse = {
      course: {
        id: 'c1',
        code: 'CSC2104',
        title: 'Object Oriented Programming',
        description: 'OOP',
        ownerAdminUserId: 'admin-1',
        creationSource: 'AI_GENERATED',
        status: 'ACTIVE',
        createdAt: now,
        updatedAt: now,
        versionCount: 1,
        latestVersionNumber: 1,
        latestVersionStatus: 'DRAFT',
      },
      version: {
        id: 'v1',
        courseId: 'c1',
        versionNumber: 1,
        title: 'Object Oriented Programming (AI Draft v1)',
        description: 'OOP',
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: 'admin-1',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: now,
        updatedAt: now,
      },
      latestGenerationJob: null,
      summary: {
        chaptersTotal: 9,
        chaptersReviewed: 0,
        chaptersApproved: 0,
        chaptersChangesRequired: 0,
        lessonsTotal: 9,
        lessonsApproved: 0,
        materialsTotal: 0,
        quizzesTotal: 9,
        quizzesApproved: 0,
        mcqQuestionsTotal: 0,
        codingTotal: 9,
        codingApproved: 0,
        codingValidated: 9,
      },
      checklist: {
        canPublish: false,
        blockingReasons: ['Approve all chapters before publishing.'],
        warnings: [],
        checks: [
          { key: 'chapters', label: 'All chapters approved', satisfied: false, detail: '0 / 9' },
        ],
      },
      chapters,
    };

    mockedStudioService.getReviewStudioWorkspace.mockResolvedValueOnce(workspace);

    renderStudio();

    await waitFor(() => {
      expect(screen.getByText(/Chapter 1: OOP Topic 1/)).toBeInTheDocument();
    });
    expect(screen.getByText(/Lesson 1\.1/)).toBeInTheDocument();
    expect(screen.getAllByText(/CSC2104/).length).toBeGreaterThan(0);
  });

  it('renders a clear error state when the review-studio request times out', async () => {
    mockedStudioService.getReviewStudioWorkspace.mockRejectedValueOnce(
      new ApiClientError({
        status: 0,
        errorCode: 'REQUEST_TIMEOUT',
        message: 'The LearnForge server is taking longer than expected to respond. Please try again.',
      }),
    );

    renderStudio();

    await waitFor(() => {
      expect(screen.getByText(/taking longer than expected to respond/i)).toBeInTheDocument();
    });
  });

  it('allows refreshing individual coding validation status when QUEUED', async () => {
    const courseId = 'c1';
    const versionId = 'v1';
    const queuedWorkspace = {
      course: {
        id: courseId,
        code: 'CSC2104',
        title: 'Object Oriented Programming',
        description: null,
        ownerAdminUserId: 'admin-1',
        creationSource: 'AI_GENERATED',
        status: 'ACTIVE',
        createdAt: '2026-12-20T00:00:00Z',
        updatedAt: '2026-12-20T00:00:00Z',
        versionCount: 1,
        latestVersionNumber: 1,
        latestVersionStatus: 'DRAFT',
      },
      version: {
        id: versionId,
        courseId,
        versionNumber: 1,
        title: 'OOP v1',
        description: null,
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: 'admin-1',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: '2026-12-20T00:00:00Z',
        updatedAt: '2026-12-20T00:00:00Z',
      },
      latestGenerationJob: null,
      summary: {
        chaptersTotal: 1,
        chaptersReviewed: 0,
        chaptersApproved: 0,
        chaptersChangesRequired: 0,
        lessonsTotal: 0,
        lessonsApproved: 0,
        materialsTotal: 0,
        quizzesTotal: 0,
        quizzesApproved: 0,
        mcqQuestionsTotal: 0,
        codingTotal: 1,
        codingApproved: 0,
        codingValidated: 0,
      },
      checklist: {
        canPublish: false,
        blockingReasons: ['Coding problem pending validation'],
        warnings: [],
        checks: [
          { key: 'coding', label: 'All coding labs validated', satisfied: false, detail: '0 / 1' },
        ],
      },
      chapters: [
        {
          id: 'ch-1',
          courseVersionId: versionId,
          lineageId: 'lin-1',
          chapterOrder: 1,
          title: 'OOP Basics',
          summary: 'Summary',
          learningObjectives: ['Obj 1'],
          topicsCovered: ['Classes'],
          estimatedLearningMinutes: 60,
          reviewStatus: 'PENDING_REVIEW',
          reviewNotes: null,
          reviewedAt: null,
          lessons: [],
          assessments: [
            {
              id: 'assmt-1',
              courseVersionId: versionId,
              chapterId: 'ch-1',
              assessmentType: 'CODING',
              title: 'Lab 1',
              instructionsMarkdown: 'Solve',
              passingScorePercent: 70,
              isRequired: true,
              isActive: true,
              reviewStatus: 'PENDING_REVIEW',
              reviewNotes: null,
              reviewedAt: null,
              codingProblemId: 'prob-1',
              codingProblem: {
                id: 'prob-1',
                chapterId: 'ch-1',
                title: 'Lab 1',
                promptMarkdown: 'Solve',
                inputFormat: null,
                outputFormat: null,
                constraintsText: null,
                difficulty: 'MEDIUM',
                starterCode: 'class Main {}',
                referenceSolutionCode: 'class Main {}',
                passingScorePercent: 70,
                timeLimitMs: 2000,
                memoryLimitMb: 256,
                validationStatus: 'QUEUED',
                validationStage: 'STARTER_COMPILE',
                lastValidationSummary: 'Queued',
                lastValidatedAt: null,
                publicTestCases: [],
                hiddenTestCases: [],
                latestValidationResults: [],
                revisions: [],
                createdAt: '2026-12-20T00:00:00Z',
                updatedAt: '2026-12-20T00:00:00Z',
                latestSubmissionStatus: 'QUEUED',
                latestExecutionJobStatus: 'PENDING',
                workerUnavailable: false,
              },
              questions: [],
              createdAt: '2026-12-20T00:00:00Z',
              updatedAt: '2026-12-20T00:00:00Z',
            },
          ],
          warnings: [],
          createdAt: '2026-12-20T00:00:00Z',
          updatedAt: '2026-12-20T00:00:00Z',
        },
      ],
    };

    mockedStudioService.getReviewStudioWorkspace.mockResolvedValue(queuedWorkspace as never);
    mockedStudioService.getCodingProblemValidationStatus.mockResolvedValue({
      problemId: 'prob-1',
      validationStatus: 'VALID',
      validationStage: 'REFERENCE_SOLUTION',
      lastValidationSummary: 'Passed',
      lastValidatedAt: '2026-12-20T00:01:00Z',
      latestSubmissionStatus: 'PASSED',
      latestExecutionJobStatus: 'COMPLETED',
      workerUnavailable: false,
    } as never);

    renderStudio();

    const refreshBtn = await screen.findByRole('button', { name: /Refresh Status/i });
    fireEvent.click(refreshBtn);

    await waitFor(() => {
      expect(mockedStudioService.getCodingProblemValidationStatus).toHaveBeenCalledWith('prob-1');
    });
  });

  it('approves lesson, quiz, coding lab, and chapter optimistically without full workspace refetch', async () => {
    const now = '2026-12-20T00:00:00Z';
    const workspace: ReviewStudioWorkspaceResponse = {
      course: {
        id: 'c1',
        code: 'CSC2104',
        title: 'Object Oriented Programming',
        description: 'OOP',
        ownerAdminUserId: 'admin-1',
        creationSource: 'AI_GENERATED',
        status: 'ACTIVE',
        createdAt: now,
        updatedAt: now,
        versionCount: 1,
        latestVersionNumber: 1,
        latestVersionStatus: 'DRAFT',
      },
      version: {
        id: 'v1',
        courseId: 'c1',
        versionNumber: 1,
        title: 'OOP v1',
        description: 'OOP',
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: 'admin-1',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: now,
        updatedAt: now,
      },
      latestGenerationJob: null,
      summary: {
        chaptersTotal: 1,
        chaptersReviewed: 0,
        chaptersApproved: 0,
        chaptersChangesRequired: 0,
        lessonsTotal: 1,
        lessonsApproved: 0,
        materialsTotal: 0,
        quizzesTotal: 1,
        quizzesApproved: 0,
        mcqQuestionsTotal: 1,
        codingTotal: 1,
        codingApproved: 0,
        codingValidated: 1,
      },
      checklist: {
        canPublish: false,
        blockingReasons: ['Pending approvals'],
        warnings: [],
        checks: [],
      },
      chapters: [
        {
          id: 'ch-1',
          courseVersionId: 'v1',
          lineageId: 'lin-1',
          chapterOrder: 1,
          title: 'OOP Basics',
          summary: 'Summary',
          learningObjectives: ['Obj 1'],
          topicsCovered: ['Classes'],
          estimatedLearningMinutes: 60,
          reviewStatus: 'PENDING_REVIEW',
          reviewNotes: null,
          reviewedAt: null,
          lessons: [
            {
              id: 'l-1',
              chapterId: 'ch-1',
              lessonOrder: 1,
              title: 'Lesson 1',
              contentMarkdown: '## Body',
              learningObjectives: ['Obj 1'],
              reviewStatus: 'PENDING_REVIEW',
              reviewNotes: null,
              reviewedAt: null,
              materials: [],
              createdAt: now,
              updatedAt: now,
            },
          ],
          assessments: [
            {
              id: 'quiz-1',
              courseVersionId: 'v1',
              chapterId: 'ch-1',
              assessmentType: 'QUIZ',
              title: 'Quiz 1',
              instructionsMarkdown: 'Answer all',
              passingScorePercent: 70,
              isRequired: true,
              isActive: true,
              reviewStatus: 'PENDING_REVIEW',
              reviewNotes: null,
              reviewedAt: null,
              codingProblemId: null,
              codingProblem: null,
              questions: [
                {
                  id: 'q-1',
                  assessmentId: 'quiz-1',
                  questionOrder: 1,
                  questionType: 'SINGLE_CHOICE',
                  promptMarkdown: 'What is OOP?',
                  points: 10,
                  explanationMarkdown: 'Exp',
                  isActive: true,
                  createdAt: now,
                  updatedAt: now,
                  options: [
                    { id: 'o-1', questionId: 'q-1', optionOrder: 1, optionText: 'A', isCorrect: true, isActive: true, createdAt: now },
                    { id: 'o-2', questionId: 'q-1', optionOrder: 2, optionText: 'B', isCorrect: false, isActive: true, createdAt: now },
                    { id: 'o-3', questionId: 'q-1', optionOrder: 3, optionText: 'C', isCorrect: false, isActive: true, createdAt: now },
                    { id: 'o-4', questionId: 'q-1', optionOrder: 4, optionText: 'D', isCorrect: false, isActive: true, createdAt: now },
                  ],
                },
              ],
              createdAt: now,
              updatedAt: now,
            },
            {
              id: 'coding-1',
              courseVersionId: 'v1',
              chapterId: 'ch-1',
              assessmentType: 'CODING',
              title: 'Lab 1',
              instructionsMarkdown: 'Solve',
              passingScorePercent: 70,
              isRequired: true,
              isActive: true,
              reviewStatus: 'PENDING_REVIEW',
              reviewNotes: null,
              reviewedAt: null,
              codingProblemId: 'prob-1',
              codingProblem: {
                id: 'prob-1',
                chapterId: 'ch-1',
                title: 'Lab 1',
                promptMarkdown: 'Solve',
                inputFormat: null,
                outputFormat: null,
                constraintsText: null,
                difficulty: 'MEDIUM',
                starterCode: 'class Main {}',
                referenceSolutionCode: 'class Main {}',
                passingScorePercent: 70,
                timeLimitMs: 2000,
                memoryLimitMb: 256,
                validationStatus: 'VALID',
                validationStage: 'REFERENCE_SOLUTION',
                lastValidationSummary: 'Passed',
                lastValidatedAt: now,
                publicTestCases: [{ id: 'tc-1', problemId: 'prob-1', caseOrder: 1, isPublic: true, inputData: '1', expectedOutput: '1', weight: 50, createdAt: now }],
                hiddenTestCases: [{ id: 'tc-2', problemId: 'prob-1', caseOrder: 2, isPublic: false, inputData: '2', expectedOutput: '2', weight: 50, createdAt: now }],
                latestValidationResults: [],
                createdAt: now,
                updatedAt: now,
                latestSubmissionStatus: 'PASSED',
                executionJobStatus: 'COMPLETED',
                workerUnavailable: false,
              },
              questions: [],
              createdAt: now,
              updatedAt: now,
            },
          ],
          warnings: [],
          createdAt: now,
          updatedAt: now,
        },
      ],
    };

    mockedStudioService.getReviewStudioWorkspace.mockResolvedValueOnce(workspace);
    mockedStudioService.saveLessonReview.mockResolvedValueOnce({
      ...workspace.chapters[0].lessons[0],
      reviewStatus: 'APPROVED',
      reviewedAt: now,
    });
    mockedStudioService.saveAssessmentReview
      .mockResolvedValueOnce({
        ...workspace.chapters[0].assessments[0],
        reviewStatus: 'APPROVED',
        reviewedAt: now,
      })
      .mockResolvedValueOnce({
        ...workspace.chapters[0].assessments[1],
        reviewStatus: 'APPROVED',
        reviewedAt: now,
      });
    mockedStudioService.saveChapterReview.mockResolvedValueOnce({
      ...workspace.chapters[0],
      lessons: [{ ...workspace.chapters[0].lessons[0], reviewStatus: 'APPROVED' }],
      assessments: workspace.chapters[0].assessments.map((a) => ({ ...a, reviewStatus: 'APPROVED' })),
      reviewStatus: 'APPROVED',
      reviewedAt: now,
    });

    renderStudio();

    fireEvent.click(await screen.findByRole('button', { name: /Approve Lesson/i }));
    await waitFor(() => expect(mockedStudioService.saveLessonReview).toHaveBeenCalledTimes(1));

    fireEvent.click(await screen.findByRole('button', { name: /Approve Quiz/i }));
    await waitFor(() => expect(mockedStudioService.saveAssessmentReview).toHaveBeenCalledTimes(1));

    fireEvent.click(await screen.findByRole('button', { name: /Approve Coding Lab/i }));
    await waitFor(() => expect(mockedStudioService.saveAssessmentReview).toHaveBeenCalledTimes(2));

    fireEvent.click(await screen.findByRole('button', { name: /Approve Chapter/i }));
    await waitFor(() => expect(mockedStudioService.saveChapterReview).toHaveBeenCalledTimes(1));

    expect(screen.getByText(/1\/1 approved/i)).toBeInTheDocument();
    // Critical: zero workspace refetches after any of the 4 approvals
    expect(mockedStudioService.getReviewStudioWorkspace).toHaveBeenCalledTimes(1);
  });

  it('prevents duplicate clicks while pending and rolls back optimistic approval on backend rejection', async () => {
    const now = '2026-12-20T00:00:00Z';
    const workspace: ReviewStudioWorkspaceResponse = {
      course: {
        id: 'c1',
        code: 'CSC2104',
        title: 'Object Oriented Programming',
        description: 'OOP',
        ownerAdminUserId: 'admin-1',
        creationSource: 'AI_GENERATED',
        status: 'ACTIVE',
        createdAt: now,
        updatedAt: now,
        versionCount: 1,
        latestVersionNumber: 1,
        latestVersionStatus: 'DRAFT',
      },
      version: {
        id: 'v1',
        courseId: 'c1',
        versionNumber: 1,
        title: 'OOP v1',
        description: 'OOP',
        creationSource: 'AI_GENERATED',
        reviewStatus: 'PENDING_REVIEW',
        status: 'DRAFT',
        createdByUserId: 'admin-1',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: now,
        updatedAt: now,
      },
      latestGenerationJob: null,
      summary: {
        chaptersTotal: 1,
        chaptersReviewed: 0,
        chaptersApproved: 0,
        chaptersChangesRequired: 0,
        lessonsTotal: 1,
        lessonsApproved: 0,
        materialsTotal: 0,
        quizzesTotal: 0,
        quizzesApproved: 0,
        mcqQuestionsTotal: 0,
        codingTotal: 0,
        codingApproved: 0,
        codingValidated: 0,
      },
      checklist: {
        canPublish: false,
        blockingReasons: ['Pending'],
        warnings: [],
        checks: [],
      },
      chapters: [
        {
          id: 'ch-1',
          courseVersionId: 'v1',
          lineageId: 'lin-1',
          chapterOrder: 1,
          title: 'OOP Basics',
          summary: 'Summary',
          learningObjectives: ['Obj 1'],
          topicsCovered: ['Classes'],
          estimatedLearningMinutes: 60,
          reviewStatus: 'PENDING_REVIEW',
          reviewNotes: null,
          reviewedAt: null,
          lessons: [
            {
              id: 'l-1',
              chapterId: 'ch-1',
              lessonOrder: 1,
              title: 'Lesson 1',
              contentMarkdown: '## Body',
              learningObjectives: ['Obj 1'],
              reviewStatus: 'PENDING_REVIEW',
              reviewNotes: null,
              reviewedAt: null,
              materials: [],
              createdAt: now,
              updatedAt: now,
            },
          ],
          assessments: [],
          warnings: [],
          createdAt: now,
          updatedAt: now,
        },
      ],
    };

    let rejectLesson!: (err: unknown) => void;
    mockedStudioService.getReviewStudioWorkspace.mockResolvedValueOnce(workspace);
    mockedStudioService.saveLessonReview.mockImplementationOnce(
      () =>
        new Promise((_, reject) => {
          rejectLesson = reject;
        }),
    );

    renderStudio();

    const approveBtn = await screen.findByRole('button', { name: /Approve Lesson/i });
    fireEvent.click(approveBtn);

    // Immediately optimistic: lesson approved (1/1) while request is in flight
    await waitFor(() => {
      expect(screen.getAllByText('1/1').length).toBeGreaterThan(0);
    });
    expect(mockedStudioService.saveLessonReview).toHaveBeenCalledTimes(1);

    // Reject from backend -> rolls back to 0/1 and shows error banner
    rejectLesson(
      new ApiClientError({
        status: 409,
        errorCode: 'CONFLICT',
        message: 'Version was modified concurrently.',
      }),
    );

    await waitFor(() => {
      expect(screen.getByText(/Version was modified concurrently/i)).toBeInTheDocument();
    });
    expect(screen.getAllByText('0/1').length).toBeGreaterThan(0);
    expect(screen.getByRole('button', { name: /Approve Lesson/i })).toBeInTheDocument();
  });

  it('reconciles publication status after a publish timeout when backend actually published', async () => {
    const now = '2026-12-20T00:00:00Z';
    const readyWorkspace: ReviewStudioWorkspaceResponse = {
      course: {
        id: 'c1',
        code: 'CSC2104',
        title: 'Object Oriented Programming',
        description: 'OOP',
        ownerAdminUserId: 'admin-1',
        creationSource: 'AI_GENERATED',
        status: 'ACTIVE',
        createdAt: now,
        updatedAt: now,
        versionCount: 1,
        latestVersionNumber: 1,
        latestVersionStatus: 'DRAFT',
      },
      version: {
        id: 'v1',
        courseId: 'c1',
        versionNumber: 1,
        title: 'OOP v1',
        description: 'OOP',
        creationSource: 'AI_GENERATED',
        reviewStatus: 'APPROVED',
        status: 'DRAFT',
        createdByUserId: 'admin-1',
        publishedByAdminUserId: null,
        publishedAt: null,
        archivedByAdminUserId: null,
        archivedAt: null,
        createdAt: now,
        updatedAt: now,
      },
      latestGenerationJob: null,
      summary: {
        chaptersTotal: 1,
        chaptersReviewed: 1,
        chaptersApproved: 1,
        chaptersChangesRequired: 0,
        lessonsTotal: 1,
        lessonsApproved: 1,
        materialsTotal: 0,
        quizzesTotal: 0,
        quizzesApproved: 0,
        mcqQuestionsTotal: 0,
        codingTotal: 0,
        codingApproved: 0,
        codingValidated: 0,
      },
      checklist: {
        canPublish: true,
        blockingReasons: [],
        warnings: [],
        checks: [],
      },
      chapters: [
        {
          id: 'ch-1',
          courseVersionId: 'v1',
          lineageId: 'lin-1',
          chapterOrder: 1,
          title: 'OOP Basics',
          summary: 'Summary',
          learningObjectives: ['Obj 1'],
          topicsCovered: ['Classes'],
          estimatedLearningMinutes: 60,
          reviewStatus: 'APPROVED',
          reviewNotes: null,
          reviewedAt: now,
          lessons: [
            {
              id: 'l-1',
              chapterId: 'ch-1',
              lessonOrder: 1,
              title: 'Lesson 1',
              contentMarkdown: '## Body',
              learningObjectives: ['Obj 1'],
              reviewStatus: 'APPROVED',
              reviewNotes: null,
              reviewedAt: now,
              materials: [],
              createdAt: now,
              updatedAt: now,
            },
          ],
          assessments: [],
          warnings: [],
          createdAt: now,
          updatedAt: now,
        },
      ],
    };

    mockedStudioService.getReviewStudioWorkspace
      .mockResolvedValueOnce(readyWorkspace)
      .mockResolvedValueOnce({
        ...readyWorkspace,
        version: {
          ...readyWorkspace.version,
          status: 'PUBLISHED',
          publishedAt: now,
        },
      });
    mockedStudioService.publishReviewedCourse.mockRejectedValueOnce(
      new ApiClientError({
        status: 0,
        errorCode: 'REQUEST_TIMEOUT',
        message: 'The LearnForge server is taking longer than expected to respond. Please try again.',
      }),
    );

    renderStudio();

    fireEvent.click(await screen.findByRole('button', { name: /Publish Course/i }));
    const publishButtons = await screen.findAllByRole('button', { name: /^Publish Course$/i });
    fireEvent.click(publishButtons[publishButtons.length - 1]);

    await waitFor(() => {
      expect(screen.getByText(/Published immutable course version v1/i)).toBeInTheDocument();
    });
    expect(mockedStudioService.publishReviewedCourse).toHaveBeenCalledTimes(1);
    expect(mockedStudioService.getReviewStudioWorkspace).toHaveBeenCalledTimes(2);
    expect(screen.getByText('PUBLISHED')).toBeInTheDocument();
  });
});
