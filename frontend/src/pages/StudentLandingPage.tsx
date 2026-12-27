import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import {
  ArrowRight,
  Award,
  BookOpen,
  CheckCircle2,
  ClipboardList,
  Code2,
  GraduationCap,
  KeyRound,
} from 'lucide-react';
import { SectionHeader } from '../components/ui/PortalPrimitives';
import { StatCard } from '../components/ui/StatCard';
import {
  StudentCourseCard,
  StudentRecentActivityPanel,
  StudentTermCard,
  StudentUpcomingAssessmentsPanel,
  StudentWelcomeIllustration,
  type StudentActivityItem,
  type StudentUpcomingAssessmentItem,
} from '../components/student';
import { Button, buttonClasses } from '../components/ui/Button';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { useAuth } from '../context/AuthContext';
import { cn } from '../lib/cn';
import { formatStudentApiError, formatStudentCodingStatus } from '../lib/safeContent';
import { studentLearningService } from '../services/studentLearningService';
import { workspaceService } from '../services/workspaceService';
import type { StudentWorkspaceResponse } from '../types/api';

export function StudentLandingPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Student Workspace | LearnForge';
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

  const workspaceTargets = useMemo(() => offerings.slice(0, 6), [offerings]);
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

  const {
    pendingAssessmentsCount,
    completedAssessmentsCount,
    bestScorePercent,
    recentQuizzes,
    recentCoding,
    upcomingAssessments,
    recentActivities,
  } = useMemo(() => {
    let pending = 0;
    let completed = 0;
    let bestScore: number | null = null;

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
    const upcoming: StudentUpcomingAssessmentItem[] = [];
    const activities: StudentActivityItem[] = [];

    for (const ws of workspaceMap.values()) {
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        if (ch.unlocked && ch.unlockedAt) {
          activities.push({
            id: `unlock-${ch.chapterId}`,
            description: `Unlocked: Chapter ${ch.chapterOrder} — ${ch.title}`,
            courseLabel,
            timestamp: ch.unlockedAt,
            kind: 'unlock',
          });
        }

        for (const a of ch.assessments) {
          if (a.bestEffectiveScorePercent !== null) {
            bestScore =
              bestScore === null
                ? a.bestEffectiveScorePercent
                : Math.max(bestScore, a.bestEffectiveScorePercent);
          }

          if (a.passedEffectively === true) {
            completed += 1;
          } else if (a.active && ch.unlocked) {
            pending += 1;
          }

          if (ch.deadline?.dueAt && a.active) {
            upcoming.push({
              id: a.assessmentId,
              offeringId: ws.offering.offeringId,
              title: a.title,
              courseLabel,
              chapterLabel: `Chapter ${ch.chapterOrder}`,
              assessmentType: a.assessmentType === 'CODING' ? 'CODING' : 'QUIZ',
              dueAt: ch.deadline.dueAt,
              completed: a.passedEffectively === true,
            });
          }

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

    upcoming.sort((a, b) => new Date(a.dueAt).getTime() - new Date(b.dueAt).getTime());
    activities.sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime());

    return {
      pendingAssessmentsCount: pending,
      completedAssessmentsCount: completed,
      bestScorePercent: bestScore,
      recentQuizzes: quizzes.slice(0, 6),
      recentCoding: coding.slice(0, 6),
      upcomingAssessments: upcoming,
      recentActivities: activities,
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

  const primaryOffering = activeOfferings[0] ?? offerings[0] ?? null;

  return (
    <div className="space-y-6 animate-faculty-enter">
      <h1 className="sr-only">My Learning Dashboard</h1>

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_320px]">
        {/* Main Column */}
        <div className="min-w-0 space-y-6">
          {/* Welcome Banner */}
          <section
            aria-label="Student welcome banner"
            className="relative overflow-hidden rounded-2xl border border-[#DFD2F2] bg-gradient-to-r from-[#EFE8FA] via-[#F7F2FC] to-[#FFFDF8] p-6 shadow-sm"
          >
            <div className="flex flex-col justify-between gap-4 md:flex-row md:items-center">
              <div className="max-w-xl">
                <p className="text-sm font-medium text-charcoal-muted">Welcome back,</p>
                <h2 className="mt-0.5 font-display text-2xl font-extrabold tracking-tight text-charcoal-ink sm:text-3xl">
                  {user?.name ?? 'Student'}
                </h2>
                <p className="mt-2 text-sm text-charcoal-muted">
                  Continue your learning, complete your assessments, and track your progress across all enrolled courses.
                </p>
                <div className="mt-4 flex flex-wrap gap-2.5">
                  <Link
                    to={
                      primaryOffering
                        ? `/student/offerings/${primaryOffering.offeringId}`
                        : '/student/courses'
                    }
                    className={cn(
                      buttonClasses({ variant: 'primary', size: 'sm' }),
                      'rounded-xl',
                    )}
                  >
                    <span>Continue Learning</span>
                    <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                  </Link>
                  <Link
                    to="/change-password"
                    className={cn(
                      buttonClasses({ variant: 'outline', size: 'sm' }),
                      'rounded-xl bg-cream',
                    )}
                  >
                    <KeyRound className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>Account Security</span>
                  </Link>
                </div>
              </div>
              <div className="shrink-0 self-center md:self-auto">
                <StudentWelcomeIllustration className="h-32 w-auto sm:h-36" />
              </div>
            </div>
          </section>

          {/* 4 Statistics Cards */}
          <section aria-label="Learning statistics" className="grid gap-3.5 sm:grid-cols-2 xl:grid-cols-4">
            <StatCard
              title="Active Courses"
              value={activeOfferings.length}
              description="Currently enrolled"
              icon={<BookOpen className="h-5 w-5" />}
              tone="lavender"
              to="/student/courses"
            />
            <StatCard
              title="Pending Assessments"
              value={pendingAssessmentsCount}
              description="Quizzes & coding labs"
              icon={<ClipboardList className="h-5 w-5" />}
              tone="mustard"
              to="/student/assessments"
            />
            <StatCard
              title="Completed Assessments"
              value={completedAssessmentsCount}
              description="Passed checkpoints"
              icon={<CheckCircle2 className="h-5 w-5" />}
              tone="purple"
              to="/student/results"
            />
            <StatCard
              title="Best Score"
              value={bestScorePercent}
              description="Highest assessment score"
              icon={<Award className="h-5 w-5" />}
              tone="olive"
              to="/student/results"
            />
          </section>

          {/* My Courses */}
          <section aria-label="My Courses" className="space-y-3.5">
            <SectionHeader
              title="My Courses"
              description="Access your enrolled courses, learning materials, and assessments."
              action={
                offerings.length > 0 ? (
                  <Link
                    to="/student/courses"
                    className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
                  >
                    <span>View All</span>
                    <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                  </Link>
                ) : null
              }
            />

            {activeOfferings.length === 0 ? (
              <EmptyState
                icon={<GraduationCap className="h-6 w-6" aria-hidden="true" />}
                title="No courses yet"
                description="Once you are enrolled in an active course offering, it will appear here."
              />
            ) : (
              <div className="space-y-3">
                {activeOfferings.map((offering) => (
                  <StudentCourseCard
                    key={offering.offeringId}
                    offering={offering}
                    workspace={workspaceMap.get(offering.offeringId)}
                  />
                ))}
              </div>
            )}
          </section>

          {/* Past / Completed / Withdrawn Courses */}
          {historicalOfferings.length > 0 ? (
            <section aria-label="Past Courses" className="space-y-3">
              <SectionHeader
                title="Past Courses"
                description="Completed or withdrawn enrollments remain available in read-only review mode."
              />
              <div className="space-y-3">
                {historicalOfferings.map((offering) => (
                  <StudentCourseCard
                    key={offering.offeringId}
                    offering={offering}
                    workspace={workspaceMap.get(offering.offeringId)}
                  />
                ))}
              </div>
            </section>
          ) : null}

          {/* Recent Quiz & Coding Results */}
          {recentQuizzes.length > 0 || recentCoding.length > 0 ? (
            <section aria-label="Recent Results" className="grid gap-4 lg:grid-cols-2">
              {recentQuizzes.length > 0 ? (
                <div className="rounded-2xl border border-sand-line bg-cream p-5 shadow-sm">
                  <div className="flex items-center justify-between gap-2">
                    <h2 className="font-display text-base font-bold text-charcoal-ink">
                      Recent Quiz Results
                    </h2>
                    <Link
                      to="/student/results"
                      className="text-xs font-semibold text-lavender-deep hover:underline"
                    >
                      View All
                    </Link>
                  </div>
                  <div className="mt-3 space-y-2.5">
                    {recentQuizzes.map((q) => (
                      <Link
                        key={q.assessmentId}
                        to={`/student/offerings/${q.offeringId}`}
                        className="flex items-center justify-between gap-3 rounded-xl border border-sand-line/80 bg-sand-soft/50 p-3 transition-colors hover:border-lavender-border hover:bg-lavender-tint/25"
                      >
                        <div className="min-w-0">
                          <p className="truncate text-sm font-semibold text-charcoal">{q.title}</p>
                          <p className="text-xs text-charcoal-muted">
                            {q.courseLabel} · {q.chapterTitle} · {q.attemptCount} attempt(s)
                          </p>
                        </div>
                        <StatusPill
                          label={
                            q.bestScore !== null
                              ? `${q.bestScore}% · ${q.passed ? 'Passed' : 'In Progress'}`
                              : 'Attempted'
                          }
                          tone={q.passed ? 'success' : 'mustard'}
                        />
                      </Link>
                    ))}
                  </div>
                </div>
              ) : null}

              {recentCoding.length > 0 ? (
                <div className="rounded-2xl border border-sand-line bg-cream p-5 shadow-sm">
                  <div className="flex items-center justify-between gap-2">
                    <h2 className="font-display text-base font-bold text-charcoal-ink">
                      Recent Coding Submissions
                    </h2>
                    <Link
                      to="/student/results"
                      className="text-xs font-semibold text-lavender-deep hover:underline"
                    >
                      View All
                    </Link>
                  </div>
                  <div className="mt-3 space-y-2.5">
                    {recentCoding.map((c) => (
                      <Link
                        key={c.assessmentId}
                        to={`/student/offerings/${c.offeringId}`}
                        className="flex items-center justify-between gap-3 rounded-xl border border-sand-line/80 bg-sand-soft/50 p-3 transition-colors hover:border-lavender-border hover:bg-lavender-tint/25"
                      >
                        <div className="flex min-w-0 items-center gap-2.5">
                          <Code2 className="h-4 w-4 shrink-0 text-lavender-deep" aria-hidden="true" />
                          <div className="min-w-0">
                            <p className="truncate text-sm font-semibold text-charcoal">{c.title}</p>
                            <p className="text-xs text-charcoal-muted">
                              {c.courseLabel} · {c.chapterTitle} · {c.attemptCount} submission(s)
                            </p>
                          </div>
                        </div>
                        <StatusPill
                          label={
                            c.passed
                              ? `${c.bestScore ?? 100}% · Passed`
                              : formatStudentCodingStatus(c.latestStatus)
                          }
                          tone={c.passed ? 'success' : 'mustard'}
                        />
                      </Link>
                    ))}
                  </div>
                </div>
              ) : null}
            </section>
          ) : null}
        </div>

        {/* Right Rail */}
        <aside aria-label="Upcoming assessments and recent activity" className="space-y-4">
          <StudentTermCard academicTerm={primaryOffering?.academicTerm} />
          <StudentUpcomingAssessmentsPanel
            items={upcomingAssessments}
            isLoading={workspaceQueries.some((q) => q.isLoading)}
          />
          <StudentRecentActivityPanel
            items={recentActivities}
            isLoading={workspaceQueries.some((q) => q.isLoading)}
          />
        </aside>
      </div>
    </div>
  );
}
