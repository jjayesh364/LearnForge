import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AuthProvider } from '../context/AuthContext';
import { AppLayout } from '../layouts/AppLayout';
import { AdminCourseGenerationWizardPage } from '../pages/AdminCourseGenerationWizardPage';
import { AdminCourseReviewStudioPage } from '../pages/AdminCourseReviewStudioPage';
import { authService } from '../services/authService';
import { courseStudioService } from '../services/courseStudioService';
import type {
  CourseSummaryResponse,
  ReviewStudioWorkspaceResponse,
  UserResponse,
} from '../types/api';

vi.mock('../services/authService', () => ({
  authService: {
    getCurrentUser: vi.fn(),
    login: vi.fn(),
    logout: vi.fn(),
    activateAccount: vi.fn(),
    changePassword: vi.fn(),
    refreshCsrfToken: vi.fn(),
  },
}));

vi.mock('../services/courseStudioService', () => ({
  courseStudioService: {
    getCourse: vi.fn(),
    startCourseGeneration: vi.fn(),
    getAiJobStatus: vi.fn(),
    retryAiCourseJob: vi.fn(),
    getReviewStudioWorkspace: vi.fn(),
    saveChapterReview: vi.fn(),
    saveLessonReview: vi.fn(),
    addReviewMaterial: vi.fn(),
    updateReviewMaterial: vi.fn(),
    deleteMaterial: vi.fn(),
    saveAssessmentReview: vi.fn(),
    saveFullMcqQuestion: vi.fn(),
    createFullMcqQuestion: vi.fn(),
    deleteQuestion: vi.fn(),
    saveFullCodingProblem: vi.fn(),
    validateCodingProblemWithWorker: vi.fn(),
    generateCodingRepairProposal: vi.fn(),
    createManualCodingRepairProposal: vi.fn(),
    acceptCodingRepairProposal: vi.fn(),
    rejectCodingRepairProposal: vi.fn(),
    listCodingRepairRevisions: vi.fn(),
    restoreCodingRepairRevision: vi.fn(),
    regenerateChapter: vi.fn(),
    publishReviewedCourse: vi.fn(),
  },
}));

const mockedAuthService = vi.mocked(authService);
const mockedStudio = vi.mocked(courseStudioService);

const COURSE_ID = '22222222-2222-2222-2222-222222222222';
const VERSION_ID = '55555555-5555-5555-5555-555555555555';

