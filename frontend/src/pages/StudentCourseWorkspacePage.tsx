import { useEffect, useMemo, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowLeft,
  BookOpen,
  CheckCircle2,
  Clock,
  Code2,
  ExternalLink,
  FileText,
  HelpCircle,
  Lock,
  RefreshCw,
  ShieldAlert,
  Unlock,
} from 'lucide-react';
import { AlertBanner } from '../components/AlertBanner';
import { SafeMarkdown } from '../components/student/SafeMarkdown';
import { StudentCodingLab } from '../components/student/StudentCodingLab';
import { StudentQuizRunner } from '../components/student/StudentQuizRunner';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { formatDateTime, formatStudentApiError, isSafeHttpUrl } from '../lib/safeContent';
import { studentLearningService } from '../services/studentLearningService';
import type {
  StudentAssessmentSummaryResponse,
  StudentChapterUnlockResponse,
  StudentWorkspaceChapterResponse,
} from '../types/api';

function chapterCompletionStatus(chapter: StudentWorkspaceChapterResponse): {
  quizRequiredCount: number;
  quizPassedCount: number;
  codingRequiredCount: number;
  codingPassedCount: number;
  completed: boolean;
} {
  const activeRequiredQuizzes = chapter.assessments.filter(
    (a) => a.assessmentType === 'QUIZ' && a.required && a.active,
  );
  const activeRequiredCoding = chapter.assessments.filter(
    (a) => a.assessmentType === 'CODING' && a.required && a.active,
  );
  const quizPassedCount = activeRequiredQuizzes.filter((q) => q.passedEffectively === true).length;
  const codingPassedCount = activeRequiredCoding.filter((c) => c.passedEffectively === true).length;
  const completed =
    activeRequiredQuizzes.length > 0 &&
    activeRequiredCoding.length > 0 &&
    quizPassedCount === activeRequiredQuizzes.length &&
    codingPassedCount === activeRequiredCoding.length;

  return {
    quizRequiredCount: activeRequiredQuizzes.length,
    quizPassedCount,
    codingRequiredCount: activeRequiredCoding.length,
    codingPassedCount,
    completed,
  };
}

