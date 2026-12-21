import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { FacultyAiReviewWorkspace } from '../components/studio/FacultyAiReviewWorkspace';
import { AuthProvider } from '../context/AuthContext';
import { AppLayout } from '../layouts/AppLayout';
import { FacultyControlPlanePage } from '../pages/FacultyControlPlanePage';
import { authService } from '../services/authService';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import type {
  AiJobResponse,
  AiProposalResponse,
  CourseSummaryResponse,
  CourseVersionResponse,
  FacultyAiJobSummaryResponse,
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
const mockedFaculty = vi.mocked(facultyControlPlaneService);

const COURSE_ID = '22222222-2222-2222-2222-222222222222';
const DRAFT_VERSION_ID = '55555555-5555-5555-5555-555555555555';
const FACULTY_USER_ID = '11111111-1111-1111-1111-111111111111';

function makeFacultyUser(): UserResponse {
  return {
    id: FACULTY_USER_ID,
    name: 'Dr. Kavita Iyer',
    email: 'kavita@university.edu',
    role: 'FACULTY',
    status: 'ACTIVE',
    mustChangePassword: false,
    createdAt: '2026-01-01T00:00:00Z',
    updatedAt: '2026-01-01T00:00:00Z',
  };
}

const sampleCourse: CourseSummaryResponse = {
  id: COURSE_ID,
  code: 'CS-301',
  title: 'Distributed Algorithms',
  description: 'Consensus & replication',
  ownerAdminUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  creationSource: 'MANUAL',
  status: 'ACTIVE',
  createdAt: '2026-01-01T00:00:00Z',
  updatedAt: '2026-01-01T00:00:00Z',
  versionCount: 2,
  latestVersionNumber: 2,
  latestVersionStatus: 'DRAFT',
};

const draftVersion: CourseVersionResponse = {
  id: DRAFT_VERSION_ID,
  courseId: COURSE_ID,
  versionNumber: 2,
  title: 'v2 Consensus Draft',
  description: 'Draft syllabus updates',
  creationSource: 'AI_SYLLABUS',
  reviewStatus: 'PENDING_REVIEW',
  status: 'DRAFT',
  createdByUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  publishedByAdminUserId: null,
  publishedAt: null,
  archivedByAdminUserId: null,
  archivedAt: null,
  createdAt: '2026-02-01T00:00:00Z',
  updatedAt: '2026-02-01T00:00:00Z',
};

const sampleOffering: OfferingResponse = {
  id: '33333333-3333-3333-3333-333333333333',
  courseId: COURSE_ID,
  courseCode: 'CS-301',
  courseTitle: 'Distributed Algorithms',
  currentOfferingVersionId: '44444444-4444-4444-4444-444444444444',
  currentCourseVersionId: '55555555-5555-5555-5555-555555555550',
  currentVersionNumber: 1,
  title: 'Section A — Fall',
  academicTerm: 'Fall 2026',
  createdByUserId: FACULTY_USER_ID,
  createdByRole: 'FACULTY',
  status: 'ACTIVE',
  createdAt: '2026-01-05T00:00:00Z',
  updatedAt: '2026-01-05T00:00:00Z',
};

const sampleProposalsJob1: AiProposalResponse[] = [
  {
    id: 'p1111111-1111-1111-1111-111111111111',
    jobId: 'j1111111-1111-1111-1111-111111111111',
    proposalType: 'CHAPTER_OUTLINE',
    proposalOrder: 1,
    proposedPayloadJson: JSON.stringify({
      title: 'Leader Election & Raft',
      chapterOrder: 1,
      summary: 'Fault-tolerant log replication',
      learningObjectives: ['Explain term numbers', 'Compare Raft and Paxos'],
      outline: ['States and RPCs', 'Log matching property'],
    }),
    editedPayloadJson: null,
    sourceTrace: 'page:1; slide:2;',
    reviewStatus: 'PENDING',
    appliedEntityId: null,
    createdAt: '2026-02-02T10:00:00Z',
    updatedAt: '2026-02-02T10:00:00Z',
  },
  {
    id: 'p2222222-2222-2222-2222-222222222222',
    jobId: 'j1111111-1111-1111-1111-111111111111',
    proposalType: 'LESSON_OUTLINE',
    proposalOrder: 2,
    proposedPayloadJson: JSON.stringify({
      title: 'Split Votes & Randomized Timeouts',
      contentMarkdown: '### Timeout Strategy\nRandomized election timeouts prevent livelock.',
      learningObjectives: ['Analyze livelock avoidance'],
      suggestedMaterials: [
        {
          materialType: 'REFERENCE_LINK',
          title: 'Ongaro Raft Paper',
          contentUrl: 'https://raft.github.io/raft.pdf',
          contentText: 'Section 5.2',
        },
      ],
    }),
    editedPayloadJson: null,
    sourceTrace: 'page:2;',
    reviewStatus: 'FACULTY_ACCEPTED',
    appliedEntityId: null,
    createdAt: '2026-02-02T10:00:00Z',
    updatedAt: '2026-02-02T10:05:00Z',
  },
  {
    id: 'p3333333-3333-3333-3333-333333333333',
    jobId: 'j1111111-1111-1111-1111-111111111111',
    proposalType: 'MCQ_QUESTION',
    proposalOrder: 3,
    proposedPayloadJson: JSON.stringify({
      questionType: 'MULTIPLE_CHOICE',
      promptMarkdown: 'Which guarantees uphold Raft safety?',
      options: [
        { optionText: 'Election Safety', isCorrect: true },
        { optionText: 'Leader Append-Only', isCorrect: true },
        { optionText: 'Byzantine Tolerance by default', isCorrect: false },
      ],
      partialCreditEnabled: true,
      explanationMarkdown: 'Standard Raft assumes crash-recovery, not Byzantine faults.',
      difficulty: 'MEDIUM',
      topicTag: 'Raft Safety',
      points: 2,
    }),
    editedPayloadJson: null,
    sourceTrace: 'slide:4;',
    reviewStatus: 'PENDING',
    appliedEntityId: null,
    createdAt: '2026-02-02T10:00:00Z',
    updatedAt: '2026-02-02T10:00:00Z',
  },
  {
    id: 'p4444444-4444-4444-4444-444444444444',
    jobId: 'j1111111-1111-1111-1111-111111111111',
    proposalType: 'CODING_PROBLEM',
    proposalOrder: 4,
    proposedPayloadJson: JSON.stringify({
      title: 'Majority Quorum Counter',
      promptMarkdown: 'Compute the minimum majority quorum size for N cluster nodes.',
      inputFormat: 'Single integer N (1 <= N <= 100000)',
      outputFormat: 'Single integer quorum count',
      constraints: 'O(1) time complexity',
      starterCode: 'public class Main {\n  public static void main(String[] args) {\n  }\n}',
      passingScorePercent: 75,
      timeLimitMs: 1000,
      memoryLimitMb: 256,
      publicTestCases: [{ inputData: '5', expectedOutput: '3', weight: 1 }],
      hiddenTestCases: [
        { inputData: 'HIDDEN_SECRET_INPUT_99', expectedOutput: 'HIDDEN_SECRET_OUTPUT_50', weight: 2 },
        { inputData: 'HIDDEN_SECRET_INPUT_2', expectedOutput: 'HIDDEN_SECRET_OUTPUT_2', weight: 2 },
      ],
    }),
    editedPayloadJson: null,
    sourceTrace: 'page:3;',
    reviewStatus: 'PENDING',
    appliedEntityId: null,
    createdAt: '2026-02-02T10:00:00Z',
    updatedAt: '2026-02-02T10:00:00Z',
  },
];

const jobPdfSummary: FacultyAiJobSummaryResponse = {
  id: 'j1111111-1111-1111-1111-111111111111',
  targetCourseVersionId: DRAFT_VERSION_ID,
  requestedByUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  providerName: 'GEMINI_FLASH',
  sourceType: 'PDF_UPLOAD',
  sanitizedFilename: 'distributed-consensus-syllabus.pdf',
  sourceTitle: 'Consensus PDF Extract',
  sourceFileSha256: '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef',
  status: 'PARTIALLY_REVIEWED',
  createdAt: '2026-02-02T10:00:00Z',
  updatedAt: '2026-02-02T10:05:00Z',
  proposalCount: 4,
  pendingCount: 4,
  proposals: sampleProposalsJob1,
};

const jobPdfDetail: AiJobResponse = {
  ...jobPdfSummary,
  sourceText: 'RAW_SECRET_SYLLABUS_TEXT_NEVER_SHOWN_IN_JOB_LIST',
};

const jobTextSummary: FacultyAiJobSummaryResponse = {
  id: 'j2222222-2222-2222-2222-222222222222',
  targetCourseVersionId: DRAFT_VERSION_ID,
  requestedByUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  providerName: 'MOCK_DETERMINISTIC',
  sourceType: 'SYLLABUS_TEXT',
  sanitizedFilename: null,
  sourceTitle: 'Text Outline Job',
  sourceFileSha256: null,
  status: 'COMPLETED',
  createdAt: '2026-02-01T08:00:00Z',
  updatedAt: '2026-02-01T08:00:00Z',
  proposalCount: 0,
  pendingCount: 0,
  proposals: [],
};

const jobPptxSummary: FacultyAiJobSummaryResponse = {
  id: 'j3333333-3333-3333-3333-333333333333',
  targetCourseVersionId: DRAFT_VERSION_ID,
  requestedByUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  providerName: 'GEMINI_FLASH',
  sourceType: 'PPTX_UPLOAD',
  sanitizedFilename: 'week-3-raft.pptx',
  sourceTitle: 'Week 3 Deck',
  sourceFileSha256: 'fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210',
  status: 'COMPLETED',
  createdAt: '2026-01-31T08:00:00Z',
  updatedAt: '2026-01-31T08:00:00Z',
  proposalCount: 0,
  pendingCount: 0,
  proposals: [],
};

const jobPptSummary: FacultyAiJobSummaryResponse = {
  id: 'j4444444-4444-4444-4444-444444444444',
  targetCourseVersionId: DRAFT_VERSION_ID,
  requestedByUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
  providerName: 'GEMINI_FLASH',
  sourceType: 'PPT_UPLOAD',
  sanitizedFilename: 'legacy-paxos.ppt',
  sourceTitle: 'Legacy Paxos Deck',
  sourceFileSha256: '1111222233334444555566667777888899990000aaaabbbbccccddddeeeeffff',
  status: 'COMPLETED',
  createdAt: '2026-01-30T08:00:00Z',
  updatedAt: '2026-01-30T08:00:00Z',
  proposalCount: 0,
  pendingCount: 0,
  proposals: [],
};

function renderFacultyPage() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <AuthProvider>
        <MemoryRouter initialEntries={['/faculty/control-plane']}>
          <Routes>
            <Route element={<AppLayout />}>
              <Route path="/faculty/control-plane" element={<FacultyControlPlanePage />} />
            </Route>
          </Routes>
        </MemoryRouter>
      </AuthProvider>
    </QueryClientProvider>,
  );
}