const adminUser: UserResponse = {
  id: '11111111-1111-1111-1111-111111111111',
  name: 'Registrar Admin',
  email: 'admin@university.edu',
  role: 'ADMIN',
  status: 'ACTIVE',
  mustChangePassword: false,
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

const sampleCourse: CourseSummaryResponse = {
  id: COURSE_ID,
  code: 'CS-301',
  title: 'Data Structures & Algorithms',
  description: 'Core algorithms in Java 21',
  ownerAdminUserId: adminUser.id,
  status: 'ACTIVE',
  creationSource: 'AI_GENERATED',
  versionCount: 1,
  latestVersionNumber: 1,
  latestVersionStatus: 'DRAFT',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
};

function makeWorkspace(overrides?: Partial<ReviewStudioWorkspaceResponse>): ReviewStudioWorkspaceResponse {
  return {
    course: sampleCourse,
    version: {
      id: VERSION_ID,
      courseId: COURSE_ID,
      versionNumber: 1,
      title: 'CS-301 AI Curriculum',
      description: 'Generated from university syllabus',
      creationSource: 'AI_GENERATED',
      reviewStatus: 'PENDING_REVIEW',
      status: 'DRAFT',
      createdByUserId: adminUser.id,
      publishedByAdminUserId: null,
      publishedAt: null,
      archivedByAdminUserId: null,
      archivedAt: null,
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:00:00Z',
    },
    latestGenerationJob: null,
    summary: {
      chaptersTotal: 2,
      chaptersReviewed: 0,
      chaptersApproved: 0,
      chaptersChangesRequired: 0,
      lessonsTotal: 2,
      lessonsApproved: 0,
      materialsTotal: 1,
      quizzesTotal: 1,
      quizzesApproved: 0,
      mcqQuestionsTotal: 1,
      codingTotal: 1,
      codingApproved: 0,
      codingValidated: 0,
    },
    checklist: {
      canPublish: false,
      blockingReasons: ['Approve all 2 chapters', 'Validate coding lab with Java 21 Worker'],
      warnings: ['Verify official Java 21 documentation reference link'],
      checks: [
        {
          key: 'chapters',
          label: 'Chapters Approved',
          satisfied: false,
          detail: '0/2 chapters approved',
        },
        {
          key: 'coding_validation',
          label: 'Worker Validation',
          satisfied: false,
          detail: '0/1 coding assessments passed in worker',
        },
      ],
    },
    chapters: [
      {
        id: 'ch-1',
        courseVersionId: VERSION_ID,
        lineageId: 'lin-1',
        chapterOrder: 1,
        title: 'Asymptotic Analysis & Arrays',
        summary: 'Time complexity fundamentals and dynamic arrays.',
        learningObjectives: ['Analyze O(n log n) bounds'],
        topicsCovered: ['Big-O', 'Arrays'],
        estimatedLearningMinutes: 90,
        reviewStatus: 'PENDING_REVIEW',
        reviewNotes: null,
        reviewedAt: null,
        warnings: ['Verify external documentation reference link'],
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
        lessons: [
          {
            id: 'lesson-1',
            chapterId: 'ch-1',
            lessonOrder: 1,
            title: 'Growth Rates and Recurrences',
            contentMarkdown: 'Study Big-O, Theta, and Omega notation.',
            learningObjectives: ['Compare growth bounds'],
            reviewStatus: 'PENDING_REVIEW',
            reviewNotes: null,
            reviewedAt: null,
            createdAt: '2026-01-01T00:00:00Z',
            updatedAt: '2026-01-01T00:00:00Z',
            materials: [
              {
                id: 'mat-1',
                lessonId: 'lesson-1',
                materialOrder: 1,
                materialType: 'DOCUMENT',
                title: 'Unit 1 Lecture Slides',
                contentUrl: null,
                contentText: 'Key recurrence intuition from slides 1-8.',
                sourceFilename: 'cs301-unit1.pptx',
                sourceReference: 'Slides 1-8',
                verificationStatus: 'VERIFIED',
                createdAt: '2026-01-01T00:00:00Z',
                updatedAt: '2026-01-01T00:00:00Z',
              },
            ],
          },
        ],
        assessments: [
          {
            id: 'quiz-1',
            courseVersionId: VERSION_ID,
            chapterId: 'ch-1',
            assessmentType: 'QUIZ',
            title: 'Chapter 1 Concept Quiz',
            instructionsMarkdown: 'Select the best answer for each question.',
            passingScorePercent: 70,
            isRequired: true,
            isActive: true,
            reviewStatus: 'PENDING_REVIEW',
            reviewNotes: null,
            reviewedAt: null,
            codingProblemId: null,
            createdAt: '2026-01-01T00:00:00Z',
            updatedAt: '2026-01-01T00:00:00Z',
            questions: [
              {
                id: 'q-1',
                assessmentId: 'quiz-1',
                questionOrder: 1,
                questionType: 'SINGLE_CHOICE',
                promptMarkdown: 'What is the worst-case search complexity in an unsorted array?',
                explanationMarkdown: 'Linear scan checks up to n elements.',
                points: 10,
                isActive: true,
                createdAt: '2026-01-01T00:00:00Z',
                updatedAt: '2026-01-01T00:00:00Z',
                options: [
                  { id: 'opt-1', questionId: 'q-1', optionOrder: 1, optionText: 'O(1)', isCorrect: false, isActive: true, createdAt: '2026-01-01T00:00:00Z' },
                  { id: 'opt-2', questionId: 'q-1', optionOrder: 2, optionText: 'O(log n)', isCorrect: false, isActive: true, createdAt: '2026-01-01T00:00:00Z' },
                  { id: 'opt-3', questionId: 'q-1', optionOrder: 3, optionText: 'O(n)', isCorrect: true, isActive: true, createdAt: '2026-01-01T00:00:00Z' },
                  { id: 'opt-4', questionId: 'q-1', optionOrder: 4, optionText: 'O(n^2)', isCorrect: false, isActive: true, createdAt: '2026-01-01T00:00:00Z' },
                ],
              },
            ],
            codingProblem: null,
          },
          {
            id: 'coding-ass-1',
            courseVersionId: VERSION_ID,
            chapterId: 'ch-1',
            assessmentType: 'CODING',
            title: 'Running Sum Coding Lab',
            instructionsMarkdown: 'Compute prefix sums cleanly.',
            passingScorePercent: 70,
            isRequired: true,
            isActive: true,
            reviewStatus: 'PENDING_REVIEW',
            reviewNotes: null,
            reviewedAt: null,
            codingProblemId: 'cp-1',
            createdAt: '2026-01-01T00:00:00Z',
            updatedAt: '2026-01-01T00:00:00Z',
            questions: [],
            codingProblem: {
              id: 'cp-1',
              chapterId: 'ch-1',
              title: 'Prefix Sum Array',
              promptMarkdown: 'Read N integers and print prefix sums.',
              inputFormat: 'N followed by N integers',
              outputFormat: 'Space-separated integers',
              constraintsText: '1 <= N <= 1000',
              difficulty: 'MEDIUM',
              starterCode: 'public class Main { public static void main(String[] args) {} }',
              referenceSolutionCode: 'import java.util.*; public class Main { public static void main(String[] args) { System.out.println("1 3"); } }',
              passingScorePercent: 70,
              timeLimitMs: 2000,
              memoryLimitMb: 256,
              validationStatus: 'UNVALIDATED',
              validationStage: null,
              lastValidatedAt: null,
              lastValidationSummary: null,
              latestValidationResults: [],
              createdAt: '2026-01-01T00:00:00Z',
              updatedAt: '2026-01-01T00:00:00Z',
              publicTestCases: [
                { id: 'tc-pub-1', problemId: 'cp-1', caseOrder: 1, isPublic: true, inputData: '2\n1 2\n', expectedOutput: '1 3\n', weight: 1, createdAt: '2026-01-01T00:00:00Z' },
              ],
              hiddenTestCases: [
                { id: 'tc-hid-1', problemId: 'cp-1', caseOrder: 2, isPublic: false, inputData: '3\n5 -2 4\n', expectedOutput: '5 3 7\n', weight: 2, createdAt: '2026-01-01T00:00:00Z' },
              ],
            },
          },
        ],
      },
      {
        id: 'ch-2',
        courseVersionId: VERSION_ID,
        lineageId: 'lin-2',
        chapterOrder: 2,
        title: 'Balanced Trees & Heaps',
        summary: 'AVL rotations and binary heap priority queues.',
        learningObjectives: ['Implement heapify'],
        topicsCovered: ['AVL', 'Binary Heap'],
        estimatedLearningMinutes: 120,
        reviewStatus: 'APPROVED',
        reviewNotes: 'Looks strong.',
        reviewedAt: '2026-01-01T00:00:00Z',
        warnings: [],
        createdAt: '2026-01-01T00:00:00Z',
        updatedAt: '2026-01-01T00:00:00Z',
        lessons: [
          {
            id: 'lesson-2',
            chapterId: 'ch-2',
            lessonOrder: 1,
            title: 'AVL Tree Balance',
            contentMarkdown: 'Height invariant explanation.',
            learningObjectives: ['Balance AVL subtrees'],
            reviewStatus: 'APPROVED',
            reviewNotes: 'Verified',
            reviewedAt: '2026-01-01T00:00:00Z',
            createdAt: '2026-01-01T00:00:00Z',
            updatedAt: '2026-01-01T00:00:00Z',
            materials: [],
          },
        ],
        assessments: [],
      },
    ],
    ...overrides,
  };
}

function renderWizard(initialPath: string) {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } } });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={[initialPath]}>
          <Routes>
            <Route element={<AppLayout />}>
              <Route path="/admin/courses/:courseId/generate" element={<AdminCourseGenerationWizardPage />} />
              <Route
                path="/admin/courses/:courseId/versions/:versionId/review"
                element={<AdminCourseReviewStudioPage />}
              />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

