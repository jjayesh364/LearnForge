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
import { VerificationBadge } from '../components/StatusBadge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { useAuth } from '../context/AuthContext';
import { formatDateTime, formatStudentApiError } from '../lib/safeContent';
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
    return <LoadingState label="Loading student workspace and enrolled courses..." rows={4} />;
  }

  if (overviewQuery.error || offeringsQuery.error) {
    const err = overviewQuery.error ?? offeringsQuery.error;
    return (
      <ErrorState
        title="Unable to load student dashboard"
        message={formatStudentApiError(err, 'Unable to load your student courses.')}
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

  const overview = overviewQuery.data;

  return (
    <div className="space-y-8">
      {/* Large Sand Hero: Real Student Progress + Concept D Illustrated Tiles */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">
              Welcome back{user ? `, ${user.name}` : ''} · Learning Portal
            </p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              Student Workspace
            </h1>
            <p className="mt-3 text-sm leading-relaxed text-charcoal-muted">{overview?.message}</p>

            <div className="mt-4">
              <p className="inline-flex items-center rounded-control border border-sand-strong bg-cream px-2.5 py-1 font-mono text-xs text-charcoal">
                Verified Server Role: {overview?.role} ({overview?.phaseStatus})
              </p>
            </div>

            <div className="mt-5 flex flex-wrap gap-2.5">
              {activeOfferings[0] ? (
                <Link
                  to={`/student/offerings/${activeOfferings[0].offeringId}`}
                  className={buttonClasses({ variant: 'primary' })}
                >
                  <GraduationCap className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Resume {activeOfferings[0].courseCode ?? 'Course'}</span>
                  <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Link>
              ) : null}
              <Link to="/change-password" className={buttonClasses({ variant: 'outline' })}>
                <KeyRound className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Security Settings</span>
              </Link>
              <VerificationBadge label="Session Active" />
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01 · ENROLLED</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  {activeOfferings.length} Active {activeOfferings.length === 1 ? 'Course' : 'Courses'}
                </h2>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02 · QUIZZES</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  {recentQuizzes.length} Attempted {recentQuizzes.length === 1 ? 'Quiz' : 'Quizzes'}
                </h2>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03 · JAVA 21</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug">
                  {recentCoding.length} Coding {recentCoding.length === 1 ? 'Lab' : 'Labs'} Run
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
          {/* Active Offerings */}
          <section aria-label="Active course offerings" className="space-y-4">
            <div className="flex flex-wrap items-end justify-between gap-2 border-b border-sand-line pb-3">
              <div>
                <h2 className="font-display text-xl font-bold text-charcoal">Active Course Offerings</h2>
                <p className="mt-0.5 text-xs text-charcoal-muted">
                  Access chapters, learning materials, conceptual quizzes, and Java 21 coding labs.
                </p>
              </div>
              <StatusPill label={`${activeOfferings.length} Active`} tone="lavender" />
            </div>

            {offerings.length === 0 ? (
              <EmptyState
                icon={<BookOpenCheck className="h-5 w-5" aria-hidden="true" />}
                title="No course offerings assigned yet"
                description="Once faculty or an administrator maps you to a published course offering, it will appear here automatically."
              />
            ) : activeOfferings.length === 0 ? (
              <EmptyState
                icon={<BookOpenCheck className="h-5 w-5" aria-hidden="true" />}
                title="No active course offerings"
                description="All current enrollments are historical or archived. Review preserved results in Historical Offerings below."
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
                          <span className="font-mono text-[11px] font-semibold text-lavender-deep">
                            {o.courseCode ?? 'COURSE'} · {o.academicTerm}
                          </span>
                          <StatusPill label="Active Learning" tone="success" withDot />
                        </div>
                        <CardTitle className="mt-1">{o.courseTitle ?? o.offeringTitle}</CardTitle>
                        <CardDescription>{o.offeringTitle}</CardDescription>
                      </CardHeader>
                      <CardContent className="space-y-4">
                        <div>
                          <div className="flex items-center justify-between text-xs text-charcoal">
                            <span>Chapter Progress</span>
                            <span className="font-mono font-semibold">
                              {completed}/{total} completed ({o.unlockedChapters} unlocked)
                            </span>
                          </div>
                          <div className="mt-1.5 h-2 w-full overflow-hidden rounded-control bg-sand">
                            <div className="h-full bg-lavender" style={{ width: `${pct}%` }} />
                          </div>
                        </div>

                        <div className="space-y-1 text-xs text-charcoal-muted">
                          {nextUnlockedChapter ? (
                            <p>
                              Next unlocked:{' '}
                              <span className="font-medium text-charcoal">
                                Ch. {nextUnlockedChapter.chapterOrder} · {nextUnlockedChapter.title}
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
                          <span>Open Course Workspace</span>
                          <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                        </Link>
                      </CardContent>
                    </Card>
                  );
                })}
              </div>
            )}
          </section>

          {/* Historical / Inactive Offerings */}
          {historicalOfferings.length > 0 ? (
            <section aria-label="Historical course offerings" className="space-y-4">
              <div className="flex flex-wrap items-end justify-between gap-2 border-b border-sand-line pb-3">
                <div>
                  <h2 className="flex items-center gap-2 font-display text-xl font-bold text-charcoal">
                    <History className="h-5 w-5 text-charcoal-subtle" aria-hidden="true" />
                    <span>Historical &amp; Past Offerings</span>
                  </h2>
                  <p className="mt-0.5 text-xs text-charcoal-muted">
                    Dropped, transferred-out, or archived offerings remain read-only so your past scores and code
                    stay preserved.
                  </p>
                </div>
                <StatusPill label={`${historicalOfferings.length} Historical`} tone="neutral" />
              </div>

              <div className="grid gap-4 md:grid-cols-2">
                {historicalOfferings.map((o) => (
                  <Card key={o.offeringId} className="bg-sand-soft">
                    <CardHeader>
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono text-[11px] font-semibold text-charcoal-subtle">
                          {o.courseCode ?? 'HISTORICAL'} · {o.academicTerm}
                        </span>
                        <StatusPill
                          label={`${o.enrollmentStatus} · ${o.offeringStatus}`}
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
                          Read-only historical record
                          {o.endedAt ? ` · Ended ${formatDateTime(o.endedAt)}` : ''}
                        </span>
                      </p>
                      <Link
                        to={`/student/offerings/${o.offeringId}`}
                        className={buttonClasses({ variant: 'outline', size: 'sm' })}
                      >
                        <span>View Historical Results</span>
                        <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                      </Link>
                    </CardContent>
                  </Card>
                ))}
              </div>
            </section>
          ) : null}
        </div>

        {/* Right Sidebar: Recent Quiz & Coding Results + Dual-Gate Policy */}
        <aside className="space-y-6 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <div className="space-y-3">
            <h2 className="font-display text-lg font-bold text-charcoal">Recent Quiz Results</h2>
            {recentQuizzes.length === 0 ? (
              <p className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs text-charcoal-muted">
                No quiz attempts recorded yet.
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
                      <span className="font-mono text-[11px] font-semibold text-charcoal-subtle">
                        {q.courseLabel} · {q.chapterTitle}
                      </span>
                      <StatusPill
                        label={
                          q.bestScore !== null
                            ? `${q.bestScore}% · ${q.passed ? 'PASS' : 'FAIL'}`
                            : `${q.attemptCount} attempts`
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
            <h2 className="font-display text-lg font-bold text-charcoal">Recent Coding Submissions</h2>
            {recentCoding.length === 0 ? (
              <p className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs text-charcoal-muted">
                No Java 21 coding submissions recorded yet.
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
                      <span className="font-mono text-[11px] font-semibold text-charcoal-subtle">
                        {c.courseLabel} · {c.chapterTitle}
                      </span>
                      <StatusPill
                        label={
                          c.latestStatus
                            ? `${c.latestStatus}${c.bestScore !== null ? ` (${c.bestScore}%)` : ''}`
                            : 'Submitted'
                        }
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

          <div className="bg-sand p-4 text-xs">
            <p className="font-display text-sm font-bold text-charcoal">Dual-Gate Chapter Unlock</p>
            <p className="mt-1 leading-relaxed text-charcoal-muted">
              Every chapter after Chapter 1 unlocks once you pass both its preceding chapter&apos;s required Quiz and
              Java 21 Coding Assessment on the current offering version.
            </p>
            <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 font-mono text-[11px] font-semibold text-charcoal">
              <span className="h-2 w-2 rounded-full bg-lavender" aria-hidden="true" />
              Authoritative Server Gate
            </span>
          </div>
        </aside>
      </div>
    </div>
  );
}