function renderWorkspace() {
  const client = new QueryClient({
    defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
  });
  return render(
    <QueryClientProvider client={client}>
      <FacultyAiReviewWorkspace />
    </QueryClientProvider>,
  );
}

describe('Stage 3.4C-3 Faculty AI Proposal Review Workspace', () => {
  beforeEach(() => {
    vi.resetAllMocks();
    mockedAuthService.getCurrentUser.mockResolvedValue(makeFacultyUser());
    mockedFaculty.listVisibleCourses.mockResolvedValue([sampleCourse]);
    mockedFaculty.listVisibleVersions.mockResolvedValue([draftVersion]);
    mockedFaculty.listOfferings.mockResolvedValue([sampleOffering]);
    mockedFaculty.listActiveGroups.mockResolvedValue([]);
    mockedFaculty.previewVersion.mockResolvedValue({
      course: sampleCourse,
      version: draftVersion,
      chapters: [],
    });
    mockedFaculty.listDeadlines.mockResolvedValue([]);
    mockedFaculty.listOfferingGroups.mockResolvedValue([]);
    mockedFaculty.listEnrollments.mockResolvedValue([]);
    mockedFaculty.getOfferingProgress.mockResolvedValue({
      offering: sampleOffering,
      enrollments: [],
      unlocks: [],
      quizAttempts: [],
      codingSubmissions: [],
    });
    mockedFaculty.listMyEditPermissions.mockResolvedValue([
      {
        id: 'perm-1',
        courseId: COURSE_ID,
        courseVersionId: DRAFT_VERSION_ID,
        facultyUserId: FACULTY_USER_ID,
        grantedByAdminUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
        status: 'ACTIVE',
        grantedAt: '2026-02-01T00:00:00Z',
        expiresAt: null,
        revokedAt: null,
        revokedByAdminUserId: null,
        notes: 'Version-scoped review',
      },
    ]);
    mockedFaculty.listAiJobsByVersion.mockResolvedValue([
      jobPdfSummary,
      jobTextSummary,
      jobPptxSummary,
      jobPptSummary,
    ]);
    mockedFaculty.getAiJob.mockResolvedValue(jobPdfDetail);
    mockedFaculty.listAiProposalHistory.mockResolvedValue([
      {
        id: 'hist-1',
        proposalId: sampleProposalsJob1[0].id,
        previousStatus: 'PENDING',
        newStatus: 'FACULTY_EDITED',
        reviewerUserId: FACULTY_USER_ID,
        reviewerRole: 'FACULTY',
        reviewNotes: 'Added comparison objective',
        reviewedAt: '2026-02-02T10:03:00Z',
      },
      {
        id: 'hist-2',
        proposalId: sampleProposalsJob1[0].id,
        previousStatus: 'FACULTY_EDITED',
        newStatus: 'ACCEPTED',
        reviewerUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
        reviewerRole: 'ADMIN',
        reviewNotes: 'Confirmed by Admin',
        reviewedAt: '2026-02-02T10:10:00Z',
      },
    ]);
  });

  it('shows honest empty state when Faculty has no active DRAFT permissions and preserves existing tabs', async () => {
    const user = userEvent.setup();
    mockedFaculty.listMyEditPermissions.mockResolvedValue([]);

    renderFacultyPage();

    await waitFor(() => {
      expect(screen.getByRole('tab', { name: /AI Proposal Review/i })).toBeInTheDocument();
    });

    // Existing Faculty tabs remain present and functional
    expect(
      screen.getByRole('tab', { name: /Published Catalog & My Offerings/i }),
    ).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Offering Progress \(UUID-Only\)/i })).toBeInTheDocument();
    expect(screen.getByRole('tab', { name: /Permitted Draft Studio/i })).toBeInTheDocument();

    await user.click(screen.getByRole('tab', { name: /AI Proposal Review/i }));

    await waitFor(() => {
      expect(
        screen.getByRole('heading', { name: /No active DRAFT course-edit permissions/i }),
      ).toBeInTheDocument();
    });
    expect(
      screen.getByText(/Ordinary published-course offering assignments do not grant DRAFT AI/i),
    ).toBeInTheDocument();
    expect(mockedFaculty.listAiJobsByVersion).not.toHaveBeenCalled();
  }, 15_000);

  it('shows loading state and empty job list when permitted DRAFT versions have no AI jobs', async () => {
    let resolvePerms: ((val: Awaited<ReturnType<typeof facultyControlPlaneService.listMyEditPermissions>>) => void) | undefined;
    mockedFaculty.listMyEditPermissions.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolvePerms = resolve;
        }),
    );
    mockedFaculty.listAiJobsByVersion.mockResolvedValue([]);

    renderWorkspace();

    expect(
      screen.getByText(/Checking DRAFT edit permissions and AI generation jobs/i),
    ).toBeInTheDocument();

    resolvePerms?.([
      {
        id: 'perm-1',
        courseId: COURSE_ID,
        courseVersionId: null,
        facultyUserId: FACULTY_USER_ID,
        grantedByAdminUserId: 'aaaaaaaa-0000-0000-0000-000000000001',
        status: 'ACTIVE',
        grantedAt: '2026-02-01T00:00:00Z',
        expiresAt: null,
        revokedAt: null,
        revokedByAdminUserId: null,
        notes: null,
      },
    ]);

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: /No AI generation jobs yet/i })).toBeInTheDocument();
    });
  });

  it('displays all four source types, metadata card, PDF/PPTX provenance, and all four proposal previews while hiding hidden test content', async () => {
    const user = userEvent.setup();
    renderWorkspace();

    // Job list displays all 4 source types and filenames without raw sourceText
    await waitFor(() => {
      expect(screen.getByText(/Permitted DRAFT AI Generation Jobs \(4\)/i)).toBeInTheDocument();
    });
    const jobListRegion = screen.getByRole('region', { name: /AI generation job list/i });
    expect(within(jobListRegion).getByText('PDF_UPLOAD')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('SYLLABUS_TEXT')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('PPTX_UPLOAD')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('PPT_UPLOAD')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('distributed-consensus-syllabus.pdf')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('week-3-raft.pptx')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('legacy-paxos.ppt')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('Total: 4')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('Pending: 3')).toBeInTheDocument();
    expect(within(jobListRegion).getByText('Reviewed: 1')).toBeInTheDocument();
    expect(
      within(jobListRegion).queryByText(/RAW_SECRET_SYLLABUS_TEXT/i),
    ).not.toBeInTheDocument();

    // AiJobMetadataCard shows truncated SHA-256 + readable Page and Slide references
    const metadataCard = screen.getByLabelText(/AI job source metadata and provenance/i);
    expect(within(metadataCard).getByText('0123456789ab…89abcdef')).toBeInTheDocument();
    expect(within(metadataCard).getAllByText('Page 1').length).toBeGreaterThan(0);
    expect(within(metadataCard).getByText('Slide 2')).toBeInTheDocument();
    expect(within(metadataCard).getByText('Slide 4')).toBeInTheDocument();

    // Refresh button triggers reload
    await user.click(screen.getByRole('button', { name: /Refresh Jobs/i }));
    await waitFor(() => {
      expect(mockedFaculty.listAiJobsByVersion.mock.calls.length).toBeGreaterThanOrEqual(2);
    });

    // Proposal #1 CHAPTER_OUTLINE preview + review history without email PII
    const chPreview = screen.getByLabelText('Proposal preview');
    expect(within(chPreview).getByText(/Chapter 1: Leader Election & Raft/i)).toBeInTheDocument();
    expect(within(chPreview).getByText(/Fault-tolerant log replication/i)).toBeInTheDocument();
    expect(within(chPreview).getByText(/Explain term numbers/i)).toBeInTheDocument();
    expect(within(chPreview).getByText(/Log matching property/i)).toBeInTheDocument();
    expect(screen.getByText(/Added comparison objective/i)).toBeInTheDocument();
    expect(screen.getByText(/Confirmed by Admin/i)).toBeInTheDocument();
    expect(screen.queryByText(/@university\.edu/i)).not.toBeInTheDocument();

    // Proposal #2 LESSON_OUTLINE preview
    await user.click(screen.getByRole('button', { name: /#2 Lesson Outline/i }));
    const lessonPreview = screen.getByLabelText('Proposal preview');
    expect(within(lessonPreview).getByText('Split Votes & Randomized Timeouts')).toBeInTheDocument();
    expect(within(lessonPreview).getByText(/Ongaro Raft Paper/i)).toBeInTheDocument();
    expect(within(lessonPreview).getByText('https://raft.github.io/raft.pdf')).toBeInTheDocument();

    // Proposal #3 MCQ_QUESTION preview
    await user.click(screen.getByRole('button', { name: /#3 MCQ Assessment Question/i }));
    const mcqPreview = screen.getByLabelText('Proposal preview');
    expect(within(mcqPreview).getByText('Which guarantees uphold Raft safety?')).toBeInTheDocument();
    expect(within(mcqPreview).getByText('Partial credit: Enabled')).toBeInTheDocument();
    expect(within(mcqPreview).getAllByText('Correct Answer').length).toBe(2);
    expect(within(mcqPreview).getByText(/Standard Raft assumes crash-recovery/i)).toBeInTheDocument();

    // Proposal #4 CODING_PROBLEM preview: Java 21 starter, public cases, hidden count ONLY
    await user.click(screen.getByRole('button', { name: /#4 Java 21 Coding Problem/i }));
    const codingPreview = screen.getByLabelText('Proposal preview');
    expect(within(codingPreview).getByText('Java 21 Starter Code')).toBeInTheDocument();
    expect(within(codingPreview).getByText(/public class Main/i)).toBeInTheDocument();
    expect(within(codingPreview).getByText(/O\(1\) time complexity/i)).toBeInTheDocument();
    expect(within(codingPreview).getByText(/Public Case #1/i)).toBeInTheDocument();
    expect(within(codingPreview).getByText('2 hidden test cases')).toBeInTheDocument();
    expect(within(codingPreview).queryByText(/HIDDEN_SECRET_INPUT_99/i)).not.toBeInTheDocument();
    expect(within(codingPreview).queryByText(/HIDDEN_SECRET_OUTPUT_50/i)).not.toBeInTheDocument();
  }, 20_000);

  it('validates JSON locally, confirms Accept/Edit/Reject, prevents duplicate submits, and submits review notes', async () => {
    const user = userEvent.setup();
    let resolveReview: ((val: AiProposalResponse) => void) | undefined;
    mockedFaculty.reviewAiProposal.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveReview = resolve;
        }),
    );

    renderWorkspace();

    await waitFor(() => {
      expect(screen.getByLabelText(/Structured Proposal JSON/i)).toBeInTheDocument();
    });

    const jsonBox = screen.getByLabelText(/Structured Proposal JSON/i);
    fireEvent.change(jsonBox, { target: { value: 'not valid json' } });
    await user.click(screen.getByRole('button', { name: /Save Edit \(Faculty Stage\)/i }));

    expect(screen.getByText(/Invalid JSON syntax:/i)).toBeInTheDocument();
    expect(mockedFaculty.reviewAiProposal).not.toHaveBeenCalled();

    // Valid edit + review notes -> confirmation dialog -> pending state disables duplicate submits
    const editedPayload = JSON.stringify({
      title: 'Leader Election & Raft Revised',
      chapterOrder: 1,
      summary: 'Updated quorum summary',
      learningObjectives: ['Verify term invariants'],
    });
    fireEvent.change(jsonBox, { target: { value: editedPayload } });

    const notesBox = screen.getByLabelText(/Faculty Review Notes/i);
    fireEvent.change(notesBox, { target: { value: 'Tightened scope for lecture 1' } });

    await user.click(screen.getByRole('button', { name: /Save Edit \(Faculty Stage\)/i }));

    const dialog = screen.getByRole('dialog');
    expect(within(dialog).getByText(/Save Edited AI Proposal for Admin Review/i)).toBeInTheDocument();
    expect(within(dialog).getByText('Tightened scope for lecture 1')).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: /Submit FACULTY_EDITED/i }));

    await waitFor(() => {
      expect(mockedFaculty.reviewAiProposal).toHaveBeenCalledWith(
        sampleProposalsJob1[0].id,
        expect.objectContaining({
          decision: 'FACULTY_EDITED',
          editedPayloadJson: editedPayload,
          reviewNotes: 'Tightened scope for lecture 1',
          expectedUpdatedAt: sampleProposalsJob1[0].updatedAt,
        }),
      );
      expect(within(dialog).getByRole('button', { name: /Processing.../i })).toBeDisabled();
    });

    resolveReview?.({
      ...sampleProposalsJob1[0],
      editedPayloadJson: editedPayload,
      reviewStatus: 'FACULTY_EDITED',
      updatedAt: '2026-02-02T11:00:00Z',
    });

    await waitFor(() => {
      expect(screen.getByText(/Proposal FACULTY_EDITED/i)).toBeInTheDocument();
    });
  }, 15_000);

  it('confirms FACULTY_ACCEPTED and FACULTY_REJECTED actions and surfaces backend validation errors', async () => {
    const user = userEvent.setup();
    renderWorkspace();

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Reject \(Faculty Stage\)/i })).toBeInTheDocument();
    });

    // Reject confirmation explicitly explains Admin final resolution
    mockedFaculty.reviewAiProposal.mockResolvedValueOnce({
      ...sampleProposalsJob1[0],
      reviewStatus: 'FACULTY_REJECTED',
      updatedAt: '2026-02-02T11:05:00Z',
    });
    await user.click(screen.getByRole('button', { name: /Reject \(Faculty Stage\)/i }));
    const rejectDialog = screen.getByRole('dialog');
    expect(
      within(rejectDialog).getByText(/Admin will inspect your feedback and perform final resolution/i),
    ).toBeInTheDocument();
    await user.click(within(rejectDialog).getByRole('button', { name: /Submit FACULTY_REJECTED/i }));

    await waitFor(() => {
      expect(mockedFaculty.reviewAiProposal).toHaveBeenCalledWith(
        sampleProposalsJob1[0].id,
        expect.objectContaining({ decision: 'FACULTY_REJECTED' }),
      );
      expect(screen.getByText(/Proposal FACULTY_REJECTED/i)).toBeInTheDocument();
    });

    // Backend 400 validation error displays cleanly
    mockedFaculty.reviewAiProposal.mockRejectedValueOnce(
      new ApiClientError({
        status: 400,
        errorCode: 'VALIDATION_ERROR',
        message: 'Chapter order must be between 1 and 500.',
      }),
    );
    await user.click(screen.getByRole('button', { name: /Accept \(Faculty Stage\)/i }));
    const acceptDialog = screen.getByRole('dialog');
    await user.click(within(acceptDialog).getByRole('button', { name: /Submit FACULTY_ACCEPTED/i }));

    await waitFor(() => {
      expect(screen.getByText(/Chapter order must be between 1 and 500\./i)).toBeInTheDocument();
    });
  }, 15_000);

  it('handles HTTP 409 stale conflicts by refreshing without overwriting and handles 403/404 safely', async () => {
    const user = userEvent.setup();
    const newerProposal: AiProposalResponse = {
      ...sampleProposalsJob1[0],
      editedPayloadJson: '{"title":"Newer Version From Admin/Peer","chapterOrder":1,"summary":"Fresh","learningObjectives":["Fresh"]}',
      reviewStatus: 'FACULTY_ACCEPTED',
      updatedAt: '2026-02-02T12:00:00Z',
    };

    mockedFaculty.reviewAiProposal.mockRejectedValueOnce(
      new ApiClientError({
        status: 409,
        errorCode: 'STATE_CONFLICT',
        message: 'AI proposal was modified concurrently; refresh and retry.',
      }),
    );

    renderWorkspace();

    await waitFor(() => {
      expect(screen.getByRole('button', { name: /Accept \(Faculty Stage\)/i })).toBeInTheDocument();
    });

    // Switch refreshed detail to newerProposal before 409 triggers refetch
    mockedFaculty.getAiJob.mockResolvedValueOnce({
      ...jobPdfDetail,
      proposals: [newerProposal, ...sampleProposalsJob1.slice(1)],
    });

    await user.click(screen.getByRole('button', { name: /Accept \(Faculty Stage\)/i }));
    const confirm409Dialog = screen.getByRole('dialog');
    await user.click(within(confirm409Dialog).getByRole('button', { name: /Submit FACULTY_ACCEPTED/i }));

    await waitFor(
      () => {
        expect(
          screen.getByText(/Proposal Changed Since You Opened It \(HTTP 409\)/i),
        ).toBeInTheDocument();
      },
      { timeout: 5000 },
    );
    expect(mockedFaculty.listAiProposalHistory.mock.calls.length).toBeGreaterThanOrEqual(2);
    expect(
      within(screen.getByLabelText('Proposal preview')).getByText(/Newer Version From Admin\/Peer/i),
    ).toBeInTheDocument();

    // HTTP 403 error hides restricted details cleanly
    mockedFaculty.reviewAiProposal.mockRejectedValueOnce(
      new ApiClientError({
        status: 403,
        errorCode: 'ACCESS_DENIED',
        message: 'Restricted course CS-999 Secret',
      }),
    );
    await user.click(screen.getByRole('button', { name: /Accept \(Faculty Stage\)/i }));
    const confirm403Dialog = screen.getByRole('dialog');
    await user.click(within(confirm403Dialog).getByRole('button', { name: /Submit FACULTY_ACCEPTED/i }));

    await waitFor(
      () => {
        expect(
          screen.getByText(/Access is denied or this AI review resource is unavailable/i),
        ).toBeInTheDocument();
      },
      { timeout: 5000 },
    );
    expect(screen.queryByText(/CS-999 Secret/i)).not.toBeInTheDocument();

    // HTTP 404 error fails closed cleanly
    mockedFaculty.reviewAiProposal.mockRejectedValueOnce(
      new ApiClientError({
        status: 404,
        errorCode: 'NOT_FOUND',
        message: 'Hidden internal table details',
      }),
    );
    await user.click(screen.getByRole('button', { name: /Accept \(Faculty Stage\)/i }));
    const confirm404Dialog = screen.getByRole('dialog');
    await user.click(within(confirm404Dialog).getByRole('button', { name: /Submit FACULTY_ACCEPTED/i }));

    await waitFor(
      () => {
        expect(screen.queryByText(/Hidden internal table details/i)).not.toBeInTheDocument();
        expect(
          screen.getByText(/Access is denied or this AI review resource is unavailable/i),
        ).toBeInTheDocument();
      },
      { timeout: 5000 },
    );
  }, 15_000);

  it('validates regeneration reason and submits request-only Admin regeneration without triggering Gemini', async () => {
    const user = userEvent.setup();
    mockedFaculty.requestAiRegeneration.mockResolvedValue({
      jobId: jobPdfSummary.id,
      courseVersionId: DRAFT_VERSION_ID,
      targetProposalId: sampleProposalsJob1[3].id,
      requestedByUserId: FACULTY_USER_ID,
      requestedByRole: 'FACULTY',
      reason: 'Include edge case for N=1',
      requestedAt: '2026-02-02T12:15:00Z',
    });

    renderWorkspace();

    await waitFor(() => {
      expect(screen.getByLabelText(/Reason for Regeneration/i)).toBeInTheDocument();
    });

    expect(
      screen.getByText(/Faculty cannot trigger Gemini generation directly/i),
    ).toBeInTheDocument();

    await user.click(
      screen.getByRole('button', { name: /Send Regeneration Request to Admin/i }),
    );
    expect(
      screen.getByText(/Please provide a reason explaining what Admin should regenerate/i),
    ).toBeInTheDocument();
    expect(mockedFaculty.requestAiRegeneration).not.toHaveBeenCalled();

    await user.click(screen.getByLabelText(/Reason for Regeneration/i));
    await user.paste('Include edge case for N=1');
    await user.selectOptions(
      screen.getByLabelText(/Target Scope/i),
      sampleProposalsJob1[3].id,
    );
    await user.click(
      screen.getByRole('button', { name: /Send Regeneration Request to Admin/i }),
    );

    await waitFor(() => {
      expect(mockedFaculty.requestAiRegeneration).toHaveBeenCalledWith(jobPdfSummary.id, {
        reason: 'Include edge case for N=1',
        targetProposalId: sampleProposalsJob1[3].id,
      });
      expect(screen.getByText(/Regeneration Request Sent to Admin/i)).toBeInTheDocument();
    });
  }, 15_000);
});
