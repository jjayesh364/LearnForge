import { useEffect, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BarChart3, BookOpen, Code2, FileCheck2, Users } from 'lucide-react';
import { FacultyProgressBar, FacultyStatCard } from '../../components/faculty';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';

export function FacultyAnalyticsPage() {
  const [selectedOfferingId, setSelectedOfferingId] = useState('');

  useEffect(() => {
    document.title = 'Reports & Analytics | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const selectedOffering = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

  const previewQuery = useQuery({
    queryKey: ['faculty', 'version-preview', selectedOffering?.currentCourseVersionId],
    enabled: Boolean(selectedOffering?.currentCourseVersionId),
    queryFn: () => facultyControlPlaneService.previewVersion(selectedOffering!.currentCourseVersionId),
  });

  const progressQuery = useQuery({
    queryKey: ['faculty', 'offering-progress', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.getOfferingProgress(selectedOffering!.id),
  });

  const metrics = useMemo(() => {
    const progress = progressQuery.data;
    if (!progress) return null;

    const activeEnrollments = progress.enrollments.filter((e) => e.status === 'ACTIVE').length;
    const totalEnrollments = progress.enrollments.length;

    const quizCount = progress.quizAttempts.length;
    const quizPassed = progress.quizAttempts.filter((a) => a.adjustedPassed ?? a.passed).length;
    const avgQuizScore =
      quizCount > 0
        ? Math.round(
            progress.quizAttempts.reduce(
              (sum, a) => sum + (a.adjustedScorePercent ?? a.scorePercent),
              0,
            ) / quizCount,
          )
        : 0;

    const codingCount = progress.codingSubmissions.length;
    const codingPassed = progress.codingSubmissions.filter((s) => s.passed).length;
    const avgCodingScore =
      codingCount > 0
        ? Math.round(
            progress.codingSubmissions.reduce((sum, s) => sum + s.scorePercent, 0) / codingCount,
          )
        : 0;

    return {
      activeEnrollments,
      totalEnrollments,
      unlocksCount: progress.unlocks.length,
      quizCount,
      quizPassed,
      avgQuizScore,
      codingCount,
      codingPassed,
      avgCodingScore,
    };
  }, [progressQuery.data]);

  const chapterBreakdown = useMemo(() => {
    const chapters = previewQuery.data?.chapters ?? [];
    const unlocks = progressQuery.data?.unlocks ?? [];
    const quizzes = progressQuery.data?.quizAttempts ?? [];
    const activeCount = metrics?.activeEnrollments ?? 0;

    return chapters.map((entry) => {
      const chapterUnlocks = unlocks.filter((u) => u.chapterId === entry.chapter.id).length;
      const chapterQuizzes = quizzes.filter((q) => q.chapterId === entry.chapter.id);
      const chapterQuizPass = chapterQuizzes.filter((q) => q.adjustedPassed ?? q.passed).length;
      const unlockRate = activeCount > 0 ? Math.min(100, Math.round((chapterUnlocks / activeCount) * 100)) : 0;

      return {
        id: entry.chapter.id,
        label: `Ch. ${entry.chapter.chapterOrder}: ${entry.chapter.title}`,
        assessmentsCount: entry.assessments.length,
        unlocksCount: chapterUnlocks,
        unlockRate,
        quizAttempts: chapterQuizzes.length,
        quizPassed: chapterQuizPass,
      };
    });
  }, [previewQuery.data, progressQuery.data, metrics]);

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading analytics..." rows={4} />;
  }

  if (offeringsQuery.isError) {
    return <ErrorState message="Unable to load offering analytics." />;
  }

  if (!selectedOffering) {
    return (
      <div className="space-y-6 animate-faculty-enter">
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">
          Reports &amp; Analytics
        </h1>
        <EmptyState
          icon={<BarChart3 className="h-6 w-6" aria-hidden="true" />}
          title="No offerings available for reporting"
          description="Once you have an active offering, enrollment, quiz, and coding lab metrics appear here."
        />
      </div>
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">
            Reports &amp; Analytics
          </h1>
          <p className="mt-1 text-sm text-charcoal-muted">
            Live cohort engagement, chapter progression, and assessment performance within your authorized offerings.
          </p>
        </div>
        <select
          aria-label="Select offering for analytics"
          value={selectedOffering.id}
          onChange={(e) => setSelectedOfferingId(e.target.value)}
          className="rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs font-semibold text-charcoal"
        >
          {offerings.map((o) => (
            <option key={o.id} value={o.id}>
              {o.courseCode} · {o.title} ({o.academicTerm})
            </option>
          ))}
        </select>
      </div>

      {progressQuery.isLoading ? (
        <LoadingState label="Computing offering metrics..." rows={4} />
      ) : progressQuery.isError || !metrics ? (
        <ErrorState message="Unable to retrieve offering progress metrics." />
      ) : (
        <>
          <div className="grid gap-3.5 sm:grid-cols-2 xl:grid-cols-4">
            <FacultyStatCard
              title="Active Enrollments"
              value={metrics.activeEnrollments}
              description={`${metrics.totalEnrollments} total roster records`}
              icon={<Users className="h-5 w-5" />}
              tone="olive"
            />
            <FacultyStatCard
              title="Chapter Unlocks"
              value={metrics.unlocksCount}
              description="Student progression milestones"
              icon={<BookOpen className="h-5 w-5" />}
              tone="lavender"
            />
            <FacultyStatCard
              title="Quiz Attempts"
              value={metrics.quizCount}
              description={`${metrics.quizPassed} passed · ${metrics.avgQuizScore}% avg`}
              icon={<FileCheck2 className="h-5 w-5" />}
              tone="mustard"
            />
            <FacultyStatCard
              title="Coding Submissions"
              value={metrics.codingCount}
              description={`${metrics.codingPassed} passed · ${metrics.avgCodingScore}% avg`}
              icon={<Code2 className="h-5 w-5" />}
              tone="purple"
            />
          </div>

          <Card className="rounded-2xl">
            <CardHeader>
              <div>
                <CardTitle>Chapter-Wise Progression &amp; Quiz Outcomes</CardTitle>
                <CardDescription>
                  Derived directly from student chapter unlocks and submitted attempts.
                </CardDescription>
              </div>
            </CardHeader>
            <CardContent>
              <DataTable
                caption="Chapter-wise student unlocks and quiz pass rates"
                columns={[
                  {
                    id: 'chapter',
                    header: 'Chapter',
                    cell: (r) => <span className="font-semibold text-charcoal">{r.label}</span>,
                  },
                  {
                    id: 'assessments',
                    header: 'Assessments',
                    cell: (r) => <span className="font-mono text-xs">{r.assessmentsCount}</span>,
                  },
                  {
                    id: 'unlocks',
                    header: 'Student Unlocks',
                    cell: (r) => (
                      <div className="min-w-[140px]">
                        <FacultyProgressBar
                          value={r.unlockRate}
                          label={`${r.unlocksCount} unlocked`}
                          showPercent
                          tone="lavender"
                        />
                      </div>
                    ),
                  },
                  {
                    id: 'quizzes',
                    header: 'Quiz Pass / Attempts',
                    cell: (r) => (
                      <StatusPill
                        label={`${r.quizPassed} / ${r.quizAttempts}`}
                        tone={r.quizAttempts > 0 ? 'success' : 'neutral'}
                      />
                    ),
                  },
                ]}
                data={chapterBreakdown}
                getRowKey={(r) => r.id}
                emptyTitle="No chapters in offering"
                emptyDescription="Chapters appear once defined on the offering's course version."
              />
            </CardContent>
          </Card>
        </>
      )}
    </div>
  );
}
