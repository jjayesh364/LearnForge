import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import {
  ArrowUpRight,
  BookOpenCheck,
  CalendarClock,
  CheckCircle2,
  Code2,
  GraduationCap,
  History,
  KeyRound,
  Lock,
} from 'lucide-react';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { useAuth } from '../context/AuthContext';
import {
  formatDateTime,
  formatStudentApiError,
  formatStudentCodingStatus,
} from '../lib/safeContent';
import { studentLearningService } from '../services/studentLearningService';
import { workspaceService } from '../services/workspaceService';
import type { StudentOfferingSummaryResponse, StudentWorkspaceResponse } from '../types/api';

function enrollmentTone(offering: StudentOfferingSummaryResponse) {
  if (offering.accessibleForLearning) return 'success' as const;
  if (offering.enrollmentStatus === 'DROPPED' || offering.enrollmentStatus === 'TRANSFERRED_OUT') {
    return 'danger' as const;
  }
  return 'neutral' as const;
}

function formatPastCourseStatus(offering: StudentOfferingSummaryResponse): string {
  if (offering.enrollmentStatus === 'DROPPED') return 'Withdrawn';
  if (offering.enrollmentStatus === 'TRANSFERRED_OUT') return 'Transferred';
  if (offering.offeringStatus === 'ARCHIVED') return 'Archived';
  return 'Completed';
}

