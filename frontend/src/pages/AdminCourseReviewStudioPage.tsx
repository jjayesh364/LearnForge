import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  BookOpen,
  CheckCircle2,
  ChevronDown,
  ChevronUp,
  Clock,
  RefreshCw,
  Save,
  ShieldCheck,
  Sparkles,
} from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { ReviewChapterContentSections } from '../components/studio/ReviewChapterContentSections';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { Drawer } from '../components/ui/Drawer';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { MetricCard } from '../components/ui/MetricCard';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { courseStudioService } from '../services/courseStudioService';
import type {
  ReviewStudioChapterDto,
  ReviewStudioWorkspaceResponse,
  SaveFullMcqQuestionRequest,
  SaveMaterialMetadataRequest,
  UpdateAssessmentReviewRequest,
  UpdateChapterReviewRequest,
  UpdateLessonReviewRequest,
} from '../types/api';

interface ChapterDraftEdit {
  title: string;
  summary: string;
  objectivesText: string;
  topicsText: string;
  estimatedMinutes: string;
  reviewNotes: string;
  dirty: boolean;
}

function statusMeta(status: string) {
  switch (status) {
    case 'APPROVED':
      return { label: 'Approved', tone: 'success' as const };
    case 'REVIEWED':
      return { label: 'Reviewed', tone: 'lavender' as const };
    case 'CHANGES_REQUIRED':
      return { label: 'Changes Required', tone: 'danger' as const };
    default:
      return { label: 'Pending Review', tone: 'mustard' as const };
  }
}

function toDraftEdit(ch: ReviewStudioChapterDto): ChapterDraftEdit {
  return {
    title: ch.title,
    summary: ch.summary ?? '',
    objectivesText: ch.learningObjectives.join('\n'),
    topicsText: ch.topicsCovered.join(', '),
    estimatedMinutes: ch.estimatedLearningMinutes != null ? String(ch.estimatedLearningMinutes) : '90',
    reviewNotes: ch.reviewNotes ?? '',
    dirty: false,
  };
}

