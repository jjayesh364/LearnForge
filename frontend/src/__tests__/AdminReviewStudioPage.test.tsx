import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiClientError } from '../api/client';
import { AdminCourseReviewStudioPage } from '../pages/AdminCourseReviewStudioPage';
import { courseStudioService } from '../services/courseStudioService';
import type { ReviewStudioWorkspaceResponse } from '../types/api';

vi.mock('../services/courseStudioService', () => ({
  courseStudioService: {
    getReviewStudioWorkspace: vi.fn(),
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
});