export function StudentLandingPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Student Workspace | University Assessment Platform';
  }, []);

  const overviewQuery = useQuery({
    queryKey: ['student', 'overview'],
    queryFn: () => workspaceService.getStudentOverview(),
  });

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const activeOfferings = useMemo(
    () => offerings.filter((o) => o.accessibleForLearning),
    [offerings],
  );
  const historicalOfferings = useMemo(
    () => offerings.filter((o) => !o.accessibleForLearning),
    [offerings],
  );

  // Fetch workspace summaries for active offerings (plus top historical offerings) to surface chapter/assessment progress
  const workspaceTargets = useMemo(() => offerings.slice(0, 4), [offerings]);
  const workspaceQueries = useQueries({
    queries: workspaceTargets.map((o) => ({
      queryKey: ['student', 'workspace', o.offeringId],
      queryFn: () => studentLearningService.getWorkspace(o.offeringId),
      enabled: offerings.length > 0,
    })),
  });

  const workspaceMap = useMemo(() => {
    const map = new Map<string, StudentWorkspaceResponse>();
    workspaceTargets.forEach((o, idx) => {
      const ws = workspaceQueries[idx]?.data;
      if (ws) {
        map.set(o.offeringId, ws);
      }
    });
    return map;
  }, [workspaceTargets, workspaceQueries]);

  const { recentQuizzes, recentCoding } = useMemo(() => {
    const quizzes: Array<{
      offeringId: string;
      courseLabel: string;
      chapterTitle: string;
      assessmentId: string;
      title: string;
      attemptCount: number;
      bestScore: number | null;
      passed: boolean | null;
    }> = [];
    const coding: Array<{
      offeringId: string;
      courseLabel: string;
      chapterTitle: string;
      assessmentId: string;
      title: string;
      attemptCount: number;
      bestScore: number | null;
      passed: boolean | null;
      latestStatus: string | null;
    }> = [];

    for (const ws of workspaceMap.values()) {
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        for (const a of ch.assessments) {
          if (a.assessmentType === 'QUIZ' && a.attemptCount > 0) {
            quizzes.push({
              offeringId: ws.offering.offeringId,
              courseLabel,
              chapterTitle: `Ch. ${ch.chapterOrder}`,
              assessmentId: a.assessmentId,
              title: a.title,
              attemptCount: a.attemptCount,
              bestScore: a.bestEffectiveScorePercent,
              passed: a.passedEffectively,
            });
          } else if (a.assessmentType === 'CODING' && a.attemptCount > 0) {
            coding.push({
              offeringId: ws.offering.offeringId,
              courseLabel,
              chapterTitle: `Ch. ${ch.chapterOrder}`,
              assessmentId: a.assessmentId,
              title: a.title,
              attemptCount: a.attemptCount,
              bestScore: a.bestEffectiveScorePercent,
              passed: a.passedEffectively,
              latestStatus: a.latestCodingStatus,
            });
          }
        }
      }
    }
    return {
      recentQuizzes: quizzes.slice(0, 6),
      recentCoding: coding.slice(0, 6),
    };
  }, [workspaceMap]);

  if (overviewQuery.isLoading || offeringsQuery.isLoading) {
    return <LoadingState label="Loading your courses..." rows={4} />;
  }

  if (overviewQuery.error || offeringsQuery.error) {
    const err = overviewQuery.error ?? offeringsQuery.error;
    return (
      <ErrorState
        title="Unable to load your dashboard"
        message={formatStudentApiError(err, 'Unable to load your courses right now.')}
        action={
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              void overviewQuery.refetch();
              void offeringsQuery.refetch();
            }}
          >
            Retry
          </Button>
        }
      />
    );
  }

  return (
    <div className="space-y-8">
      {/* Large Sand Hero: Student Progress + Illustrated Tiles */}
      <section className="rounded-panel border border-sand-line bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">
              Welcome back{user ? `, ${user.name}` : ''}
            </p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              My Learning Dashboard
            </h1>
            <p className="mt-3 text-sm leading-relaxed text-charcoal-muted">
              Track your enrolled courses, pick up where you left off, and stay on top of upcoming
              quizzes and coding assignments.
            </p>

            <div className="mt-5 flex flex-wrap gap-2.5">
              {activeOfferings[0] ? (
                <Link
                  to={`/student/offerings/${activeOfferings[0].offeringId}`}
                  className={buttonClasses({ variant: 'primary' })}
                >
                  <GraduationCap className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Continue Learning</span>
                  <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Link>
              ) : null}
              <Link to="/change-password" className={buttonClasses({ variant: 'outline' })}>
                <KeyRound className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Account Security</span>
              </Link>
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between rounded-card bg-cream p-4">
              <div>
                <p className="text-xs font-semibold text-charcoal-muted">Enrolled Courses</p>
                <h2 className="mt-1 font-display text-lg font-bold leading-snug text-charcoal">
                  {activeOfferings.length} Active {activeOfferings.length === 1 ? 'Course' : 'Courses'}
                </h2>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between rounded-card bg-mustard p-4">
              <div>
                <p className="text-xs font-semibold text-charcoal">Quizzes</p>
                <h2 className="mt-1 font-display text-lg font-bold leading-snug text-charcoal">
                  {recentQuizzes.length} {recentQuizzes.length === 1 ? 'Quiz' : 'Quizzes'} Taken
                </h2>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between rounded-card bg-lavender p-4 text-cream">
              <div>
                <p className="text-xs font-semibold text-cream/90">Coding</p>
                <h2 className="mt-1 font-display text-lg font-bold leading-snug">
                  {recentCoding.length} {recentCoding.length === 1 ? 'Assignment' : 'Assignments'}
                </h2>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* Main Content + Progression Sidebar */}
      <div className="grid gap-8 lg:grid-cols-12">
        <div className="space-y-8 lg:col-span-8">
          {/* Active Courses */}
          <section aria-label="My courses" className="space-y-4">
            <div className="flex flex-wrap items-end justify-between gap-2 border-b border-sand-line pb-3">
              <div>
                <h2 className="font-display text-xl font-bold text-charcoal">My Courses</h2>
                <p className="mt-0.5 text-xs text-charcoal-muted">
                  Open a course to read lessons, take quizzes, and complete coding assignments.
                </p>
              </div>
              <StatusPill label={`${activeOfferings.length} Active`} tone="lavender" />
            </div>

            {offerings.length === 0 ? (
              <EmptyState
                icon={<BookOpenCheck className="h-5 w-5" aria-hidden="true" />}
                title="No courses yet"
                description="When your instructor enrolls you in a course, it will appear here automatically."
              />
            ) : activeOfferings.length === 0 ? (
              <EmptyState
                icon={<BookOpenCheck className="h-5 w-5" aria-hidden="true" />}
                title="No active courses"
                description="You have no currently active courses. You can still review your completed work in Past Courses below."
              />
            ) : (
              <div className="grid gap-4 md:grid-cols-2">
                {activeOfferings.map((o) => {
                  const ws = workspaceMap.get(o.offeringId);
                  const completed = ws?.completedChapters ?? 0;
                  const total = ws?.totalChapters ?? o.totalChapters;
                  const nextUnlockedChapter = ws?.chapters
                    .filter((ch) => ch.unlocked)
                    .slice(-1)[0];
                  const pct = total > 0 ? Math.round((completed / total) * 100) : 0;

                  return (
                    <Card key={o.offeringId}>
                      <CardHeader>
                        <div className="flex flex-wrap items-center justify-between gap-2">
                          <span className="text-xs font-semibold text-lavender-deep">
                            {o.courseCode ?? 'Course'} · {o.academicTerm}
                          </span>
                          <StatusPill label="Active" tone="success" withDot />
                        </div>
                        <CardTitle className="mt-1">{o.courseTitle ?? o.offeringTitle}</CardTitle>
                        <CardDescription>{o.offeringTitle}</CardDescription>
                      </CardHeader>
                      <CardContent className="space-y-4">
                        <div>
                          <div className="flex items-center justify-between text-xs text-charcoal">
                            <span>Progress</span>
                            <span className="font-semibold">
                              {completed} of {total} chapters completed
                            </span>
                          </div>
                          <div className="mt-1.5 h-2 w-full overflow-hidden rounded-control bg-sand">
                            <div className="h-full bg-lavender" style={{ width: `${pct}%` }} />
                          </div>
                        </div>

                        <div className="space-y-1 text-xs text-charcoal-muted">
                          {nextUnlockedChapter ? (
                            <p>
                              Current chapter:{' '}
                              <span className="font-medium text-charcoal">
                                Chapter {nextUnlockedChapter.chapterOrder} · {nextUnlockedChapter.title}
                              </span>
                            </p>
                          ) : null}
                          <p className="flex items-center gap-1.5">
                            <CalendarClock className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                            <span>
                              Next deadline:{' '}
                              {o.nextDeadlineAt ? formatDateTime(o.nextDeadlineAt) : 'No upcoming deadline'}
                            </span>
                          </p>
                        </div>

                        <Link
                          to={`/student/offerings/${o.offeringId}`}
                          className={buttonClasses({ variant: 'primary', size: 'sm' })}
                        >
                          <span>Continue Learning</span>
                          <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                        </Link>
                      </CardContent>
                    </Card>
                  );
                })}
              </div>
            )}
          </section>

          {/* Past / Completed Courses */}
          {historicalOfferings.length > 0 ? (
            <section aria-label="Past courses" className="space-y-4">
              <div className="flex flex-wrap items-end justify-between gap-2 border-b border-sand-line pb-3">
                <div>
                  <h2 className="flex items-center gap-2 font-display text-xl font-bold text-charcoal">
                    <History className="h-5 w-5 text-charcoal-subtle" aria-hidden="true" />
                    <span>Past Courses</span>
                  </h2>
                  <p className="mt-0.5 text-xs text-charcoal-muted">
                    Completed or archived courses remain available in read-only mode so you can review your scores and submitted work.
                  </p>
                </div>
                <StatusPill label={`${historicalOfferings.length} Past`} tone="neutral" />
              </div>

              <div className="grid gap-4 md:grid-cols-2">
                {historicalOfferings.map((o) => (
                  <Card key={o.offeringId} className="bg-sand-soft">
                    <CardHeader>
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="text-xs font-semibold text-charcoal-subtle">
                          {o.courseCode ?? 'Course'} · {o.academicTerm}
                        </span>
                        <StatusPill
                          label={formatPastCourseStatus(o)}
                          tone={enrollmentTone(o)}
                        />
                      </div>
                      <CardTitle className="mt-1">{o.courseTitle ?? o.offeringTitle}</CardTitle>
                      <CardDescription>{o.offeringTitle}</CardDescription>
                    </CardHeader>
                    <CardContent className="space-y-3">
                      <p className="flex items-center gap-1.5 text-xs text-charcoal-muted">
                        <Lock className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                        <span>
                          Read-only archive
                          {o.endedAt ? ` · Ended ${formatDateTime(o.endedAt)}` : ''}
                        </span>
                      </p>
                      <Link
                        to={`/student/offerings/${o.offeringId}`}
                        className={buttonClasses({ variant: 'outline', size: 'sm' })}
                      >
                        <span>View Past Results</span>
                        <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                      </Link>
                    </CardContent>
                  </Card>
                ))}
              </div>
            </section>
          ) : null}
        </div>

        {/* Right Sidebar: Recent Quiz & Coding Results */}
        <aside className="space-y-6 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <div className="space-y-3">
            <h2 className="font-display text-lg font-bold text-charcoal">Recent Quiz Results</h2>
            {recentQuizzes.length === 0 ? (
              <p className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs text-charcoal-muted">
                No quizzes completed yet. Open a course to get started.
              </p>
            ) : (
              <div className="space-y-2">
                {recentQuizzes.map((q) => (
                  <Link
                    key={q.assessmentId}
                    to={`/student/offerings/${q.offeringId}`}
                    className="block rounded-control border border-sand-line bg-cream p-3 transition-colors hover:bg-sand-soft"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-[11px] font-semibold text-charcoal-subtle">
                        {q.courseLabel} · {q.chapterTitle}
                      </span>
                      <StatusPill
                        label={
                          q.bestScore !== null
                            ? `${q.bestScore}% · ${q.passed ? 'Passed' : 'Needs Review'}`
                            : `${q.attemptCount} ${q.attemptCount === 1 ? 'attempt' : 'attempts'}`
                        }
                        tone={q.passed ? 'success' : 'mustard'}
                        icon={q.passed ? <CheckCircle2 className="h-3 w-3" /> : undefined}
                      />
                    </div>
                    <p className="mt-1 font-display text-sm font-bold text-charcoal">{q.title}</p>
                  </Link>
                ))}
              </div>
            )}
          </div>

          <div className="space-y-3">
            <h2 className="font-display text-lg font-bold text-charcoal">Recent Coding Results</h2>
            {recentCoding.length === 0 ? (
              <p className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs text-charcoal-muted">
                No coding assignments submitted yet.
              </p>
            ) : (
              <div className="space-y-2">
                {recentCoding.map((c) => (
                  <Link
                    key={c.assessmentId}
                    to={`/student/offerings/${c.offeringId}`}
                    className="block rounded-control border border-sand-line bg-cream p-3 transition-colors hover:bg-sand-soft"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-[11px] font-semibold text-charcoal-subtle">
                        {c.courseLabel} · {c.chapterTitle}
                      </span>
                      <StatusPill
                        label={`${formatStudentCodingStatus(c.latestStatus, c.passed)}${
                          c.bestScore !== null ? ` (${c.bestScore}%)` : ''
                        }`}
                        tone={c.passed ? 'success' : 'lavender'}
                        icon={<Code2 className="h-3 w-3" />}
                      />
                    </div>
                    <p className="mt-1 font-display text-sm font-bold text-charcoal">{c.title}</p>
                  </Link>
                ))}
              </div>
            )}
          </div>

          <div className="rounded-card border border-sand-line bg-sand p-4 text-xs">
            <p className="font-display text-sm font-bold text-charcoal">How Chapters Unlock</p>
            <p className="mt-1 leading-relaxed text-charcoal-muted">
              Chapters after Chapter 1 unlock automatically once you pass both the quiz and the
              coding assignment in the previous chapter.
            </p>
          </div>
        </aside>
      </div>
    </div>
  );
}