export function AdminCourseReviewStudioPage() {
  const { courseId = '', versionId = '' } = useParams();
  const queryClient = useQueryClient();

  const [selectedChapterId, setSelectedChapterId] = useState<string>('');
  const [chapterDrawerOpen, setChapterDrawerOpen] = useState(false);
  const [pendingChapterId, setPendingChapterId] = useState<string | null>(null);
  const [reviewActionsOpen, setReviewActionsOpen] = useState(true);
  const [chapterDraftsById, setChapterDraftsById] = useState<Record<string, ChapterDraftEdit>>({});
  const [regenFeedback, setRegenFeedback] = useState('');
  const [confirmPublishOpen, setConfirmPublishOpen] = useState(false);
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  useEffect(() => {
    document.title = 'Course Review Studio | University Assessment Platform';
  }, []);

  const workspaceQuery = useQuery({
    queryKey: ['admin', 'review-studio', versionId],
    enabled: Boolean(versionId),
    queryFn: () => courseStudioService.getReviewStudioWorkspace(versionId),
    refetchInterval: (query) => {
      const data = query.state.data;
      if (!data) return false;
      const anyQueued = data.chapters.some((ch) =>
        ch.assessments.some(
          (a) => a.assessmentType === 'CODING' && a.codingProblem?.validationStatus === 'QUEUED',
        ),
      );
      return anyQueued ? 2000 : false;
    },
  });

  const workspace: ReviewStudioWorkspaceResponse | undefined = workspaceQuery.data;
  const chapters = workspace?.chapters ?? [];

  const activeChapter = useMemo(() => {
    if (selectedChapterId && chapters.some((c) => c.id === selectedChapterId)) {
      return chapters.find((c) => c.id === selectedChapterId)!;
    }
    return chapters[0] ?? null;
  }, [chapters, selectedChapterId]);

  const activeChapterIndex = useMemo(
    () => (activeChapter ? chapters.findIndex((c) => c.id === activeChapter.id) : -1),
    [chapters, activeChapter],
  );
  const previousChapter = activeChapterIndex > 0 ? chapters[activeChapterIndex - 1] : null;
  const nextChapter =
    activeChapterIndex >= 0 && activeChapterIndex < chapters.length - 1
      ? chapters[activeChapterIndex + 1]
      : null;

  const activeDraft: ChapterDraftEdit | null = useMemo(() => {
    if (!activeChapter) return null;
    return chapterDraftsById[activeChapter.id] ?? toDraftEdit(activeChapter);
  }, [activeChapter, chapterDraftsById]);

  const navigateToChapter = (targetChapterId: string) => {
    if (!targetChapterId || targetChapterId === activeChapter?.id) {
      setChapterDrawerOpen(false);
      return;
    }
    setChapterDrawerOpen(false);
    if (activeDraft?.dirty) {
      setPendingChapterId(targetChapterId);
      return;
    }
    setSelectedChapterId(targetChapterId);
  };

  const updateActiveDraft = (patch: Partial<ChapterDraftEdit>) => {
    if (!activeChapter || !activeDraft) return;
    setChapterDraftsById((prev) => ({
      ...prev,
      [activeChapter.id]: {
        ...activeDraft,
        ...patch,
        dirty: true,
      },
    }));
  };

  const refreshWorkspace = async () => {
    await queryClient.invalidateQueries({ queryKey: ['admin', 'review-studio', versionId] });
  };

  const handleError = (err: unknown, fallback: string) => {
    setFeedback({
      variant: 'error',
      message: err instanceof ApiClientError ? err.message : fallback,
    });
  };

  const saveChapterMutation = useMutation({
    mutationFn: ({ chapterId, payload }: { chapterId: string; payload: UpdateChapterReviewRequest }) =>
      courseStudioService.saveChapterReview(chapterId, payload),
    onSuccess: async (updated) => {
      setChapterDraftsById((prev) => {
        const next = { ...prev };
        delete next[updated.id];
        return next;
      });
      setFeedback({
        variant: 'success',
        message: `Chapter ${updated.chapterOrder} saved (${statusMeta(updated.reviewStatus).label}).`,
      });
      await refreshWorkspace();
    },
    onError: (err) => handleError(err, 'Unable to save chapter review.'),
  });

  const regenerateChapterMutation = useMutation({
    mutationFn: ({ chapterId, notes }: { chapterId: string; notes?: string }) =>
      courseStudioService.regenerateChapter(chapterId, notes),
    onSuccess: async () => {
      setRegenFeedback('');
      setFeedback({
        variant: 'success',
        message: 'Chapter content regenerated. Review lessons, quiz, and coding lab before approval.',
      });
      await refreshWorkspace();
    },
    onError: (err) => handleError(err, 'Unable to regenerate chapter.'),
  });

  const publishMutation = useMutation({
    mutationFn: () => courseStudioService.publishReviewedCourse(versionId),
    onSuccess: async (published) => {
      setConfirmPublishOpen(false);
      setFeedback({
        variant: 'success',
        message: `Published immutable course version v${published.versionNumber}. Faculty can now deliver this course.`,
      });
      await refreshWorkspace();
      await queryClient.invalidateQueries({ queryKey: ['admin', 'courses'] });
    },
    onError: (err) => {
      setConfirmPublishOpen(false);
      handleError(err, 'Unable to publish course version.');
    },
  });

  const isActionBusy =
    saveChapterMutation.isPending || regenerateChapterMutation.isPending || publishMutation.isPending;

  const buildChapterReviewPayload = (
    overrideStatus?: 'PENDING_REVIEW' | 'REVIEWED' | 'CHANGES_REQUIRED' | 'APPROVED',
  ): UpdateChapterReviewRequest => {
    const ch = activeChapter!;
    const d = activeDraft!;
    const est = Number.parseInt(d.estimatedMinutes, 10);
    return {
      title: d.title,
      summary: d.summary,
      learningObjectives: d.objectivesText
        .split('\n')
        .map((s) => s.trim())
        .filter(Boolean),
      topicsCovered: d.topicsText
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean),
      estimatedLearningMinutes: Number.isFinite(est) && est > 0 ? est : 90,
      reviewStatus: overrideStatus ?? ch.reviewStatus,
      reviewNotes: d.reviewNotes.trim() || undefined,
    };
  };

  if (workspaceQuery.isLoading) {
    return <LoadingState label="Loading Course Review Studio..." />;
  }

  if (workspaceQuery.isError || !workspace) {
    const err = workspaceQuery.error;
    const errorMessage =
      err instanceof ApiClientError
        ? `Unable to load Course Review Studio (${err.status}${err.errorCode ? ` · ${err.errorCode}` : ''}): ${err.message}`
        : err instanceof Error && err.message
          ? `Unable to load Course Review Studio: ${err.message}`
          : 'Unable to load Course Review Studio.';

    return (
      <ErrorState
        message={errorMessage}
        action={
          <div className="flex flex-wrap items-center gap-3">
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void workspaceQuery.refetch()}
              disabled={workspaceQuery.isFetching}
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              Retry
            </Button>
            <Link to="/admin/courses" className="text-sm font-semibold text-lavender-deep underline">
              Return to Master Courses
            </Link>
          </div>
        }
      />
    );
  }

  const { course, version, summary, checklist } = workspace;

  const sidebarList = (
    <div className="space-y-3">
      <div>
        <p className="font-mono text-[11px] font-bold uppercase text-lavender-deep">{course.code}</p>
        <h2 className="font-display text-lg font-bold text-charcoal">{course.title}</h2>
        <p className="mt-1 font-mono text-xs text-charcoal-muted">
          Course Review Progress: {summary.chaptersApproved}/{summary.chaptersTotal} approved
        </p>
        <div className="mt-2 h-2 w-full overflow-hidden rounded-pill bg-sand">
          <div
            className="h-full bg-lavender transition-all"
            style={{
              width: `${
                summary.chaptersTotal > 0
                  ? Math.round((summary.chaptersApproved / summary.chaptersTotal) * 100)
                  : 0
              }%`,
            }}
          />
        </div>
      </div>

      <ul className="space-y-1.5" aria-label="Course chapter navigation">
        {chapters.map((ch) => {
          const isSelected = activeChapter?.id === ch.id;
          const meta = statusMeta(ch.reviewStatus);
          const hasDirty = Boolean(chapterDraftsById[ch.id]?.dirty);
          return (
            <li key={ch.id}>
              <button
                type="button"
                onClick={() => navigateToChapter(ch.id)}
                className={`w-full rounded-control border px-3 py-2.5 text-left transition ${
                  isSelected
                    ? 'border-charcoal bg-mustard-tint text-charcoal shadow-editorial-sm'
                    : 'border-sand-line bg-cream text-charcoal hover:bg-sand-soft'
                }`}
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-[11px] font-bold text-charcoal-muted">
                    Chapter {ch.chapterOrder}
                  </span>
                  <div className="flex items-center gap-1">
                    {hasDirty ? <StatusPill label="Unsaved" tone="mustard" /> : null}
                    <StatusPill label={meta.label} tone={meta.tone} />
                  </div>
                </div>
                <p className="mt-1 line-clamp-2 text-xs font-semibold text-charcoal">{ch.title}</p>
              </button>
            </li>
          );
        })}
      </ul>
    </div>
  );

  return (
    <div className="space-y-6">
      <PageHeader
        title={`Course Review Studio — ${course.title}`}
        description={`Review, refine, validate with Java 21 execution worker, and approve every chapter before publishing ${course.code} v${version.versionNumber}.`}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => setChapterDrawerOpen(true)}
            >
              <BookOpen className="h-4 w-4" aria-hidden="true" />
              Chapters ({chapters.length})
            </Button>
            <Link
              to={`/admin/courses/${courseId}/generate`}
              className="inline-flex items-center gap-1.5 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal hover:bg-sand-soft"
            >
              <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
              New AI Generation
            </Link>
            <Link
              to="/admin/courses"
              className="inline-flex items-center gap-1.5 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal hover:bg-sand-soft"
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to Courses
            </Link>
          </div>
        }
      />

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      {/* Course-Wide Summary Dashboard */}
      <section aria-label="Course-wide review summary" className="space-y-4">
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
          <MetricCard
            label="Generated Content"
            value={`${summary.chaptersTotal} Ch`}
            hint={`${summary.lessonsTotal} lessons · ${summary.materialsTotal} materials`}
          />
          <MetricCard
            label="Assessments Built"
            value={`${summary.mcqQuestionsTotal} MCQs`}
            hint={`${summary.quizzesTotal} quizzes · ${summary.codingTotal} coding labs`}
          />
          <MetricCard
            label="Chapters Reviewed"
            value={`${summary.chaptersReviewed}/${summary.chaptersTotal}`}
            hint={`${summary.chaptersApproved}/${summary.chaptersTotal} approved`}
          />
          <MetricCard
            label="Lessons & Quizzes"
            value={`${summary.lessonsApproved}/${summary.lessonsTotal}`}
            hint={`Quizzes approved: ${summary.quizzesApproved}/${summary.quizzesTotal}`}
          />
          <MetricCard
            label="Worker Validated"
            value={`${summary.codingValidated}/${summary.codingTotal}`}
            hint={`Coding approved: ${summary.codingApproved}/${summary.codingTotal}`}
          />
        </div>

        {/* Publication Governance Checklist */}
        <Card>
          <CardHeader>
            <div className="flex flex-wrap items-center justify-between gap-3">
              <div>
                <CardTitle>Publication Governance Checklist (Version v{version.versionNumber})</CardTitle>
                <CardDescription>
                  Publishing creates an immutable university course version. Every chapter, lesson, quiz, and
                  Java 21 coding assessment must be explicitly approved and validated first.
                </CardDescription>
              </div>
              <div className="flex items-center gap-2">
                <StatusPill
                  label={version.status}
                  tone={version.status === 'PUBLISHED' ? 'success' : 'mustard'}
                  withDot
                />
                {version.status === 'DRAFT' ? (
                  <Button
                    type="button"
                    disabled={!checklist.canPublish || isActionBusy}
                    onClick={() => setConfirmPublishOpen(true)}
                  >
                    <ShieldCheck className="h-4 w-4" aria-hidden="true" />
                    Publish Course
                  </Button>
                ) : null}
              </div>
            </div>
          </CardHeader>
          <CardContent className="space-y-3">
            <div className="grid gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
              {checklist.checks.map((chk) => (
                <div
                  key={chk.key}
                  className={`rounded-control border p-3 text-xs ${
                    chk.satisfied
                      ? 'border-semantic-success/40 bg-semantic-success/10'
                      : 'border-sand-line bg-sand-soft'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-semibold text-charcoal">{chk.label}</span>
                    <StatusPill
                      label={chk.satisfied ? 'Ready' : 'Pending'}
                      tone={chk.satisfied ? 'success' : 'mustard'}
                    />
                  </div>
                  <p className="mt-1 text-charcoal-muted">{chk.detail}</p>
                </div>
              ))}
            </div>

            {checklist.warnings.length > 0 ? (
              <AlertBanner
                variant="info"
                title="Verification Advisories"
                message={checklist.warnings.join(' | ')}
              />
            ) : null}
          </CardContent>
        </Card>
      </section>

      {/* Spacious Full-Width Vertical Chapter Review Workspace */}
      {!activeChapter || !activeDraft ? (
        <AlertBanner variant="error" message="No chapters exist in this draft version." />
      ) : (
        <div className="w-full min-w-0 space-y-6">
          {/* 1. Course & Chapter Header */}
          <Card>
            <CardHeader>
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="min-w-0">
                  <div className="flex flex-wrap items-center gap-2">
                    <p className="font-mono text-xs font-bold uppercase text-lavender-deep">
                      Chapter {activeChapter.chapterOrder} of {chapters.length}
                    </p>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => setChapterDrawerOpen(true)}
                    >
                      <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
                      Switch Chapter
                    </Button>
                  </div>
                  <CardTitle className="mt-1">{activeDraft.title}</CardTitle>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  {activeDraft.dirty ? <StatusPill label="Unsaved Header Edits" tone="mustard" /> : null}
                  <StatusPill
                    label={statusMeta(activeChapter.reviewStatus).label}
                    tone={statusMeta(activeChapter.reviewStatus).tone}
                    withDot
                  />
                  {activeChapter.estimatedLearningMinutes ? (
                    <span className="inline-flex items-center gap-1 font-mono text-xs text-charcoal-muted">
                      <Clock className="h-3.5 w-3.5" aria-hidden="true" />
                      {activeChapter.estimatedLearningMinutes}m
                    </span>
                  ) : null}
                </div>
              </div>
            </CardHeader>

            {/* Compact Full-Width Previous / Next Chapter Navigation Bar */}
            <nav
              aria-label="Chapter sequence navigation"
              className="flex flex-col gap-2 border-y border-sand-line bg-sand-soft/60 px-6 py-3 sm:flex-row sm:items-center sm:justify-between"
            >
              <Button
                type="button"
                variant="outline"
                size="sm"
                disabled={!previousChapter}
                onClick={() => previousChapter && navigateToChapter(previousChapter.id)}
                className="min-w-0 justify-start sm:max-w-[48%]"
              >
                <ArrowLeft className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                <span className="truncate">
                  {previousChapter
                    ? `Previous: Chapter ${previousChapter.chapterOrder} — ${previousChapter.title}`
                    : 'Previous Chapter'}
                </span>
              </Button>
              <Button
                type="button"
                variant="mustard"
                size="sm"
                disabled={!nextChapter}
                onClick={() => nextChapter && navigateToChapter(nextChapter.id)}
                className="min-w-0 justify-end sm:max-w-[48%]"
              >
                <span className="truncate">
                  {nextChapter
                    ? `Next: Chapter ${nextChapter.chapterOrder} — ${nextChapter.title}`
                    : 'Next Chapter'}
                </span>
                <ArrowRight className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              </Button>
            </nav>

            <CardContent className="space-y-3 pt-4">
                <div className="grid gap-3 sm:grid-cols-3">
                  <div className="sm:col-span-2">
                    <label
                      htmlFor={`ch-title-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Chapter Title
                    </label>
                    <input
                      id={`ch-title-${activeChapter.id}`}
                      value={activeDraft.title}
                      onChange={(e) => updateActiveDraft({ title: e.target.value })}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                    />
                  </div>
                  <div>
                    <label
                      htmlFor={`ch-time-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Estimated Time (Minutes)
                    </label>
                    <div className="relative mt-1">
                      <input
                        id={`ch-time-${activeChapter.id}`}
                        type="number"
                        min={1}
                        max={10000}
                        value={activeDraft.estimatedMinutes}
                        onChange={(e) => updateActiveDraft({ estimatedMinutes: e.target.value })}
                        className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                      />
                    </div>
                  </div>
                </div>

                <div>
                  <label
                    htmlFor={`ch-summary-${activeChapter.id}`}
                    className="block text-xs font-semibold text-charcoal"
                  >
                    Chapter Summary
                  </label>
                  <textarea
                    id={`ch-summary-${activeChapter.id}`}
                    rows={3}
                    value={activeDraft.summary}
                    onChange={(e) => updateActiveDraft({ summary: e.target.value })}
                    className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs text-charcoal"
                  />
                </div>

                <div className="grid gap-3 sm:grid-cols-2">
                  <div>
                    <label
                      htmlFor={`ch-obj-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Learning Objectives (One per line)
                    </label>
                    <textarea
                      id={`ch-obj-${activeChapter.id}`}
                      rows={3}
                      value={activeDraft.objectivesText}
                      onChange={(e) => updateActiveDraft({ objectivesText: e.target.value })}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs text-charcoal"
                    />
                  </div>
                  <div>
                    <label
                      htmlFor={`ch-topics-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Topics Covered (Comma-separated)
                    </label>
                    <textarea
                      id={`ch-topics-${activeChapter.id}`}
                      rows={3}
                      value={activeDraft.topicsText}
                      onChange={(e) => updateActiveDraft({ topicsText: e.target.value })}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs text-charcoal"
                    />
                  </div>
                </div>
              </CardContent>
            </Card>

            <ReviewChapterContentSections
              chapter={activeChapter}
              isBusy={isActionBusy}
              onSaveLesson={async (lessonId: string, payload: UpdateLessonReviewRequest) => {
                try {
                  await courseStudioService.saveLessonReview(lessonId, payload);
                  setFeedback({ variant: 'success', message: 'Lesson review saved.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to save lesson.');
                }
              }}
              onAddMaterial={async (lessonId: string, payload: SaveMaterialMetadataRequest) => {
                try {
                  await courseStudioService.addReviewMaterial(lessonId, payload);
                  setFeedback({ variant: 'success', message: 'Added learning material reference.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to add material.');
                }
              }}
              onUpdateMaterial={async (materialId: string, payload: SaveMaterialMetadataRequest) => {
                try {
                  await courseStudioService.updateReviewMaterial(materialId, payload);
                  setFeedback({ variant: 'success', message: 'Updated learning material metadata.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to update material.');
                }
              }}
              onDeleteMaterial={async (materialId: string) => {
                try {
                  await courseStudioService.deleteMaterial(materialId);
                  setFeedback({ variant: 'success', message: 'Removed learning material reference.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to delete material.');
                }
              }}
              onSaveAssessmentReview={async (assessmentId: string, payload: UpdateAssessmentReviewRequest) => {
                try {
                  await courseStudioService.saveAssessmentReview(assessmentId, payload);
                  setFeedback({ variant: 'success', message: 'Assessment review saved.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to save assessment review.');
                }
              }}
              onSaveMcqQuestion={async (questionId: string, payload: SaveFullMcqQuestionRequest) => {
                try {
                  await courseStudioService.saveFullMcqQuestion(questionId, payload);
                  setFeedback({ variant: 'success', message: 'Updated MCQ question.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to save MCQ question.');
                }
              }}
              onCreateMcqQuestion={async (assessmentId: string, payload: SaveFullMcqQuestionRequest) => {
                try {
                  await courseStudioService.createFullMcqQuestion(assessmentId, payload);
                  setFeedback({ variant: 'success', message: 'Added replacement MCQ question.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to add MCQ question.');
                }
              }}
              onDeleteMcqQuestion={async (questionId: string) => {
                try {
                  await courseStudioService.deleteQuestion(questionId);
                  setFeedback({ variant: 'success', message: 'Deleted MCQ question.' });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to delete MCQ question.');
                }
              }}
              onValidateCodingProblem={async (problemId: string) => {
                try {
                  const res = await courseStudioService.validateCodingProblemWithWorker(problemId);
                  setFeedback({
                    variant: res.validationStatus === 'INVALID' || res.workerUnavailable ? 'error' : 'success',
                    message: `Java 21 worker validation ${res.validationStatus}: ${res.lastValidationSummary ?? ''}`,
                  });
                  await refreshWorkspace();
                  return res;
                } catch (err) {
                  handleError(err, 'Unable to run coding worker validation.');
                  throw err;
                }
              }}
              onRefreshCodingValidation={async (problemId: string) => {
                try {
                  const res = await courseStudioService.getCodingProblemValidationStatus(problemId);
                  setFeedback({
                    variant: res.validationStatus === 'INVALID' || res.workerUnavailable ? 'error' : 'success',
                    message: `Coding validation status: ${res.validationStatus}${res.lastValidationSummary ? ` — ${res.lastValidationSummary}` : ''}`,
                  });
                  await refreshWorkspace();
                } catch (err) {
                  handleError(err, 'Unable to refresh coding validation status.');
                }
              }}
              onRepairApplied={refreshWorkspace}
            />

          {/* 7. Collapsible Full-Width Review & Approval Actions */}
          <Card>
            <CardHeader>
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2.5">
                  <CardTitle className="text-base">
                    Chapter {activeChapter.chapterOrder} Review &amp; Approval Actions
                  </CardTitle>
                  <StatusPill
                    label={statusMeta(activeChapter.reviewStatus).label}
                    tone={statusMeta(activeChapter.reviewStatus).tone}
                    withDot
                  />
                  {activeChapter.estimatedLearningMinutes ? (
                    <span className="inline-flex items-center gap-1 font-mono text-[11px] text-charcoal-muted">
                      <Clock className="h-3 w-3" aria-hidden="true" />
                      {activeChapter.estimatedLearningMinutes}m
                    </span>
                  ) : null}
                </div>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  aria-expanded={reviewActionsOpen}
                  onClick={() => setReviewActionsOpen((prev) => !prev)}
                >
                  {reviewActionsOpen ? (
                    <>
                      <ChevronUp className="h-4 w-4" aria-hidden="true" />
                      Collapse Review Actions
                    </>
                  ) : (
                    <>
                      <ChevronDown className="h-4 w-4" aria-hidden="true" />
                      Expand Review Actions
                    </>
                  )}
                </Button>
              </div>
            </CardHeader>

            {reviewActionsOpen ? (
              <CardContent className="space-y-4">
                {activeChapter.warnings.length > 0 ? (
                  <div className="space-y-1.5 rounded-control border border-mustard bg-mustard-tint p-3 text-xs text-charcoal">
                    <p className="flex items-center gap-1.5 font-bold">
                      <AlertTriangle className="h-3.5 w-3.5" aria-hidden="true" />
                      Attention Needed Before Approval
                    </p>
                    <ul className="list-disc space-y-0.5 pl-4">
                      {activeChapter.warnings.map((w, idx) => (
                        <li key={idx}>{w}</li>
                      ))}
                    </ul>
                  </div>
                ) : (
                  <div className="rounded-control border border-semantic-success/30 bg-semantic-success/10 p-3 text-xs text-charcoal">
                    All lessons and assessments in this chapter are ready for sign-off.
                  </div>
                )}

                <div className="grid gap-4 lg:grid-cols-2">
                  <div>
                    <label
                      htmlFor={`ch-notes-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Admin Review Notes
                    </label>
                    <textarea
                      id={`ch-notes-${activeChapter.id}`}
                      rows={3}
                      placeholder="Record reviewer feedback or approval notes..."
                      value={activeDraft.reviewNotes}
                      onChange={(e) => updateActiveDraft({ reviewNotes: e.target.value })}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs text-charcoal"
                    />
                  </div>
                  <div>
                    <label
                      htmlFor={`ch-regen-${activeChapter.id}`}
                      className="block text-xs font-semibold text-charcoal"
                    >
                      Regeneration Guidance (Optional)
                    </label>
                    <textarea
                      id={`ch-regen-${activeChapter.id}`}
                      rows={3}
                      placeholder="e.g. Add more edge cases to the Java coding test..."
                      value={regenFeedback}
                      onChange={(e) => setRegenFeedback(e.target.value)}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs text-charcoal"
                    />
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-sand-line pt-3">
                  <div className="flex flex-wrap gap-2">
                    <Button
                      type="button"
                      variant="outline"
                      disabled={isActionBusy || version.status !== 'DRAFT'}
                      onClick={() =>
                        saveChapterMutation.mutate({
                          chapterId: activeChapter.id,
                          payload: buildChapterReviewPayload(),
                        })
                      }
                    >
                      <Save className="h-4 w-4" aria-hidden="true" />
                      Save Changes
                    </Button>
                    <Button
                      type="button"
                      variant="secondary"
                      disabled={isActionBusy || version.status !== 'DRAFT'}
                      onClick={() =>
                        saveChapterMutation.mutate({
                          chapterId: activeChapter.id,
                          payload: buildChapterReviewPayload('REVIEWED'),
                        })
                      }
                    >
                      Mark as Reviewed
                    </Button>
                    <Button
                      type="button"
                      disabled={isActionBusy || version.status !== 'DRAFT'}
                      onClick={() =>
                        saveChapterMutation.mutate({
                          chapterId: activeChapter.id,
                          payload: buildChapterReviewPayload('APPROVED'),
                        })
                      }
                    >
                      <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
                      Approve Chapter
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      disabled={isActionBusy || version.status !== 'DRAFT'}
                      onClick={() =>
                        saveChapterMutation.mutate({
                          chapterId: activeChapter.id,
                          payload: buildChapterReviewPayload('CHANGES_REQUIRED'),
                        })
                      }
                    >
                      Mark Changes Required
                    </Button>
                  </div>
                  <Button
                    type="button"
                    variant="outline"
                    disabled={isActionBusy || version.status !== 'DRAFT'}
                    onClick={() =>
                      regenerateChapterMutation.mutate({
                        chapterId: activeChapter.id,
                        notes: regenFeedback.trim() || undefined,
                      })
                    }
                  >
                    <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                    Request Regeneration
                  </Button>
                </div>
              </CardContent>
            ) : null}
          </Card>
        </div>
      )}

      {/* Collapsible Chapter Navigation Drawer (All Viewports) */}
      <Drawer
        open={chapterDrawerOpen}
        onClose={() => setChapterDrawerOpen(false)}
        title="Course Chapters"
      >
        {sidebarList}
      </Drawer>

      {/* Unsaved Chapter Edits Navigation Warning */}
      <ConfirmDialog
        open={pendingChapterId !== null}
        title="Unsaved Changes in Current Chapter"
        description={`Chapter ${activeChapter?.chapterOrder ?? ''} has unsaved reviewer notes or header edits. Leave this chapter without saving? Your local edits will remain in this session until saved or discarded.`}
        confirmLabel="Leave Without Saving"
        cancelLabel="Stay on Chapter"
        onCancel={() => setPendingChapterId(null)}
        onConfirm={() => {
          if (pendingChapterId) {
            setSelectedChapterId(pendingChapterId);
          }
          setPendingChapterId(null);
        }}
      />

      {/* Immutable Publication Confirmation */}
      <ConfirmDialog
        open={confirmPublishOpen}
        title="Publish Immutable Course Version?"
        description={`Publishing ${course.code} v${version.versionNumber} creates a permanent, immutable university curriculum version. Faculty will be able to deliver offerings from it immediately; any future revisions will require creating a new DRAFT version.`}
        confirmLabel="Publish Course"
        isSubmitting={publishMutation.isPending}
        onCancel={() => setConfirmPublishOpen(false)}
        onConfirm={() => publishMutation.mutate()}
      />
    </div>
  );
}
