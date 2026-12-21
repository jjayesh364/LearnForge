import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowDown,
  ArrowUp,
  BookOpen,
  CheckCircle2,
  Code2,
  Layers,
  Plus,
  Sparkles,
  Trash2,
} from 'lucide-react';
import { ApiClientError } from '../../api/client';
import { AlertBanner } from '../AlertBanner';
import { ConfirmDialog } from '../ConfirmDialog';
import { Button } from '../ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { EmptyState } from '../ui/EmptyState';
import { LoadingState } from '../ui/LoadingState';
import { StatusPill } from '../ui/StatusPill';
import { courseStudioService } from '../../services/courseStudioService';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';
import type {
  CourseSummaryResponse,
  CourseVersionPreviewResponse,
  CourseVersionResponse,
} from '../../types/api';

interface CourseCurriculumStudioProps {
  mode: 'ADMIN' | 'FACULTY_DRAFT';
  course: CourseSummaryResponse;
  onCourseChanged?: () => void;
}

function versionTone(status: string) {
  if (status === 'PUBLISHED') return 'success' as const;
  if (status === 'ARCHIVED') return 'neutral' as const;
  return 'mustard' as const;
}

export function CourseCurriculumStudio({ mode, course, onCourseChanged }: CourseCurriculumStudioProps) {
  const queryClient = useQueryClient();
  const isAdmin = mode === 'ADMIN';

  const [selectedVersionId, setSelectedVersionId] = useState<string>('');
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  // Version create/edit state
  const [newVersionTitle, setNewVersionTitle] = useState(`${course.title} vNext`);
  const [newVersionDesc, setNewVersionDesc] = useState('');
  const [versionToPublish, setVersionToPublish] = useState<CourseVersionResponse | null>(null);
  const [versionToArchive, setVersionToArchive] = useState<CourseVersionResponse | null>(null);
  const [editVersionTitle, setEditVersionTitle] = useState('');
  const [editVersionDesc, setEditVersionDesc] = useState('');
  const [editReviewStatus, setEditReviewStatus] = useState('NOT_REQUIRED');

  // Chapter & lesson & material & assessment quick-create state
  const [chapterTitle, setChapterTitle] = useState('');
  const [chapterSummary, setChapterSummary] = useState('');
  const [activeChapterId, setActiveChapterId] = useState<string>('');
  const [lessonTitle, setLessonTitle] = useState('');
  const [lessonMarkdown, setLessonMarkdown] = useState('');
  const [activeLessonId, setActiveLessonId] = useState<string>('');
  const [materialTitle, setMaterialTitle] = useState('');
  const [materialType, setMaterialType] = useState('REFERENCE_LINK');
  const [materialUrl, setMaterialUrl] = useState('');
  const [materialText, setMaterialText] = useState('');

  // Assessment create state
  const [assessmentType, setAssessmentType] = useState<'QUIZ' | 'CODING'>('QUIZ');
  const [assessmentTitle, setAssessmentTitle] = useState('');
  const [assessmentPassScore, setAssessmentPassScore] = useState(70);
  const [codingPrompt, setCodingPrompt] = useState('');
  const [codingStarter, setCodingStarter] = useState(
    'public class Solution {\n  public static void main(String[] args) {\n  }\n}\n',
  );

  // Quick question / test case form state
  const [activeAssessmentId, setActiveAssessmentId] = useState<string>('');
  const [questionPrompt, setQuestionPrompt] = useState('');
  const [optAText, setOptAText] = useState('');
  const [optBText, setOptBText] = useState('');
  const [correctOpt, setCorrectOpt] = useState<'A' | 'B'>('A');
  const [tcInput, setTcInput] = useState('');
  const [tcOutput, setTcOutput] = useState('');
  const [tcPublic, setTcPublic] = useState(true);

  const versionsQuery = useQuery({
    queryKey: ['studio', mode, 'versions', course.id],
    queryFn: () =>
      isAdmin
        ? courseStudioService.listVersions(course.id)
        : facultyControlPlaneService.listVisibleVersions(course.id),
  });

  const versions = versionsQuery.data ?? [];
  const effectiveVersionId = useMemo(() => {
    if (selectedVersionId && versions.some((v) => v.id === selectedVersionId)) {
      return selectedVersionId;
    }
    const draft = versions.find((v) => v.status === 'DRAFT');
    return (draft ?? versions[0])?.id ?? '';
  }, [selectedVersionId, versions]);

  const currentVersion = versions.find((v) => v.id === effectiveVersionId) ?? null;

  const previewQuery = useQuery({
    queryKey: ['studio', mode, 'preview', effectiveVersionId],
    enabled: Boolean(effectiveVersionId),
    queryFn: () =>
      isAdmin
        ? courseStudioService.previewVersion(effectiveVersionId)
        : facultyControlPlaneService.previewVersion(effectiveVersionId),
  });

  const preview: CourseVersionPreviewResponse | undefined = previewQuery.data;
  const isEditableDraft = currentVersion?.status === 'DRAFT';

  const refreshCurriculum = async () => {
    await queryClient.invalidateQueries({ queryKey: ['studio', mode, 'versions', course.id] });
    if (effectiveVersionId) {
      await queryClient.invalidateQueries({ queryKey: ['studio', mode, 'preview', effectiveVersionId] });
    }
    onCourseChanged?.();
  };

  const handleError = (err: unknown, fallback: string) => {
    setFeedback({
      variant: 'error',
      message: err instanceof ApiClientError ? err.message : fallback,
    });
  };

  const createVersionMutation = useMutation({
    mutationFn: () =>
      courseStudioService.createVersion(course.id, {
        title: newVersionTitle,
        description: newVersionDesc || undefined,
      }),
    onSuccess: async (created) => {
      setSelectedVersionId(created.id);
      setNewVersionDesc('');
      setFeedback({ variant: 'success', message: `Created DRAFT v${created.versionNumber}.` });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to create course version.'),
  });

  const updateVersionMutation = useMutation({
    mutationFn: () => {
      const payload = {
        title: editVersionTitle || currentVersion?.title || course.title,
        description: editVersionDesc,
        reviewStatus: editReviewStatus,
      };
      return isAdmin
        ? courseStudioService.updateDraftVersion(effectiveVersionId, payload)
        : facultyControlPlaneService.updateDraftVersion(effectiveVersionId, payload);
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Updated DRAFT version metadata.' });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to update DRAFT version.'),
  });

  const publishMutation = useMutation({
    mutationFn: (versionId: string) => courseStudioService.publishVersion(versionId),
    onSuccess: async (v) => {
      setVersionToPublish(null);
      setFeedback({ variant: 'success', message: `Published version v${v.versionNumber}.` });
      await refreshCurriculum();
    },
    onError: (err) => {
      setVersionToPublish(null);
      handleError(err, 'Version could not be published. Check dual-gate and AI review requirements.');
    },
  });

  const archiveVersionMutation = useMutation({
    mutationFn: (versionId: string) => courseStudioService.archiveVersion(versionId),
    onSuccess: async (v) => {
      setVersionToArchive(null);
      setFeedback({ variant: 'success', message: `Archived version v${v.versionNumber}.` });
      await refreshCurriculum();
    },
    onError: (err) => {
      setVersionToArchive(null);
      handleError(err, 'Failed to archive version.');
    },
  });

  const createChapterMutation = useMutation({
    mutationFn: () =>
      isAdmin
        ? courseStudioService.createChapter(effectiveVersionId, {
            title: chapterTitle,
            summary: chapterSummary || undefined,
          })
        : facultyControlPlaneService.createDraftChapter(effectiveVersionId, {
            title: chapterTitle,
            summary: chapterSummary || undefined,
          }),
    onSuccess: async (ch) => {
      setChapterTitle('');
      setChapterSummary('');
      setActiveChapterId(ch.id);
      setFeedback({ variant: 'success', message: `Added Chapter ${ch.chapterOrder}: ${ch.title}` });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to add chapter.'),
  });

  const reorderChaptersMutation = useMutation({
    mutationFn: (orderedIds: string[]) =>
      isAdmin
        ? courseStudioService.reorderChapters(effectiveVersionId, orderedIds)
        : facultyControlPlaneService.reorderDraftChapters(effectiveVersionId, orderedIds),
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Chapter order updated.' });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to reorder chapters.'),
  });

  const deleteChapterMutation = useMutation({
    mutationFn: (chapterId: string) =>
      isAdmin
        ? courseStudioService.deleteChapter(chapterId)
        : facultyControlPlaneService.deleteDraftChapter(chapterId),
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Chapter deleted.' });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to delete chapter.'),
  });

  const createLessonMutation = useMutation({
    mutationFn: () =>
      isAdmin
        ? courseStudioService.createLesson(activeChapterId, {
            title: lessonTitle,
            contentMarkdown: lessonMarkdown || undefined,
          })
        : facultyControlPlaneService.createDraftLesson(activeChapterId, {
            title: lessonTitle,
            contentMarkdown: lessonMarkdown || undefined,
          }),
    onSuccess: async (lesson) => {
      setLessonTitle('');
      setLessonMarkdown('');
      setActiveLessonId(lesson.id);
      setFeedback({ variant: 'success', message: `Added lesson "${lesson.title}".` });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to add lesson.'),
  });

  const createMaterialMutation = useMutation({
    mutationFn: () =>
      isAdmin
        ? courseStudioService.createMaterial(activeLessonId, {
            materialType,
            title: materialTitle,
            contentUrl: materialUrl || undefined,
            contentText: materialText || undefined,
          })
        : facultyControlPlaneService.createDraftMaterial(activeLessonId, {
            materialType,
            title: materialTitle,
            contentUrl: materialUrl || undefined,
            contentText: materialText || undefined,
          }),
    onSuccess: async (mat) => {
      setMaterialTitle('');
      setMaterialUrl('');
      setMaterialText('');
      setFeedback({ variant: 'success', message: `Added material "${mat.title}".` });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to add material.'),
  });

  const createAssessmentMutation = useMutation({
    mutationFn: () => {
      const payload = {
        assessmentType,
        title: assessmentTitle,
        passingScorePercent: assessmentPassScore,
        isRequired: true,
        isActive: true,
        codingProblem:
          assessmentType === 'CODING'
            ? {
                title: `${assessmentTitle} Problem`,
                promptMarkdown: codingPrompt || 'Implement a Java 21 solution.',
                starterCode: codingStarter,
                passingScorePercent: assessmentPassScore,
                timeLimitMs: 1500,
                memoryLimitMb: 256,
              }
            : undefined,
      };
      return isAdmin
        ? courseStudioService.createAssessment(activeChapterId, payload)
        : facultyControlPlaneService.createDraftAssessment(activeChapterId, payload);
    },
    onSuccess: async (created) => {
      setAssessmentTitle('');
      setCodingPrompt('');
      setActiveAssessmentId(created.id);
      setFeedback({ variant: 'success', message: `Added ${created.assessmentType} assessment "${created.title}".` });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to create assessment.'),
  });

  const createQuestionMutation = useMutation({
    mutationFn: () => {
      const payload = {
        questionType: 'SINGLE_CHOICE',
        promptMarkdown: questionPrompt,
        points: 1,
        options: [
          { optionText: optAText, isCorrect: correctOpt === 'A', optionOrder: 1 },
          { optionText: optBText, isCorrect: correctOpt === 'B', optionOrder: 2 },
        ],
      };
      return isAdmin
        ? courseStudioService.createQuestion(activeAssessmentId, payload)
        : facultyControlPlaneService.createDraftQuestion(activeAssessmentId, payload);
    },
    onSuccess: async () => {
      setQuestionPrompt('');
      setOptAText('');
      setOptBText('');
      setFeedback({ variant: 'success', message: 'Added question to quiz assessment.' });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to add question.'),
  });

  const createTestCaseMutation = useMutation({
    mutationFn: (problemId: string) => {
      const payload = {
        isPublic: tcPublic,
        inputData: tcInput,
        expectedOutput: tcOutput,
        weight: 1,
      };
      return isAdmin
        ? courseStudioService.createCodingTestCase(problemId, payload)
        : facultyControlPlaneService.createDraftTestCase(problemId, payload);
    },
    onSuccess: async () => {
      setTcInput('');
      setTcOutput('');
      setFeedback({ variant: 'success', message: 'Added test case to coding problem.' });
      await refreshCurriculum();
    },
    onError: (err) => handleError(err, 'Failed to add coding test case.'),
  });

  const chapters = preview?.chapters ?? [];
  const selectedChapter = chapters.find((c) => c.chapter.id === activeChapterId) ?? chapters[0] ?? null;

  const moveChapter = (index: number, delta: -1 | 1) => {
    const target = index + delta;
    if (target < 0 || target >= chapters.length) return;
    const ids = chapters.map((c) => c.chapter.id);
    const [removed] = ids.splice(index, 1);
    ids.splice(target, 0, removed);
    reorderChaptersMutation.mutate(ids);
  };

  return (
    <div className="space-y-6">
      {feedback ? (
        <AlertBanner variant={feedback.variant} message={feedback.message} />
      ) : null}

      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <CardTitle>Course Versions — {course.code}</CardTitle>
              <CardDescription>
                {isAdmin
                  ? 'Draft versions can be edited freely; Published versions are immutable and ready for offerings.'
                  : 'Browse visible versions or select a DRAFT version when granted active Faculty edit permission.'}
              </CardDescription>
            </div>
            {currentVersion ? (
              <StatusPill
                label={`v${currentVersion.versionNumber} · ${currentVersion.status}`}
                tone={versionTone(currentVersion.status)}
                withDot
              />
            ) : null}
          </div>
        </CardHeader>
        <CardContent className="space-y-4">
          {versionsQuery.isLoading ? (
            <LoadingState label="Loading course versions..." />
          ) : versions.length === 0 ? (
            <EmptyState
              icon={<Layers className="h-5 w-5" aria-hidden="true" />}
              title="No versions yet"
              description="Create the first DRAFT version to build chapters, lessons, quizzes, and coding labs."
            />
          ) : (
            <div className="flex flex-wrap gap-2">
              {versions.map((v) => {
                const selected = v.id === currentVersion?.id;
                return (
                  <button
                    key={v.id}
                    type="button"
                    onClick={() => {
                      setSelectedVersionId(v.id);
                      setEditVersionTitle(v.title);
                      setEditVersionDesc(v.description ?? '');
                      setEditReviewStatus(v.reviewStatus);
                    }}
                    className={`flex items-center gap-2 rounded-control border px-3 py-2 text-left text-xs transition-colors ${
                      selected
                        ? 'border-charcoal bg-charcoal text-cream'
                        : 'border-sand-strong bg-cream text-charcoal hover:bg-sand'
                    }`}
                  >
                    <span className="font-mono font-bold">v{v.versionNumber}</span>
                    <span>{v.title}</span>
                    <StatusPill label={v.status} tone={versionTone(v.status)} />
                  </button>
                );
              })}
            </div>
          )}

          {isAdmin ? (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                createVersionMutation.mutate();
              }}
              className="grid gap-3 rounded-card border border-sand-line bg-sand-soft p-4 md:grid-cols-3"
            >
              <div>
                <label htmlFor="new-version-title" className="block text-xs font-semibold text-charcoal">
                  New Draft Version Title
                </label>
                <input
                  id="new-version-title"
                  required
                  value={newVersionTitle}
                  onChange={(e) => setNewVersionTitle(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                />
              </div>
              <div>
                <label htmlFor="new-version-desc" className="block text-xs font-semibold text-charcoal">
                  Release Notes / Description
                </label>
                <input
                  id="new-version-desc"
                  value={newVersionDesc}
                  onChange={(e) => setNewVersionDesc(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                />
              </div>
              <div className="flex items-end">
                <Button type="submit" disabled={createVersionMutation.isPending}>
                  <Plus className="h-4 w-4" aria-hidden="true" />
                  Create Draft Version
                </Button>
              </div>
            </form>
          ) : null}

          {currentVersion ? (
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-sand-line pt-4">
              <div className="text-xs text-charcoal-muted">
                Source: <span className="font-mono font-semibold text-charcoal">{currentVersion.creationSource}</span> ·
                Review: <span className="font-mono font-semibold text-charcoal">{currentVersion.reviewStatus}</span>
              </div>
              {isAdmin ? (
                <div className="flex flex-wrap gap-2">
                  {currentVersion.status === 'DRAFT' ? (
                    <Button
                      variant="primary"
                      onClick={() => setVersionToPublish(currentVersion)}
                    >
                      <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
                      Publish Version
                    </Button>
                  ) : null}
                  {currentVersion.status !== 'ARCHIVED' ? (
                    <Button
                      variant="outline"
                      onClick={() => setVersionToArchive(currentVersion)}
                    >
                      Archive Version
                    </Button>
                  ) : null}
                </div>
              ) : null}
            </div>
          ) : null}
        </CardContent>
      </Card>

      {currentVersion && isEditableDraft ? (
        <Card>
          <CardHeader>
            <CardTitle>Draft Version Settings</CardTitle>
            <CardDescription>
              {isAdmin
                ? 'Update DRAFT title, description, and AI review readiness status.'
                : 'Applies only while your Faculty DRAFT edit permission is ACTIVE and unexpired (enforced by PostgreSQL RLS).'}
            </CardDescription>
          </CardHeader>
          <CardContent>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                updateVersionMutation.mutate();
              }}
              className="grid gap-3 md:grid-cols-4"
            >
              <div>
                <label htmlFor="edit-v-title" className="block text-xs font-semibold text-charcoal">
                  Title
                </label>
                <input
                  id="edit-v-title"
                  required
                  value={editVersionTitle || currentVersion.title}
                  onChange={(e) => setEditVersionTitle(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                />
              </div>
              <div className="md:col-span-2">
                <label htmlFor="edit-v-desc" className="block text-xs font-semibold text-charcoal">
                  Description
                </label>
                <input
                  id="edit-v-desc"
                  value={editVersionDesc}
                  placeholder={currentVersion.description ?? 'Course version overview'}
                  onChange={(e) => setEditVersionDesc(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                />
              </div>
              <div className="flex items-end gap-2">
                <div className="flex-1">
                  <label htmlFor="edit-v-review" className="block text-xs font-semibold text-charcoal">
                    Review Status
                  </label>
                  <select
                    id="edit-v-review"
                    value={editReviewStatus}
                    onChange={(e) => setEditReviewStatus(e.target.value)}
                    className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2 py-1.5 text-sm text-charcoal"
                  >
                    <option value="NOT_REQUIRED">NOT_REQUIRED</option>
                    <option value="PENDING_REVIEW">PENDING_REVIEW</option>
                    <option value="APPROVED">APPROVED</option>
                    <option value="REJECTED">REJECTED</option>
                  </select>
                </div>
                <Button type="submit" disabled={updateVersionMutation.isPending}>
                  Save
                </Button>
              </div>
            </form>
          </CardContent>
        </Card>
      ) : null}

      {previewQuery.isLoading ? (
        <LoadingState label="Loading curriculum hierarchy..." />
      ) : preview ? (
        <div className="grid gap-6 lg:grid-cols-12">
          <div className="space-y-4 lg:col-span-5">
            <Card>
              <CardHeader>
                <CardTitle>Chapters ({chapters.length})</CardTitle>
                <CardDescription>
                  Each chapter unlocks once its required quiz and coding assessment pass.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-3">
                {chapters.map((entry, idx) => {
                  const selected = selectedChapter?.chapter.id === entry.chapter.id;
                  return (
                    <div
                      key={entry.chapter.id}
                      className={`rounded-card border p-3 ${
                        selected
                          ? 'border-charcoal bg-sand-soft'
                          : 'border-sand-line bg-cream'
                      }`}
                    >
                      <div className="flex items-start justify-between gap-2">
                        <button
                          type="button"
                          onClick={() => setActiveChapterId(entry.chapter.id)}
                          className="text-left"
                        >
                          <p className="font-mono text-xs font-bold uppercase text-lavender-deep">
                            Chapter {entry.chapter.chapterOrder}
                          </p>
                          <p className="font-semibold text-charcoal">{entry.chapter.title}</p>
                          <p className="mt-0.5 text-xs text-charcoal-muted">
                            {entry.lessons.length} lessons · {entry.assessments.length} assessments
                          </p>
                        </button>
                        {isEditableDraft ? (
                          <div className="flex items-center gap-1">
                            <button
                              type="button"
                              aria-label={`Move chapter ${entry.chapter.title} up`}
                              disabled={idx === 0 || reorderChaptersMutation.isPending}
                              onClick={() => moveChapter(idx, -1)}
                              className="rounded border border-sand-strong p-1 text-charcoal hover:bg-sand disabled:opacity-40"
                            >
                              <ArrowUp className="h-3.5 w-3.5" aria-hidden="true" />
                            </button>
                            <button
                              type="button"
                              aria-label={`Move chapter ${entry.chapter.title} down`}
                              disabled={idx === chapters.length - 1 || reorderChaptersMutation.isPending}
                              onClick={() => moveChapter(idx, 1)}
                              className="rounded border border-sand-strong p-1 text-charcoal hover:bg-sand disabled:opacity-40"
                            >
                              <ArrowDown className="h-3.5 w-3.5" aria-hidden="true" />
                            </button>
                            <button
                              type="button"
                              aria-label={`Delete chapter ${entry.chapter.title}`}
                              onClick={() => deleteChapterMutation.mutate(entry.chapter.id)}
                              className="rounded border border-terracotta-border p-1 text-terracotta hover:bg-terracotta-tint"
                            >
                              <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                            </button>
                          </div>
                        ) : null}
                      </div>
                    </div>
                  );
                })}

                {isEditableDraft ? (
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      createChapterMutation.mutate();
                    }}
                    className="space-y-2 border-t border-sand-line pt-3"
                  >
                    <label htmlFor="add-chapter-title" className="block text-xs font-semibold text-charcoal">
                      Add Chapter
                    </label>
                    <input
                      id="add-chapter-title"
                      required
                      placeholder="Chapter title"
                      value={chapterTitle}
                      onChange={(e) => setChapterTitle(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                    />
                    <input
                      aria-label="Chapter summary"
                      placeholder="Summary (optional)"
                      value={chapterSummary}
                      onChange={(e) => setChapterSummary(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                    />
                    <Button type="submit" size="sm" disabled={createChapterMutation.isPending}>
                      <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                      Add Chapter
                    </Button>
                  </form>
                ) : null}
              </CardContent>
            </Card>
          </div>

          <div className="space-y-4 lg:col-span-7">
            {selectedChapter ? (
              <Card>
                <CardHeader>
                  <CardTitle>
                    Chapter {selectedChapter.chapter.chapterOrder}: {selectedChapter.chapter.title}
                  </CardTitle>
                  <CardDescription>
                    {selectedChapter.chapter.summary || 'Manage lessons, materials, required quiz, and Java coding assessment.'}
                  </CardDescription>
                </CardHeader>
                <CardContent className="space-y-5">
                  <div>
                    <h3 className="flex items-center gap-2 font-display text-sm font-bold text-charcoal">
                      <BookOpen className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                      Lessons & Learning Materials
                    </h3>
                    <div className="mt-2 space-y-2">
                      {selectedChapter.lessons.map((lp) => (
                        <div key={lp.lesson.id} className="rounded-card border border-sand-line bg-sand-soft p-3">
                          <div className="flex items-center justify-between gap-2">
                            <p className="text-sm font-semibold text-charcoal">
                              {lp.lesson.lessonOrder}. {lp.lesson.title}
                            </p>
                            {isEditableDraft ? (
                              <button
                                type="button"
                                onClick={() => setActiveLessonId(lp.lesson.id)}
                                className="text-xs font-semibold text-lavender-deep underline"
                              >
                                Add Material Here
                              </button>
                            ) : null}
                          </div>
                          {lp.materials.length > 0 ? (
                            <ul className="mt-2 space-y-1 text-xs text-charcoal-muted">
                              {lp.materials.map((m) => (
                                <li key={m.id} className="flex items-center gap-2">
                                  <StatusPill label={m.materialType} tone="neutral" />
                                  <span className="font-medium text-charcoal">{m.title}</span>
                                  {m.contentUrl ? (
                                    <span className="font-mono text-[11px]">{m.contentUrl}</span>
                                  ) : null}
                                </li>
                              ))}
                            </ul>
                          ) : null}
                        </div>
                      ))}
                    </div>

                    {isEditableDraft ? (
                      <div className="mt-3 grid gap-3 md:grid-cols-2">
                        <form
                          onSubmit={(e) => {
                            e.preventDefault();
                            if (!activeChapterId) setActiveChapterId(selectedChapter.chapter.id);
                            createLessonMutation.mutate();
                          }}
                          className="space-y-2 rounded-card border border-sand-line bg-cream p-3"
                        >
                          <p className="text-xs font-bold uppercase text-charcoal-muted">New Lesson</p>
                          <input
                            aria-label="Lesson title"
                            required
                            placeholder="Lesson title"
                            value={lessonTitle}
                            onChange={(e) => {
                              setActiveChapterId(selectedChapter.chapter.id);
                              setLessonTitle(e.target.value);
                            }}
                            className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <textarea
                            aria-label="Lesson markdown"
                            rows={2}
                            placeholder="Lesson markdown content"
                            value={lessonMarkdown}
                            onChange={(e) => setLessonMarkdown(e.target.value)}
                            className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <Button type="submit" size="sm" disabled={createLessonMutation.isPending}>
                            Add Lesson
                          </Button>
                        </form>

                        <form
                          onSubmit={(e) => {
                            e.preventDefault();
                            createMaterialMutation.mutate();
                          }}
                          className="space-y-2 rounded-card border border-sand-line bg-cream p-3"
                        >
                          <p className="text-xs font-bold uppercase text-charcoal-muted">
                            New Learning Material
                          </p>
                          <select
                            aria-label="Target lesson for material"
                            value={activeLessonId || selectedChapter.lessons[0]?.lesson.id || ''}
                            onChange={(e) => setActiveLessonId(e.target.value)}
                            className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          >
                            <option value="">Select lesson...</option>
                            {selectedChapter.lessons.map((lp) => (
                              <option key={lp.lesson.id} value={lp.lesson.id}>
                                {lp.lesson.title}
                              </option>
                            ))}
                          </select>
                          <div className="flex gap-2">
                            <select
                              aria-label="Material type"
                              value={materialType}
                              onChange={(e) => setMaterialType(e.target.value)}
                              className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                            >
                              <option value="REFERENCE_LINK">REFERENCE_LINK</option>
                              <option value="VIDEO_LINK">VIDEO_LINK</option>
                              <option value="DOCUMENT">DOCUMENT</option>
                              <option value="CODE_SAMPLE">CODE_SAMPLE</option>
                              <option value="SLIDES">SLIDES</option>
                            </select>
                            <input
                              aria-label="Material title"
                              required
                              placeholder="Material title"
                              value={materialTitle}
                              onChange={(e) => setMaterialTitle(e.target.value)}
                              className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                            />
                          </div>
                          <input
                            aria-label="Material URL"
                            placeholder="https://... (only http/https allowed)"
                            value={materialUrl}
                            onChange={(e) => setMaterialUrl(e.target.value)}
                            className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <Button
                            type="submit"
                            size="sm"
                            disabled={!activeLessonId || createMaterialMutation.isPending}
                          >
                            Add Material
                          </Button>
                        </form>
                      </div>
                    ) : null}
                  </div>

                  <div className="border-t border-sand-line pt-4">
                    <h3 className="flex items-center gap-2 font-display text-sm font-bold text-charcoal">
                      <Code2 className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                      Dual-Gate Assessments (Quiz & Java Coding)
                    </h3>

                    <div className="mt-2 space-y-3">
                      {selectedChapter.assessments.map((a) => (
                        <div key={a.id} className="rounded-card border border-sand-line bg-sand-soft p-3">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <div>
                              <StatusPill
                                label={a.assessmentType}
                                tone={a.assessmentType === 'QUIZ' ? 'lavender' : 'mustard'}
                              />
                              <span className="ml-2 font-semibold text-charcoal">{a.title}</span>
                            </div>
                            <span className="font-mono text-xs text-charcoal-muted">
                              Pass {a.passingScorePercent}% · {a.isRequired ? 'Required' : 'Optional'}
                            </span>
                          </div>

                          {a.assessmentType === 'QUIZ' ? (
                            <div className="mt-2 space-y-1 text-xs text-charcoal-muted">
                              <p>{a.questions.length} MCQ question(s) configured.</p>
                              {isEditableDraft ? (
                                <button
                                  type="button"
                                  onClick={() => setActiveAssessmentId(a.id)}
                                  className="font-semibold text-lavender-deep underline"
                                >
                                  + Add Question to this Quiz
                                </button>
                              ) : null}
                            </div>
                          ) : a.codingProblem ? (
                            <div className="mt-2 space-y-2 text-xs text-charcoal-muted">
                              <p>
                                Problem: <strong className="text-charcoal">{a.codingProblem.title}</strong> ·{' '}
                                {a.codingProblem.testCases.length} test case(s) ·{' '}
                                {a.codingProblem.timeLimitMs}ms / {a.codingProblem.memoryLimitMb}MB
                              </p>
                              {isEditableDraft ? (
                                <form
                                  onSubmit={(e) => {
                                    e.preventDefault();
                                    createTestCaseMutation.mutate(a.codingProblem!.id);
                                  }}
                                  className="grid gap-2 rounded border border-sand-line bg-cream p-2 md:grid-cols-3"
                                >
                                  <input
                                    aria-label="Test case input"
                                    placeholder="stdin input"
                                    value={tcInput}
                                    onChange={(e) => setTcInput(e.target.value)}
                                    className="rounded border border-sand-strong px-2 py-1 text-xs"
                                  />
                                  <input
                                    aria-label="Expected output"
                                    required
                                    placeholder="expected stdout"
                                    value={tcOutput}
                                    onChange={(e) => setTcOutput(e.target.value)}
                                    className="rounded border border-sand-strong px-2 py-1 text-xs"
                                  />
                                  <div className="flex items-center gap-2">
                                    <label className="flex items-center gap-1 text-xs text-charcoal">
                                      <input
                                        type="checkbox"
                                        checked={tcPublic}
                                        onChange={(e) => setTcPublic(e.target.checked)}
                                      />
                                      Public
                                    </label>
                                    <Button type="submit" size="sm">
                                      Add Case
                                    </Button>
                                  </div>
                                </form>
                              ) : null}
                            </div>
                          ) : null}
                        </div>
                      ))}
                    </div>

                    {isEditableDraft && activeAssessmentId ? (
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                          createQuestionMutation.mutate();
                        }}
                        className="mt-3 space-y-2 rounded-card border border-lavender-border bg-lavender-tint/40 p-3"
                      >
                        <p className="text-xs font-bold uppercase text-lavender-deep">
                          Add Single-Choice MCQ Question
                        </p>
                        <input
                          aria-label="Question prompt"
                          required
                          placeholder="Question prompt..."
                          value={questionPrompt}
                          onChange={(e) => setQuestionPrompt(e.target.value)}
                          className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                        />
                        <div className="grid gap-2 md:grid-cols-3">
                          <input
                            aria-label="Option A"
                            required
                            placeholder="Option A"
                            value={optAText}
                            onChange={(e) => setOptAText(e.target.value)}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <input
                            aria-label="Option B"
                            required
                            placeholder="Option B"
                            value={optBText}
                            onChange={(e) => setOptBText(e.target.value)}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <select
                            aria-label="Correct option"
                            value={correctOpt}
                            onChange={(e) => setCorrectOpt(e.target.value as 'A' | 'B')}
                            className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                          >
                            <option value="A">Option A is correct</option>
                            <option value="B">Option B is correct</option>
                          </select>
                        </div>
                        <Button type="submit" size="sm" disabled={createQuestionMutation.isPending}>
                          Save Question
                        </Button>
                      </form>
                    ) : null}

                    {isEditableDraft ? (
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                          if (!activeChapterId) setActiveChapterId(selectedChapter.chapter.id);
                          createAssessmentMutation.mutate();
                        }}
                        className="mt-3 space-y-2 rounded-card border border-sand-line bg-cream p-3"
                      >
                        <p className="text-xs font-bold uppercase text-charcoal-muted">
                          Create Required Chapter Assessment
                        </p>
                        <div className="grid gap-2 md:grid-cols-3">
                          <select
                            aria-label="Assessment type"
                            value={assessmentType}
                            onChange={(e) => {
                              setActiveChapterId(selectedChapter.chapter.id);
                              setAssessmentType(e.target.value as 'QUIZ' | 'CODING');
                            }}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          >
                            <option value="QUIZ">QUIZ (MCQ)</option>
                            <option value="CODING">CODING (Java 21)</option>
                          </select>
                          <input
                            aria-label="Assessment title"
                            required
                            placeholder="Assessment title"
                            value={assessmentTitle}
                            onChange={(e) => {
                              setActiveChapterId(selectedChapter.chapter.id);
                              setAssessmentTitle(e.target.value);
                            }}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                          <input
                            aria-label="Passing percentage"
                            type="number"
                            min={1}
                            max={100}
                            required
                            value={assessmentPassScore}
                            onChange={(e) => setAssessmentPassScore(Number(e.target.value))}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-sm"
                          />
                        </div>
                        {assessmentType === 'CODING' ? (
                          <div className="grid gap-2 md:grid-cols-2">
                            <textarea
                              aria-label="Coding prompt"
                              rows={2}
                              placeholder="Problem prompt markdown"
                              value={codingPrompt}
                              onChange={(e) => setCodingPrompt(e.target.value)}
                              className="rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                            />
                            <textarea
                              aria-label="Java starter code"
                              rows={2}
                              value={codingStarter}
                              onChange={(e) => setCodingStarter(e.target.value)}
                              className="rounded-control border border-sand-strong bg-code-surface px-2.5 py-1 font-mono text-xs text-cream"
                            />
                          </div>
                        ) : null}
                        <Button type="submit" size="sm" disabled={createAssessmentMutation.isPending}>
                          <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                          Create Assessment
                        </Button>
                      </form>
                    ) : null}
                  </div>
                </CardContent>
              </Card>
            ) : (
              <EmptyState
                icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
                title="Select or add a chapter"
                description="Choose a chapter on the left to manage its lessons, materials, quiz, and Java coding assessment."
              />
            )}
          </div>
        </div>
      ) : null}

      <ConfirmDialog
        open={Boolean(versionToPublish)}
        title="Publish Course Version?"
        description={
          versionToPublish
            ? `Publishing v${versionToPublish.versionNumber} (${versionToPublish.title}) makes it permanently immutable. All required chapters must pass dual-gate validation and have no pending AI proposals.`
            : ''
        }
        confirmLabel="Publish Version"
        isSubmitting={publishMutation.isPending}
        onCancel={() => setVersionToPublish(null)}
        onConfirm={() => {
          if (versionToPublish) publishMutation.mutate(versionToPublish.id);
        }}
      />

      <ConfirmDialog
        open={Boolean(versionToArchive)}
        title="Archive Course Version?"
        description={
          versionToArchive
            ? `Archive v${versionToArchive.versionNumber}? Existing offerings retain historical references, but new offerings cannot start on an archived version.`
            : ''
        }
        confirmLabel="Archive Version"
        destructive
        isSubmitting={archiveVersionMutation.isPending}
        onCancel={() => setVersionToArchive(null)}
        onConfirm={() => {
          if (versionToArchive) archiveVersionMutation.mutate(versionToArchive.id);
        }}
      />
    </div>
  );
}
