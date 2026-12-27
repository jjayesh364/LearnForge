import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import { Award, CheckCircle2, Code2, FileCheck2 } from 'lucide-react';
import { SearchBar } from '../../components/ui/PortalPrimitives';
import { StatCard } from '../../components/ui/StatCard';
import { buttonClasses } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { cn } from '../../lib/cn';
import { formatStudentApiError } from '../../lib/safeContent';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

interface ResultRow {
  id: string;
  offeringId: string;
  courseLabel: string;
  chapterLabel: string;
  title: string;
  assessmentType: 'QUIZ' | 'CODING';
  attemptCount: number;
  bestScore: number | null;
  passed: boolean | null;
}

export function StudentResultsPage() {
  const [search, setSearch] = useState('');
  const [typeFilter, setTypeFilter] = useState<'ALL' | 'QUIZ' | 'CODING'>('ALL');
  const [outcomeFilter, setOutcomeFilter] = useState<'ALL' | 'PASSED' | 'IN_PROGRESS'>('ALL');

  useEffect(() => {
    document.title = 'Assessment Results | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const workspaceQueries = useQueries({
    queries: offerings.map((o) => ({
      queryKey: ['student', 'workspace', o.offeringId],
      queryFn: () => studentLearningService.getWorkspace(o.offeringId),
      enabled: offerings.length > 0,
    })),
  });

  const attemptedRows = useMemo<ResultRow[]>(() => {
    const list: ResultRow[] = [];
    workspaceQueries.forEach((wq) => {
      const ws: StudentWorkspaceResponse | undefined = wq.data;
      if (!ws) return;
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        for (const a of ch.assessments) {
          if (a.attemptCount <= 0) continue;
          list.push({
            id: a.assessmentId,
            offeringId: ws.offering.offeringId,
            courseLabel,
            chapterLabel: `Ch. ${ch.chapterOrder}: ${ch.title}`,
            title: a.title,
            assessmentType: a.assessmentType === 'CODING' ? 'CODING' : 'QUIZ',
            attemptCount: a.attemptCount,
            bestScore: a.bestEffectiveScorePercent,
            passed: a.passedEffectively,
          });
        }
      }
    });
    return list;
  }, [workspaceQueries]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return attemptedRows.filter((r) => {
      if (typeFilter !== 'ALL' && r.assessmentType !== typeFilter) return false;
      if (outcomeFilter === 'PASSED' && r.passed !== true) return false;
      if (outcomeFilter === 'IN_PROGRESS' && r.passed === true) return false;
      if (!q) return true;
      return (
        r.title.toLowerCase().includes(q) ||
        r.courseLabel.toLowerCase().includes(q) ||
        r.chapterLabel.toLowerCase().includes(q)
      );
    });
  }, [attemptedRows, typeFilter, outcomeFilter, search]);

  const passedCount = attemptedRows.filter((r) => r.passed === true).length;
  const scoredRows = attemptedRows.filter((r) => r.bestScore !== null);
  const avgScore =
    scoredRows.length > 0
      ? Math.round(scoredRows.reduce((s, r) => s + (r.bestScore ?? 0), 0) / scoredRows.length)
      : null;

  if (offeringsQuery.isLoading || workspaceQueries.some((q) => q.isLoading)) {
    return <LoadingState label="Loading your assessment results..." rows={4} />;
  }

  if (offeringsQuery.error) {
    return (
      <ErrorState
        message={formatStudentApiError(offeringsQuery.error, 'Unable to load assessment results.')}
      />
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div>
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">
          Assessment Results
        </h1>
        <p className="mt-1 text-sm text-charcoal-muted">
          Review your quiz scores, coding lab outcomes, and attempt counts across courses. Passing all required assessments in a chapter unlocks the next chapter.
        </p>
      </div>

      <div className="grid gap-3.5 sm:grid-cols-3">
        <StatCard
          title="Attempted Assessments"
          value={attemptedRows.length}
          description="Quizzes & coding labs with submissions"
          icon={<FileCheck2 className="h-5 w-5" />}
          tone="lavender"
        />
        <StatCard
          title="Passed Assessments"
          value={passedCount}
          description="Met passing threshold"
          icon={<CheckCircle2 className="h-5 w-5" />}
          tone="olive"
        />
        <StatCard
          title="Average Best Score"
          value={avgScore}
          description="Across scored assessments"
          icon={<Award className="h-5 w-5" />}
          tone="mustard"
        />
      </div>

      <Card className="rounded-2xl">
        <CardHeader>
          <div>
            <CardTitle>Results &amp; Submissions Summary</CardTitle>
            <CardDescription>
              Open any course workspace to inspect individual question reviews or submitted code.
            </CardDescription>
          </div>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <SearchBar
              value={search}
              onChange={setSearch}
              placeholder="Search results by assessment or course..."
              ariaLabel="Search results"
              className="flex-1"
            />
            <div className="flex flex-wrap items-center gap-2">
              <div className="flex items-center gap-1" role="group" aria-label="Type filter">
                {(['ALL', 'QUIZ', 'CODING'] as const).map((t) => (
                  <button
                    key={t}
                    type="button"
                    aria-pressed={typeFilter === t}
                    onClick={() => setTypeFilter(t)}
                    className={cn(
                      'rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors',
                      typeFilter === t
                        ? 'bg-lavender text-cream'
                        : 'border border-sand-line bg-cream text-charcoal-muted hover:text-charcoal',
                    )}
                  >
                    {t === 'ALL' ? 'All' : t === 'QUIZ' ? 'Quizzes' : 'Coding'}
                  </button>
                ))}
              </div>
              <select
                aria-label="Filter by outcome"
                value={outcomeFilter}
                onChange={(e) => setOutcomeFilter(e.target.value as 'ALL' | 'PASSED' | 'IN_PROGRESS')}
                className="rounded-xl border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal"
              >
                <option value="ALL">All Outcomes</option>
                <option value="PASSED">Passed</option>
                <option value="IN_PROGRESS">Needs Improvement</option>
              </select>
            </div>
          </div>

          {attemptedRows.length === 0 ? (
            <EmptyState
              icon={<Code2 className="h-5 w-5" aria-hidden="true" />}
              title="No assessment attempts yet"
              description="Complete a chapter quiz or submit a coding lab to see your results here."
            />
          ) : (
            <DataTable
              caption="Student assessment results"
              columns={[
                {
                  id: 'assessment',
                  header: 'Assessment',
                  cell: (r) => <span className="font-semibold text-charcoal">{r.title}</span>,
                },
                {
                  id: 'course',
                  header: 'Course & Chapter',
                  cell: (r) => (
                    <span className="text-xs text-charcoal-muted">
                      {r.courseLabel} · {r.chapterLabel}
                    </span>
                  ),
                },
                {
                  id: 'type',
                  header: 'Type',
                  cell: (r) => (
                    <StatusPill
                      label={r.assessmentType === 'CODING' ? 'Coding' : 'Quiz'}
                      tone={r.assessmentType === 'CODING' ? 'lavender' : 'mustard'}
                    />
                  ),
                },
                {
                  id: 'attempts',
                  header: 'Attempts',
                  cell: (r) => <span className="font-mono text-xs">{r.attemptCount}</span>,
                },
                {
                  id: 'score',
                  header: 'Best Score',
                  cell: (r) => (
                    <span className="font-mono text-xs font-semibold">
                      {r.bestScore !== null ? `${r.bestScore}%` : '—'}
                    </span>
                  ),
                },
                {
                  id: 'status',
                  header: 'Status',
                  cell: (r) => (
                    <StatusPill
                      label={r.passed ? 'Passed' : 'In Progress'}
                      tone={r.passed ? 'success' : 'mustard'}
                    />
                  ),
                },
                {
                  id: 'action',
                  header: 'Details',
                  cell: (r) => (
                    <Link
                      to={`/student/offerings/${r.offeringId}`}
                      className={cn(buttonClasses({ variant: 'outline', size: 'sm' }), 'rounded-xl')}
                    >
                      Open
                    </Link>
                  ),
                },
              ]}
              data={filtered}
              getRowKey={(r) => r.id}
              emptyTitle="No matching results"
              emptyDescription="Try adjusting your search or filter selections."
            />
          )}
        </CardContent>
      </Card>
    </div>
  );
}