export function StudentCourseWorkspacePage() {
  const { offeringId } = useParams<{ offeringId: string }>();
  const queryClient = useQueryClient();

  const [selectedChapterId, setSelectedChapterId] = useState<string>('');
  const [activeTab, setActiveTab] = useState<string>('lessons');
  const [selectedQuizId, setSelectedQuizId] = useState<string>('');
  const [selectedCodingId, setSelectedCodingId] = useState<string>('');
  const [unlockNotice, setUnlockNotice] = useState<StudentChapterUnlockResponse | null>(null);
  const [unlockError, setUnlockError] = useState<string | null>(null);

  const workspaceQuery = useQuery({
    queryKey: ['student', 'workspace', offeringId],
    enabled: Boolean(offeringId),
    queryFn: () => studentLearningService.getWorkspace(offeringId!),
  });

  const workspace = workspaceQuery.data;

  useEffect(() => {
    if (workspace) {
      const code = workspace.offering.courseCode ?? 'Course';
      document.title = `${code} · ${workspace.offering.offeringTitle} | University Assessment Platform`;
    } else {
      document.title = 'Course Workspace | University Assessment Platform';
    }
  }, [workspace]);

  const chapters = workspace?.chapters ?? [];
  const selectedChapter = useMemo(() => {
    if (chapters.length === 0) return null;
    return (
      chapters.find((c) => c.chapterId === selectedChapterId) ??
      chapters.find((c) => c.unlocked) ??
      chapters[0]
    );
  }, [chapters, selectedChapterId]);

  const canFetchChapterContent = Boolean(
    offeringId &&
      workspace?.offering.accessibleForLearning &&
      selectedChapter &&
      selectedChapter.unlocked,
  );

  const chapterDetailQuery = useQuery({
    queryKey: ['student', 'chapter', offeringId, selectedChapter?.chapterId],
    enabled: canFetchChapterContent,
    queryFn: () => studentLearningService.getChapterDetail(offeringId!, selectedChapter!.chapterId),
  });

  const chapterDetail = chapterDetailQuery.data;

  useEffect(() => {
    setSelectedQuizId('');
    setSelectedCodingId('');
    setUnlockNotice(null);
    setUnlockError(null);
  }, [selectedChapter?.chapterId]);

  useEffect(() => {
    if (!chapterDetail) return;
    if (chapterDetail.quizzes.length > 0 && !selectedQuizId) {
      setSelectedQuizId(chapterDetail.quizzes[0].assessmentId);
    }
    if (chapterDetail.codingAssessments.length > 0 && !selectedCodingId) {
      setSelectedCodingId(chapterDetail.codingAssessments[0].assessmentId);
    }
  }, [chapterDetail, selectedQuizId, selectedCodingId]);

  const recheckUnlockMutation = useMutation({
    mutationFn: (chapterId: string) => studentLearningService.evaluateChapterUnlock(offeringId!, chapterId),
    onSuccess: (res) => {
      setUnlockError(null);
      setUnlockNotice(res);
      void queryClient.invalidateQueries({ queryKey: ['student', 'workspace', offeringId] });
      void queryClient.invalidateQueries({ queryKey: ['student', 'offerings'] });
      if (selectedChapter) {
        void queryClient.invalidateQueries({
          queryKey: ['student', 'chapter', offeringId, selectedChapter.chapterId],
        });
      }
    },
    onError: (err) => {
      setUnlockError(formatStudentApiError(err, 'Unable to evaluate chapter unlock.'));
    },
  });

  const refreshWorkspace = () => {
    if (!offeringId) return;
    void queryClient.invalidateQueries({ queryKey: ['student', 'workspace', offeringId] });
    void queryClient.invalidateQueries({ queryKey: ['student', 'offerings'] });
    if (selectedChapter) {
      void queryClient.invalidateQueries({
        queryKey: ['student', 'chapter', offeringId, selectedChapter.chapterId],
      });
    }
  };

  if (workspaceQuery.isLoading) {
    return <LoadingState label="Loading course workspace..." rows={5} />;
  }

  if (workspaceQuery.error || !workspace || !offeringId) {
    return (
      <div className="space-y-4">
        <Link to="/student" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
          <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Back to Student Dashboard</span>
        </Link>
        <ErrorState
          title="Unable to load course workspace"
          message={formatStudentApiError(
            workspaceQuery.error,
            'This offering is unavailable or you do not hold an enrollment.',
          )}
          action={
            <Button variant="outline" size="sm" onClick={() => void workspaceQuery.refetch()}>
              Retry
            </Button>
          }
        />
      </div>
    );
  }

  const { offering } = workspace;
  const progressPct =
    workspace.totalChapters > 0
      ? Math.round((workspace.completedChapters / workspace.totalChapters) * 100)
      : 0;

  const nextChapter = selectedChapter
    ? chapters.find((c) => c.chapterOrder === selectedChapter.chapterOrder + 1) ?? null
    : null;

  // Historical assessment selection when enrollment is no longer accessibleForLearning
  const historicalAssessments: StudentAssessmentSummaryResponse[] = !offering.accessibleForLearning
    ? (selectedChapter?.assessments ?? [])
    : [];
  const effectiveHistoricalQuizId =
    selectedQuizId ||
    historicalAssessments.find((a) => a.assessmentType === 'QUIZ')?.assessmentId ||
    '';
  const effectiveHistoricalCodingId =
    selectedCodingId ||
    historicalAssessments.find((a) => a.assessmentType === 'CODING')?.assessmentId ||
    '';

  const chapterTabs: TabItem[] = chapterDetail
    ? [
        {
          id: 'lessons',
          label: 'Lessons & Materials',
          badge: String(chapterDetail.lessons.length),
          content: (
            <div className="space-y-4">
              {chapterDetail.lessons.length === 0 ? (
                <EmptyState
                  icon={<BookOpen className="h-5 w-5" />}
                  title="No lessons published for this chapter"
                  description="Check the Quiz and Java 21 Coding Lab tabs to complete chapter requirements."
                />
              ) : (
                chapterDetail.lessons.map((lesson) => (
                  <Card key={lesson.id}>
                    <CardHeader>
                      <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">
                        Lesson {lesson.lessonOrder}
                      </p>
                      <CardTitle>{lesson.title}</CardTitle>
                    </CardHeader>
                    <CardContent className="space-y-4">
                      <SafeMarkdown content={lesson.contentMarkdown} />

                      {lesson.materials.length > 0 ? (
                        <div className="space-y-2 border-t border-sand-line pt-4">
                          <h3 className="font-display text-sm font-bold text-charcoal">
                            Learning Materials
                          </h3>
                          <ul className="space-y-2">
                            {lesson.materials.map((mat) => {
                              const safeLink = isSafeHttpUrl(mat.contentUrl);
                              return (
                                <li
                                  key={mat.id}
                                  className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs"
                                >
                                  <div className="flex flex-wrap items-center justify-between gap-2">
                                    <span className="flex items-center gap-1.5 font-semibold text-charcoal">
                                      <FileText className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                                      <span>{mat.title}</span>
                                    </span>
                                    <StatusPill label={mat.materialType} tone="neutral" />
                                  </div>
                                  {mat.contentText ? (
                                    <p className="mt-2 whitespace-pre-wrap leading-relaxed text-charcoal-muted">
                                      {mat.contentText}
                                    </p>
                                  ) : null}
                                  {mat.contentUrl ? (
                                    safeLink ? (
                                      <a
                                        href={mat.contentUrl}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                        className="mt-2 inline-flex items-center gap-1 font-medium text-lavender-deep underline underline-offset-2 hover:text-charcoal"
                                      >
                                        <span>Open Reference Resource</span>
                                        <ExternalLink className="h-3 w-3" aria-hidden="true" />
                                      </a>
                                    ) : (
                                      <p className="mt-2 font-mono text-[11px] text-terracotta">
                                        Blocked unsafe material URL scheme.
                                      </p>
                                    )
                                  ) : null}
                                </li>
                              );
                            })}
                          </ul>
                        </div>
                      ) : null}
                    </CardContent>
                  </Card>
                ))
              )}
            </div>
          ),
        },
        {
          id: 'quiz',
          label: 'Chapter Quiz',
          badge: String(chapterDetail.quizzes.length),
          content:
            chapterDetail.quizzes.length === 0 ? (
              <EmptyState
                icon={<HelpCircle className="h-5 w-5" />}
                title="No quizzes configured for this chapter"
                description="This chapter has no active quiz assessment."
              />
            ) : (
              <div className="space-y-4">
                {chapterDetail.quizzes.length > 1 ? (
                  <div className="flex flex-wrap gap-2">
                    {chapterDetail.quizzes.map((q) => (
                      <Button
                        key={q.assessmentId}
                        variant={selectedQuizId === q.assessmentId ? 'primary' : 'outline'}
                        size="sm"
                        onClick={() => setSelectedQuizId(q.assessmentId)}
                      >
                        {q.title}
                      </Button>
                    ))}
                  </div>
                ) : null}
                {selectedQuizId ? (
                  <StudentQuizRunner
                    offeringId={offeringId}
                    assessmentId={selectedQuizId}
                    accessibleForLearning={offering.accessibleForLearning}
                    onWorkspaceRefresh={refreshWorkspace}
                  />
                ) : null}
              </div>
            ),
        },
        {
          id: 'coding',
          label: 'Java 21 Coding Lab',
          badge: String(chapterDetail.codingAssessments.length),
          content:
            chapterDetail.codingAssessments.length === 0 ? (
              <EmptyState
                icon={<Code2 className="h-5 w-5" />}
                title="No coding lab configured for this chapter"
                description="This chapter has no active Java 21 coding problem."
              />
            ) : (
              <div className="space-y-4">
                {chapterDetail.codingAssessments.length > 1 ? (
                  <div className="flex flex-wrap gap-2">
                    {chapterDetail.codingAssessments.map((c) => (
                      <Button
                        key={c.assessmentId}
                        variant={selectedCodingId === c.assessmentId ? 'primary' : 'outline'}
                        size="sm"
                        onClick={() => setSelectedCodingId(c.assessmentId)}
                      >
                        {c.title}
                      </Button>
                    ))}
                  </div>
                ) : null}
                {selectedCodingId ? (
                  <StudentCodingLab
                    offeringId={offeringId}
                    assessmentId={selectedCodingId}
                    accessibleForLearning={offering.accessibleForLearning}
                    onWorkspaceRefresh={refreshWorkspace}
                  />
                ) : null}
              </div>
            ),
        },
      ]
    : [];

  return (
    <div className="space-y-6">
      <div>
        <Link to="/student" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
          <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Back to Student Dashboard</span>
        </Link>
      </div>

      {/* Sand Hero Summary */}
      <section className="rounded-panel border border-sand-line bg-sand p-6 sm:p-8">
        <div className="flex flex-col gap-5 lg:flex-row lg:items-end lg:justify-between">
          <div>
            <p className="font-mono text-xs font-semibold uppercase tracking-[0.06em] text-charcoal-muted">
              {offering.courseCode ?? 'COURSE'} · {offering.academicTerm}
              {offering.versionNumber ? ` · v${offering.versionNumber}` : ''}
            </p>
            <h1 className="mt-1.5 font-display text-2xl font-bold tracking-[-0.025em] text-charcoal sm:text-3xl">
              {offering.courseTitle ?? offering.offeringTitle}
            </h1>
            <p className="mt-1 text-sm text-charcoal-muted">{offering.offeringTitle}</p>

            <div className="mt-3 flex flex-wrap items-center gap-2">
              <StatusPill
                label={`Offering: ${offering.offeringStatus}`}
                tone={offering.offeringStatus === 'ACTIVE' ? 'success' : 'neutral'}
              />
              <StatusPill
                label={`Enrollment: ${offering.enrollmentStatus}`}
                tone={offering.enrollmentStatus === 'ACTIVE' ? 'lavender' : 'danger'}
              />
              {offering.nextDeadlineAt ? (
                <StatusPill
                  label={`Next Deadline: ${formatDateTime(offering.nextDeadlineAt)}`}
                  tone="mustard"
                />
              ) : null}
            </div>
          </div>

          <div className="w-full max-w-xs rounded-control border border-sand-strong bg-cream p-4">
            <div className="flex items-center justify-between text-xs font-semibold text-charcoal">
              <span>Dual-Gate Completion</span>
              <span className="font-mono">
                {workspace.completedChapters} / {workspace.totalChapters} Chapters ({progressPct}%)
              </span>
            </div>
            <div className="mt-2 h-2 w-full overflow-hidden rounded-control bg-sand">
              <div
                className="h-full bg-lavender transition-all"
                style={{ width: `${progressPct}%` }}
              />
            </div>
            <p className="mt-2 text-[11px] text-charcoal-muted">
              {offering.unlockedChapters} of {workspace.totalChapters} chapters currently unlocked.
            </p>
          </div>
        </div>
      </section>

      {!offering.accessibleForLearning ? (
        <AlertBanner
          variant="info"
          message={`This offering is in read-only historical review mode (offering ${offering.offeringStatus}, enrollment ${offering.enrollmentStatus}). New submissions are disabled, while your historical quiz attempts, Admin adjustments, and own submitted Java source code remain accessible.`}
        />
      ) : null}

      {unlockError ? <AlertBanner variant="error" message={unlockError} /> : null}
      {unlockNotice ? (
        <AlertBanner
          variant={unlockNotice.unlocked ? 'success' : 'info'}
          message={`Chapter unlock recheck: ${unlockNotice.reasonCode}${unlockNotice.unlockedAt ? ` (${formatDateTime(unlockNotice.unlockedAt)})` : ''}.`}
        />
      ) : null}

      {/* Chapter Progression Stepper */}
      <nav aria-label="Chapter progression" className="space-y-2">
        <h2 className="font-display text-lg font-bold text-charcoal">Chapter Progression &amp; Gates</h2>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {chapters.map((ch) => {
            const selected = selectedChapter?.chapterId === ch.chapterId;
            const gate = chapterCompletionStatus(ch);
            return (
              <button
                key={ch.chapterId}
                type="button"
                aria-current={selected ? 'step' : undefined}
                onClick={() => setSelectedChapterId(ch.chapterId)}
                className={`flex flex-col justify-between rounded-card border p-3.5 text-left transition-colors ${
                  selected
                    ? 'border-charcoal bg-cream ring-1 ring-charcoal'
                    : ch.unlocked
                      ? 'border-sand-line bg-cream hover:bg-sand-soft'
                      : 'border-sand-line bg-sand/60 text-charcoal-muted hover:bg-sand'
                }`}
              >
                <div>
                  <div className="flex items-center justify-between gap-2">
                    <span className="font-mono text-[11px] font-semibold text-charcoal-subtle">
                      CH. {String(ch.chapterOrder).padStart(2, '0')}
                    </span>
                    <StatusPill
                      label={gate.completed ? 'Completed' : ch.unlocked ? 'Unlocked' : 'Locked'}
                      tone={gate.completed ? 'success' : ch.unlocked ? 'lavender' : 'neutral'}
                      icon={
                        gate.completed ? (
                          <CheckCircle2 className="h-3 w-3" />
                        ) : ch.unlocked ? (
                          <Unlock className="h-3 w-3" />
                        ) : (
                          <Lock className="h-3 w-3" />
                        )
                      }
                    />
                  </div>
                  <p className="mt-1.5 font-display text-sm font-bold text-charcoal">{ch.title}</p>
                </div>

                <div className="mt-3 space-y-1.5 border-t border-sand-line pt-2 text-[11px]">
                  {ch.unlocked ? (
                    <div className="flex flex-wrap gap-1.5">
                      <StatusPill
                        label={
                          gate.quizRequiredCount > 0
                            ? `Quiz: ${gate.quizPassedCount}/${gate.quizRequiredCount}`
                            : 'Quiz: Historical'
                        }
                        tone={
                          gate.quizRequiredCount > 0 && gate.quizPassedCount === gate.quizRequiredCount
                            ? 'success'
                            : 'mustard'
                        }
                      />
                      <StatusPill
                        label={
                          gate.codingRequiredCount > 0
                            ? `Code: ${gate.codingPassedCount}/${gate.codingRequiredCount}`
                            : 'Code: Historical'
                        }
                        tone={
                          gate.codingRequiredCount > 0 &&
                          gate.codingPassedCount === gate.codingRequiredCount
                            ? 'success'
                            : 'mustard'
                        }
                      />
                    </div>
                  ) : (
                    <p className="text-charcoal-muted">
                      Requires Quiz &amp; Coding pass on Ch. {ch.chapterOrder - 1}
                    </p>
                  )}

                  {ch.deadline ? (
                    <p className="flex items-center gap-1 text-charcoal-subtle">
                      <Clock className="h-3 w-3" aria-hidden="true" />
                      <span>
                        Due {formatDateTime(ch.deadline.dueAt)}
                        {ch.deadline.blockAfterDeadline ? ' (Locked after due)' : ''}
                      </span>
                    </p>
                  ) : null}
                </div>
              </button>
            );
          })}
        </div>
      </nav>

      {/* Selected Chapter Content or Locked / Historical View */}
      {selectedChapter ? (
        !selectedChapter.unlocked ? (
          <Card className="border-sand-strong bg-sand/70">
            <CardHeader>
              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex items-center gap-2">
                  <Lock className="h-5 w-5 text-charcoal" aria-hidden="true" />
                  <CardTitle>
                    Chapter {selectedChapter.chapterOrder}: {selectedChapter.title} is Locked
                  </CardTitle>
                </div>
                <StatusPill label="Dual-Gate Enforced" tone="mustard" />
              </div>
              <CardDescription>
                Chapter lessons, quiz questions, and Java 21 coding problems remain protected by server-side access
                control until you pass both required assessments in Chapter {selectedChapter.chapterOrder - 1} on the
                current offering version.
              </CardDescription>
            </CardHeader>
            <CardContent className="flex flex-wrap items-center justify-between gap-3">
              <p className="text-xs text-charcoal-muted">
                Already completed both Chapter {selectedChapter.chapterOrder - 1} requirements or received an Admin
                score adjustment? Recheck unlock eligibility with the server.
              </p>
              {offering.accessibleForLearning ? (
                <Button
                  variant="primary"
                  size="sm"
                  disabled={recheckUnlockMutation.isPending}
                  onClick={() => recheckUnlockMutation.mutate(selectedChapter.chapterId)}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>{recheckUnlockMutation.isPending ? 'Checking...' : 'Recheck Chapter Unlock'}</span>
                </Button>
              ) : null}
            </CardContent>
          </Card>
        ) : !offering.accessibleForLearning ? (
          /* Historical Non-Active Offering Review */
          <div className="space-y-4">
            <Card>
              <CardHeader>
                <div className="flex items-center gap-2">
                  <ShieldAlert className="h-4 w-4 text-charcoal-subtle" aria-hidden="true" />
                  <CardTitle>
                    Historical Assessment Records · Chapter {selectedChapter.chapterOrder}: {selectedChapter.title}
                  </CardTitle>
                </div>
                <CardDescription>
                  View your preserved quiz attempts, Admin score adjustments, and previously submitted Java source code.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-4">
                {historicalAssessments.length === 0 ? (
                  <p className="text-xs text-charcoal-muted">
                    No prior quiz attempts or coding submissions recorded in this chapter.
                  </p>
                ) : (
                  <>
                    {effectiveHistoricalQuizId ? (
                      <StudentQuizRunner
                        offeringId={offeringId}
                        assessmentId={effectiveHistoricalQuizId}
                        accessibleForLearning={false}
                      />
                    ) : null}
                    {effectiveHistoricalCodingId ? (
                      <StudentCodingLab
                        offeringId={offeringId}
                        assessmentId={effectiveHistoricalCodingId}
                        accessibleForLearning={false}
                      />
                    ) : null}
                  </>
                )}
              </CardContent>
            </Card>
          </div>
        ) : chapterDetailQuery.isLoading ? (
          <LoadingState label="Loading chapter content..." rows={4} />
        ) : chapterDetailQuery.error || !chapterDetail ? (
          <ErrorState
            title="Unable to load chapter content"
            message={formatStudentApiError(chapterDetailQuery.error, 'Chapter content unavailable.')}
            action={
              <Button variant="outline" size="sm" onClick={() => void chapterDetailQuery.refetch()}>
                Retry
              </Button>
            }
          />
        ) : (
          <div className="space-y-4">
            {/* Unlocked Chapter Dual-Gate Bar */}
            <Card className="bg-sand-soft">
              <CardContent className="flex flex-wrap items-center justify-between gap-4 p-4">
                <div>
                  <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">
                    Chapter {chapterDetail.chapterOrder} Dual-Gate Status
                  </p>
                  <h2 className="font-display text-lg font-bold text-charcoal">{chapterDetail.title}</h2>
                  {chapterDetail.summary ? (
                    <p className="mt-0.5 text-xs text-charcoal-muted">{chapterDetail.summary}</p>
                  ) : null}
                </div>

                <div className="flex flex-wrap items-center gap-2">
                  {(() => {
                    const g = chapterCompletionStatus(selectedChapter);
                    return (
                      <>
                        <StatusPill
                          label={`Gate 1 Quiz: ${g.quizPassedCount}/${g.quizRequiredCount} Passed`}
                          tone={
                            g.quizRequiredCount > 0 && g.quizPassedCount === g.quizRequiredCount
                              ? 'success'
                              : 'mustard'
                          }
                        />
                        <StatusPill
                          label={`Gate 2 Coding: ${g.codingPassedCount}/${g.codingRequiredCount} Passed`}
                          tone={
                            g.codingRequiredCount > 0 && g.codingPassedCount === g.codingRequiredCount
                              ? 'success'
                              : 'mustard'
                          }
                        />
                      </>
                    );
                  })()}
                  {nextChapter && !nextChapter.unlocked ? (
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={recheckUnlockMutation.isPending}
                      onClick={() => recheckUnlockMutation.mutate(nextChapter.chapterId)}
                    >
                      <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Recheck Ch. {nextChapter.chapterOrder} Unlock</span>
                    </Button>
                  ) : null}
                </div>
              </CardContent>
            </Card>

            <Tabs
              ariaLabel="Chapter learning studio sections"
              value={activeTab}
              onValueChange={setActiveTab}
              items={chapterTabs}
            />
          </div>
        )
      ) : null}
    </div>
  );
}