describe('Stage 3.4E AI-First Course Generation Wizard and Review Studio', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    mockedAuthService.getCurrentUser.mockResolvedValue(adminUser);
    mockedStudio.getCourse.mockResolvedValue(sampleCourse);
  });

  it('walks through the 4-step AI generation wizard, validates files, toggles sources, tracks async stages, and supports non-duplicate retry', async () => {
    const user = userEvent.setup({ applyAccept: false });
    const failedStatus = {
      jobId: 'job-1',
      courseId: COURSE_ID,
      courseVersionId: VERSION_ID,
      jobScope: 'FULL_COURSE',
      targetChapterId: null,
      status: 'FAILED',
      currentStage: 'GENERATING_LESSONS',
      stageMessage: 'Provider rate limit paused chapter 2.',
      chaptersPlanned: 2,
      chaptersCompleted: 1,
      courseLanguage: 'English',
      difficultyLevel: 'University undergraduate',
      programmingLanguage: 'Java 21',
      useUploadedDocuments: true,
      useOnlineMaterials: true,
      providerName: 'GEMINI_FLASH',
      onlineRetrievalLimitationNotice: 'External URLs are marked for Admin verification.',
      errorCategory: 'RATE_LIMITED',
      errorMessage: 'Gemini temporary rate limit on chapter 2.',
      sources: [],
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:01:00Z',
      completedAt: null,
    };

    const runningAfterRetry = {
      ...failedStatus,
      status: 'RUNNING',
      currentStage: 'IDENTIFYING_UNITS',
      stageMessage: 'Resuming course generation cleanly...',
      errorCategory: null,
      errorMessage: null,
    };
    const completedAfterRetry = {
      ...failedStatus,
      status: 'COMPLETED',
      currentStage: 'PREPARING_REVIEW_STUDIO',
      stageMessage: 'All 2 chapters complete without duplicates.',
      chaptersCompleted: 2,
      errorCategory: null,
      errorMessage: null,
      completedAt: '2026-01-01T00:02:00Z',
    };

    mockedStudio.startCourseGeneration.mockResolvedValue(failedStatus);
    mockedStudio.getAiJobStatus
      .mockResolvedValueOnce(failedStatus)
      .mockResolvedValueOnce(completedAfterRetry);
    mockedStudio.retryAiCourseJob.mockResolvedValue(runningAfterRetry);

    renderWizard(`/admin/courses/${COURSE_ID}/generate`);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Generate Course with AI — CS-301/i })).toBeInTheDocument();
    });

    // Reject unsupported syllabus file
    const syllabusInput = screen.getByLabelText('University Syllabus File') as HTMLInputElement;
    const badFile = new File(['bad'], 'notes.xlsx', { type: 'application/octet-stream' });
    await user.upload(syllabusInput, badFile);
    expect(screen.getByText(/Unsupported syllabus format/i)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Continue to Study Materials/i })).toBeDisabled();

    // Upload valid DOCX syllabus
    const docxSyllabus = new File(['PK syllabus content'], 'cs301-syllabus.docx', {
      type: 'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
    });
    await user.upload(syllabusInput, docxSyllabus);
    expect(screen.getByText('Ready for Extraction')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Continue to Study Materials/i }));

    // Step B: attach multiple study materials (.pptx + .pdf)
    const materialsInput = screen.getByLabelText(/Add Lecture Slides or Reference PDFs/i) as HTMLInputElement;
    const slidesFile = new File(['PK slides'], 'unit1-slides.pptx', {
      type: 'application/vnd.openxmlformats-officedocument.presentationml.presentation',
    });
    const refPdf = new File(['%PDF-1.4'], 'unit1-notes.pdf', { type: 'application/pdf' });
    await user.upload(materialsInput, [slidesFile, refPdf]);
    expect(screen.getByText('unit1-slides.pptx')).toBeInTheDocument();
    expect(screen.getByText('unit1-notes.pdf')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Continue to Content Sources/i }));

    // Step C: both uploaded docs & online docs toggles work
    const uploadedCheckbox = screen.getByLabelText(/Use uploaded university PPTs and documents/i) as HTMLInputElement;
    const onlineCheckbox = screen.getByLabelText(/Use online learning materials/i) as HTMLInputElement;
    expect(uploadedCheckbox.checked).toBe(true);
    expect(onlineCheckbox.checked).toBe(false);
    await user.click(onlineCheckbox);
    expect(screen.getByText(/marked for Admin verification/i)).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Continue to Configuration/i }));

    // Step D: verify summary & launch generation
    expect(screen.getAllByText('cs301-syllabus.docx').length).toBeGreaterThanOrEqual(2);
    expect(screen.getByText('unit1-slides.pptx, unit1-notes.pdf')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Generate Complete Course/i }));

    await waitFor(() => {
      expect(mockedStudio.startCourseGeneration).toHaveBeenCalledTimes(1);
      expect(screen.getByText(/Generation paused \(RATE_LIMITED\)/i)).toBeInTheDocument();
      expect(screen.getByRole('button', { name: /Retry Safely Without Duplicates/i })).toBeInTheDocument();
    });

    // Trigger retry -> sends exact jobId, immediately updates status out of stale FAILED cache, and refreshes status query
    await user.click(screen.getByRole('button', { name: /Retry Safely Without Duplicates/i }));
    await waitFor(() => {
      expect(mockedStudio.retryAiCourseJob).toHaveBeenCalledWith('job-1');
      expect(mockedStudio.getAiJobStatus).toHaveBeenCalledTimes(2);
      expect(screen.queryByText(/Generation paused \(RATE_LIMITED\)/i)).not.toBeInTheDocument();
      expect(screen.getByText(/All 2 chapters complete without duplicates\./i)).toBeInTheDocument();
    });
  });

  it('displays conflict error and refreshes status when retry is rejected because backend job is already RUNNING', async () => {
    const user = userEvent.setup({ applyAccept: false });
    const failedSnapshot = {
      jobId: 'job-2',
      courseId: COURSE_ID,
      courseVersionId: VERSION_ID,
      jobScope: 'FULL_COURSE_DRAFT',
      targetChapterId: null,
      status: 'FAILED',
      currentStage: 'DESIGNING_CHAPTERS',
      stageMessage: 'AI provider rejected the generation request.',
      chaptersPlanned: 0,
      chaptersCompleted: 0,
      courseLanguage: 'English',
      difficultyLevel: 'University undergraduate',
      programmingLanguage: 'Java 21',
      useUploadedDocuments: true,
      useOnlineMaterials: false,
      providerName: 'GEMINI',
      onlineRetrievalLimitationNotice: null,
      errorCategory: 'MISCONFIGURED',
      errorMessage: 'AI provider rejected the generation request.',
      sources: [],
      createdAt: '2026-01-01T00:00:00Z',
      updatedAt: '2026-01-01T00:01:00Z',
      completedAt: null,
    };

    mockedStudio.startCourseGeneration.mockResolvedValue(failedSnapshot);
    mockedStudio.getAiJobStatus
      .mockResolvedValueOnce(failedSnapshot)
      .mockResolvedValueOnce({
        ...failedSnapshot,
        status: 'RUNNING',
        currentStage: 'IDENTIFYING_UNITS',
        stageMessage: 'Resuming course generation cleanly...',
        errorCategory: null,
        errorMessage: null,
      });
    mockedStudio.retryAiCourseJob.mockRejectedValueOnce(
      new ApiClientError({
        status: 409,
        errorCode: 'STATE_CONFLICT',
        message: 'Only FAILED course generation jobs can be retried (current status is RUNNING).',
      }),
    );

    renderWizard(`/admin/courses/${COURSE_ID}/generate`);
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Generate Course with AI — CS-301/i })).toBeInTheDocument();
    });

    const syllabusInput = screen.getByLabelText('University Syllabus File') as HTMLInputElement;
    await user.upload(syllabusInput, new File(['Unit 1'], 'cs301.txt', { type: 'text/plain' }));
    await user.click(screen.getByRole('button', { name: /Continue to Study Materials/i }));
    await user.click(screen.getByRole('button', { name: /Continue to Content Sources/i }));
    await user.click(screen.getByRole('button', { name: /Continue to Configuration/i }));
    await user.click(screen.getByRole('button', { name: /Generate Complete Course/i }));

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Retry Safely Without Duplicates/i })).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /Retry Safely Without Duplicates/i }));
    await waitFor(() => {
      expect(
        screen.getByText(/Only FAILED course generation jobs can be retried \(current status is RUNNING\)\./i),
      ).toBeInTheDocument();
      expect(mockedStudio.getAiJobStatus).toHaveBeenCalledWith('job-2');
      expect(mockedStudio.getAiJobStatus).toHaveBeenCalledTimes(2);
      expect(screen.getByText(/Resuming course generation cleanly/i)).toBeInTheDocument();
    });
  });

  it('supports 3-part Review Studio navigation with unsaved edits preserved, 4-option MCQ editing, hidden test inspection, worker validation, and gated publish', async () => {
    const user = userEvent.setup();
    const initialWorkspace = makeWorkspace();
    mockedStudio.getReviewStudioWorkspace.mockResolvedValue(initialWorkspace);
    mockedStudio.validateCodingProblemWithWorker.mockResolvedValue({
      problemId: 'cp-1',
      validationStatus: 'VALID',
      validationStage: 'REFERENCE_SOLUTION',
      lastValidatedAt: '2026-01-01T01:00:00Z',
      lastValidationSummary: 'Starter compiled cleanly and reference solution passed 2/2 cases.',
      latestSubmissionStatus: 'COMPLETED',
      compilerOutput: null,
      passedCount: 2,
      totalCount: 2,
      caseResults: [
        { caseOrder: 1, isPublic: true, outcome: 'PASSED', actualOutputExcerpt: '1 3', errorExcerpt: null, durationMs: 12 },
        { caseOrder: 2, isPublic: false, outcome: 'PASSED', actualOutputExcerpt: '5 3 7', errorExcerpt: null, durationMs: 15 },
      ],
    });
    mockedStudio.createFullMcqQuestion.mockResolvedValue(
      initialWorkspace.chapters[0].assessments[0].questions[0],
    );
    mockedStudio.saveChapterReview.mockResolvedValue({
      ...initialWorkspace.chapters[0],
      reviewStatus: 'APPROVED',
    });
    mockedStudio.publishReviewedCourse.mockResolvedValue({
      ...initialWorkspace.version,
      status: 'PUBLISHED',
      reviewStatus: 'APPROVED',
      publishedAt: '2026-01-01T02:00:00Z',
    });

    renderWizard(`/admin/courses/${COURSE_ID}/versions/${VERSION_ID}/review`);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Course Review Studio — Data Structures & Algorithms/i })).toBeInTheDocument();
    });

    // Publish Course button must be disabled when blockers exist
    expect(screen.getByRole('button', { name: /Publish Course/i })).toBeDisabled();

    // Edit Chapter 1 title without saving, switch to Chapter 2, then return to Chapter 1 -> unsaved edit preserved
    const titleInputCh1 = screen.getByLabelText('Chapter Title') as HTMLInputElement;
    await user.clear(titleInputCh1);
    await user.type(titleInputCh1, 'Asymptotics & Growth (Edited)');
    expect(screen.getByText('Unsaved Header Edits')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Chapter 2/i }));
    expect(screen.getByRole('heading', { name: 'Balanced Trees & Heaps' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Chapter 1/i }));
    expect((screen.getByLabelText('Chapter Title') as HTMLInputElement).value).toBe('Asymptotics & Growth (Edited)');

    // Hidden test cases & reference solution are redacted until revealed by Admin
    expect(screen.queryByText(/Hidden Case #1/i)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Inspect Hidden Test Cases/i }));
    expect(screen.getByText(/Hidden Case #1/i)).toBeInTheDocument();
    expect(screen.getByText(/Admin Reference Solution/i)).toBeInTheDocument();

    // Worker validation action triggers isolated execution-worker validation endpoint
    await user.click(screen.getByRole('button', { name: /Validate with Java 21 Worker/i }));
    await waitFor(() => {
      expect(mockedStudio.validateCodingProblemWithWorker).toHaveBeenCalledWith('cp-1');
    });

    // Add 4-option single-choice MCQ question
    await user.click(screen.getByRole('button', { name: /Add Question/i }));
    await user.type(screen.getByLabelText('Question Prompt'), 'Which notation expresses a tight asymptotic bound?');
    await user.type(screen.getByLabelText('Option A'), 'Big-O');
    await user.type(screen.getByLabelText('Option B'), 'Big-Theta');
    await user.type(screen.getByLabelText('Option C'), 'Little-o');
    await user.type(screen.getByLabelText('Option D'), 'Big-Omega');
    await user.click(screen.getAllByRole('radio', { name: 'Correct' })[1]);
    await user.click(screen.getByRole('button', { name: /Save Replacement Question/i }));

    await waitFor(() => {
      expect(mockedStudio.createFullMcqQuestion).toHaveBeenCalledWith(
        'quiz-1',
        expect.objectContaining({
          promptMarkdown: 'Which notation expresses a tight asymptotic bound?',
          options: [
            { optionText: 'Big-O', isCorrect: false },
            { optionText: 'Big-Theta', isCorrect: true },
            { optionText: 'Little-o', isCorrect: false },
            { optionText: 'Big-Omega', isCorrect: false },
          ],
        }),
      );
    });

    // When checklist becomes satisfied, Publish Course enables and opens immutable confirmation modal
    mockedStudio.getReviewStudioWorkspace.mockResolvedValue(
      makeWorkspace({
        checklist: {
          canPublish: true,
          blockingReasons: [],
          warnings: [],
          checks: [
            { key: 'chapters', label: 'Chapters Approved', satisfied: true, detail: '2/2 approved' },
          ],
        },
      }),
    );

    await user.click(screen.getByRole('button', { name: /Approve Chapter/i }));
    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Publish Course/i })).toBeEnabled();
    });

    await user.click(screen.getByRole('button', { name: /Publish Course/i }));
    expect(screen.getByText(/Publish Immutable Course Version\?/i)).toBeInTheDocument();
  });

  it('supports uploading 10, 22, and 30 study material files in Step B while enforcing count, format, per-file, and aggregate limits', async () => {
    const user = userEvent.setup({ applyAccept: false });
    const sizedFile = (name: string, bytes: number, type: string): File => {
      const f = new File(['PK-demo'], name, { type });
      Object.defineProperty(f, 'size', { value: bytes });
      return f;
    };

    renderWizard(`/admin/courses/${COURSE_ID}/generate`);
    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Generate Course with AI — CS-301/i })).toBeInTheDocument();
    });

    // Step A: upload syllabus (1 MB)
    const syllabusInput = screen.getByLabelText('University Syllabus File') as HTMLInputElement;
    await user.upload(syllabusInput, sizedFile('cs301-syllabus.pdf', 1024 * 1024, 'application/pdf'));
    await user.click(screen.getByRole('button', { name: /Continue to Study Materials/i }));

    // Step B initially shows 0 / 30 files selected and documents 150 per-file / 4500 aggregate slide limits
    expect(screen.getByText('0 / 30 files selected')).toBeInTheDocument();
    expect(screen.getByText(/150 slides per file, 4500 total presentation slides/i)).toBeInTheDocument();

    const materialsInput = screen.getByLabelText(/Add Lecture Slides or Reference PDFs/i) as HTMLInputElement;
    const pptxMime = 'application/vnd.openxmlformats-officedocument.presentationml.presentation';

    // 1. Upload 10 files -> 10 / 30
    const batch10 = Array.from({ length: 10 }, (_, idx) =>
      sizedFile(`lecture-${String(idx + 1).padStart(2, '0')}.pptx`, 1024 * 1024, pptxMime),
    );
    await user.upload(materialsInput, batch10);
    expect(screen.getByText('10 / 30 files selected')).toBeInTheDocument();

    // 2. Upload 12 more files -> 22 / 30
    const batch12 = Array.from({ length: 12 }, (_, idx) =>
      sizedFile(`lecture-${String(idx + 11).padStart(2, '0')}.pptx`, 1024 * 1024, pptxMime),
    );
    await user.upload(materialsInput, batch12);
    expect(screen.getByText('22 / 30 files selected')).toBeInTheDocument();
    expect(screen.getByText('lecture-01.pptx')).toBeInTheDocument();
    expect(screen.getByText('lecture-22.pptx')).toBeInTheDocument();

    // 3. Remove 22nd file and replace -> count updates accurately
    await user.click(screen.getByRole('button', { name: 'Remove lecture-22.pptx' }));
    expect(screen.getByText('21 / 30 files selected')).toBeInTheDocument();

    // 4. Add 9 files -> reaches exact 30 / 30 limit
    const batch9 = Array.from({ length: 9 }, (_, idx) =>
      sizedFile(`extra-${idx + 1}.pdf`, 512 * 1024, 'application/pdf'),
    );
    await user.upload(materialsInput, batch9);
    expect(screen.getByText('30 / 30 files selected')).toBeInTheDocument();

    // 5. Attempting a 31st file shows clear error and rejects exceeding 30
    await user.upload(materialsInput, sizedFile('lecture-31.pptx', 1024, pptxMime));
    expect(screen.getByText(/Maximum 30 study material files may be attached per generation/i)).toBeInTheDocument();
    expect(screen.getByText('30 / 30 files selected')).toBeInTheDocument();

    // Clear down to 0 and verify selecting 22 in one single batch + rejecting 31 in one batch + unsupported/oversized/aggregate checks
    for (const fileName of [
      ...batch10.map((f) => f.name),
      ...batch12.slice(0, 11).map((f) => f.name),
      ...batch9.map((f) => f.name),
    ]) {
      await user.click(screen.getByRole('button', { name: `Remove ${fileName}` }));
    }
    expect(screen.getByText('0 / 30 files selected')).toBeInTheDocument();

    // Reject 31 files in a single operation
    const batch31 = Array.from({ length: 31 }, (_, idx) =>
      sizedFile(`bulk-${idx + 1}.pptx`, 1024, pptxMime),
    );
    await user.upload(materialsInput, batch31);
    expect(screen.getByText(/Cannot attach 31 study material files/i)).toBeInTheDocument();
    expect(screen.getByText('0 / 30 files selected')).toBeInTheDocument();

    // Reject unsupported extension, oversized PDF (>10 MB), and oversized PPTX (>15 MB)
    await user.upload(materialsInput, [
      sizedFile('malware.exe', 1000, 'application/octet-stream'),
      sizedFile('huge.pdf', 11 * 1024 * 1024, 'application/pdf'),
      sizedFile('huge.pptx', 16 * 1024 * 1024, pptxMime),
    ]);
    expect(screen.getByText(/malware\.exe has an unsupported format/i)).toBeInTheDocument();
    expect(screen.getByText(/huge\.pdf exceeds the 10 MB per-file upload limit/i)).toBeInTheDocument();
    expect(screen.getByText(/huge\.pptx exceeds the 15 MB per-file upload limit/i)).toBeInTheDocument();
    expect(screen.getByText('0 / 30 files selected')).toBeInTheDocument();

    // Reject aggregate upload exceeding 256 MB (18 x 14.5 MB = 261 MB + 1 MB syllabus = 262 MB > 256 MB)
    const heavy18 = Array.from({ length: 18 }, (_, idx) =>
      sizedFile(`heavy-${idx + 1}.pptx`, Math.floor(14.5 * 1024 * 1024), pptxMime),
    );
    await user.upload(materialsInput, heavy18);
    expect(screen.getByText(/exceeds the 256 MB total request limit/i)).toBeInTheDocument();
    expect(screen.getByText('0 / 30 files selected')).toBeInTheDocument();

    // Select 22 files in one single operation cleanly
    const single22 = Array.from({ length: 22 }, (_, idx) =>
      sizedFile(`week-${String(idx + 1).padStart(2, '0')}.pptx`, 2 * 1024 * 1024, pptxMime),
    );
    await user.upload(materialsInput, single22);
    expect(screen.getByText('22 / 30 files selected')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Continue to Content Sources/i })).toBeEnabled();
  });

  it('surfaces sanitized backend error details and allows retrying when Course Review Studio fails to load', async () => {
    const user = userEvent.setup();
    mockedStudio.getReviewStudioWorkspace
      .mockRejectedValueOnce(
        new ApiClientError({
          status: 500,
          errorCode: 'DATABASE_ERROR',
          message: 'A database error occurred.',
        }),
      )
      .mockResolvedValueOnce(makeWorkspace());

    renderWizard(`/admin/courses/${COURSE_ID}/versions/${VERSION_ID}/review`);

    await waitFor(() => {
      expect(
        screen.getByText('Unable to load Course Review Studio (500 · DATABASE_ERROR): A database error occurred.'),
      ).toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /Retry/i }));

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /Course Review Studio — Data Structures & Algorithms/i })).toBeInTheDocument();
    });
  });

  it('tracks QUEUED -> RUNNING -> VALID lifecycle, surfaces worker unavailability retry, and formats coding placeholders without clipping code blocks', async () => {
    const user = userEvent.setup();
    const base = makeWorkspace();
    const baseCoding = base.chapters[0].assessments[1].codingProblem!;

    const formattedWorkspace: ReviewStudioWorkspaceResponse = {
      ...base,
      chapters: [
        {
          ...base.chapters[0],
          assessments: [
            base.chapters[0].assessments[0],
            {
              ...base.chapters[0].assessments[1],
              codingProblem: {
                ...baseCoding,
                promptMarkdown:
                  'Read $N$ integers and print $sum_value$, $max_value$, plus area $\\pi \\times \\text{radius}^2$. Use `List<String>` cleanly.\n```java\nList<String> list = new ArrayList<>();\nString raw = "$N$ <sum_value>";\n```',
                inputFormat: 'First line contains $N$.',
                outputFormat:
                  'Print three lines:\nLine 1: Sum: <sum_value>\nLine 2: Max: <max_value>\nLine 3: Average: <average_value_with_2_decimal_places>',
                constraintsText: '$1 \\le N \\le 1000$',
                validationStatus: 'QUEUED',
                validationStage: 'STARTER_COMPILE',
                lastValidationSummary: 'Queued starter code compilation check in isolated Java 21 worker.',
                latestSubmissionStatus: 'QUEUED',
                executionJobStatus: 'PENDING',
                workerUnavailable: false,
              },
            },
          ],
        },
        base.chapters[1],
      ],
    };

    const runningWorkspace: ReviewStudioWorkspaceResponse = {
      ...formattedWorkspace,
      chapters: [
        {
          ...formattedWorkspace.chapters[0],
          assessments: [
            formattedWorkspace.chapters[0].assessments[0],
            {
              ...formattedWorkspace.chapters[0].assessments[1],
              codingProblem: {
                ...formattedWorkspace.chapters[0].assessments[1].codingProblem!,
                validationStatus: 'QUEUED',
                validationStage: 'REFERENCE_SOLUTION',
                latestSubmissionStatus: 'RUNNING',
                executionJobStatus: 'LEASED',
                lastValidationSummary:
                  'Running reference solution against public and hidden test cases in isolated Java 21 worker (RUNNING)...',
              },
            },
          ],
        },
        base.chapters[1],
      ],
    };

    const timedOutWorkspace: ReviewStudioWorkspaceResponse = {
      ...formattedWorkspace,
      chapters: [
        {
          ...formattedWorkspace.chapters[0],
          assessments: [
            formattedWorkspace.chapters[0].assessments[0],
            {
              ...formattedWorkspace.chapters[0].assessments[1],
              codingProblem: {
                ...formattedWorkspace.chapters[0].assessments[1].codingProblem!,
                validationStatus: 'INVALID',
                validationStage: 'STARTER_COMPILE',
                latestSubmissionStatus: 'QUEUED',
                executionJobStatus: 'PENDING',
                workerUnavailable: true,
                lastValidationSummary:
                  'Java 21 execution worker unavailable: job waited 45s in queue without being claimed.',
              },
            },
          ],
        },
        base.chapters[1],
      ],
    };

    mockedStudio.getReviewStudioWorkspace
      .mockResolvedValueOnce(formattedWorkspace)
      .mockResolvedValueOnce(runningWorkspace)
      .mockResolvedValueOnce(timedOutWorkspace);

    renderWizard(`/admin/courses/${COURSE_ID}/versions/${VERSION_ID}/review`);

    // Verify clean formatting of raw LaTeX delimiters and snake_case/decimal placeholders while preserving code blocks & generics
    await waitFor(() => {
      expect(screen.getByText(/Read N integers and print sum_value, max_value, plus area π × radius²\./i)).toBeInTheDocument();
    });
    expect(screen.getByText('List<String>')).toBeInTheDocument();
    expect(screen.getByText(/String raw = "\$N\$ <sum_value>";/)).toBeInTheDocument();
    expect(screen.queryByText(/\$sum_value\$/)).not.toBeInTheDocument();
    expect(screen.queryByText(/<average_value_with_2_decimal_places>/)).not.toBeInTheDocument();

    const outputFormatEl = screen.getByText(/average_value \(formatted to two decimal places\)/i);
    expect(outputFormatEl).toBeInTheDocument();
    expect(outputFormatEl.className).toContain('whitespace-pre-line');
    expect(outputFormatEl.className).toContain('break-words');
    expect(outputFormatEl.parentElement?.className).toContain('min-w-0');

    // Initial QUEUED state disables duplicate Validate button clicks
    expect(screen.getByText('Worker: QUEUED')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Queued in Worker\.\.\./i })).toBeDisabled();

    // Poll interval or invalidation advances cleanly to RUNNING state
    await waitFor(
      () => {
        expect(screen.getByText('Worker: RUNNING')).toBeInTheDocument();
      },
      { timeout: 3500 },
    );
    expect(screen.getByRole('button', { name: /Validation Running\.\.\./i })).toBeDisabled();

    // Worker unavailable transition stops infinite QUEUED spinner and exposes Retry Validation button
    await waitFor(
      () => {
        expect(screen.getByText('Java 21 Worker Unavailable')).toBeInTheDocument();
      },
      { timeout: 3500 },
    );
    const retryBtn = screen.getByRole('button', { name: /Retry Validation/i });
    expect(retryBtn).toBeEnabled();

    mockedStudio.validateCodingProblemWithWorker.mockResolvedValueOnce({
      problemId: 'cp-1',
      validationStatus: 'VALID',
      validationStage: 'REFERENCE_SOLUTION',
      lastValidatedAt: '2026-01-01T01:00:00Z',
      lastValidationSummary: 'Starter compiled cleanly and reference solution passed 2/2 public and hidden test cases.',
      latestSubmissionStatus: 'PASSED',
      compilerOutput: null,
      passedCount: 2,
      totalCount: 2,
      caseResults: [],
      executionJobStatus: 'COMPLETED',
      workerUnavailable: false,
    });
    mockedStudio.getReviewStudioWorkspace.mockResolvedValueOnce({
      ...formattedWorkspace,
      chapters: [
        {
          ...formattedWorkspace.chapters[0],
          assessments: [
            formattedWorkspace.chapters[0].assessments[0],
            {
              ...formattedWorkspace.chapters[0].assessments[1],
              codingProblem: {
                ...formattedWorkspace.chapters[0].assessments[1].codingProblem!,
                validationStatus: 'VALID',
                validationStage: 'REFERENCE_SOLUTION',
                latestSubmissionStatus: 'PASSED',
                executionJobStatus: 'COMPLETED',
                workerUnavailable: false,
                lastValidationSummary: 'Starter compiled cleanly and reference solution passed 2/2 public and hidden test cases.',
              },
            },
          ],
        },
        base.chapters[1],
      ],
    });

    await user.click(retryBtn);
    await waitFor(() => {
      expect(screen.getByText('Worker: VALID')).toBeInTheDocument();
    });
  }, 15000);
});
