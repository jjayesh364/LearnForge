import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import { ArrowRight, CheckCircle2, ClipboardList, Code2, Lock } from 'lucide-react';
import { SearchBar } from '../../components/ui/PortalPrimitives';
import { buttonClasses } from '../../components/ui/Button';
import { Card, CardContent } from '../../components/ui/Card';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { cn } from '../../lib/cn';
import { formatDateTime, formatStudentApiError } from '../../lib/safeContent';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

interface AssessmentCatalogRow {
  id: string;
  offeringId: string;
  courseLabel: string;
  chapterLabel: string;
  title: string;
  assessmentType: 'QUIZ' | 'CODING';
  passingScorePercent: number;
  required: boolean;
  unlocked: boolean;
  dueAt: string | null;
  passed: boolean | null;
  bestScore: number | null;
  attemptCount: number;
}

export function StudentAssessmentsPage() {
  const [search, setSearch] = useState('');
  const [typeFilter, setTypeFilter] = useState<'ALL' | 'QUIZ' | 'CODING'>('ALL');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'PENDING' | 'PASSED'>('ALL');

  useEffect(() => {
    document.title = 'Assessments | LearnForge';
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

  const rows = useMemo<AssessmentCatalogRow[]>(() => {
    const items: AssessmentCatalogRow[] = [];
    workspaceQueries.forEach((wq) => {
      const ws: StudentWorkspaceResponse | undefined = wq.data;
      if (!ws) return;
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        for (const a of ch.assessments) {
          if (!a.active) continue;
          items.push({
            id: a.assessmentId,
            offeringId: ws.offering.offeringId,
            courseLabel,
            chapterLabel: `Ch. ${ch.chapterOrder}: ${ch.title}`,
            title: a.title,
            assessmentType: a.assessmentType === 'CODING' ? 'CODING' : 'QUIZ',
            passingScorePercent: a.passingScorePercent,
            required: a.required,
            unlocked: ch.unlocked,
            dueAt: ch.deadline?.dueAt ?? null,
            passed: a.passedEffectively,
            bestScore: a.bestEffectiveScorePercent,
            attemptCount: a.attemptCount,
          });
        }
      }
    });
    return items;
  }, [workspaceQueries]);

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return rows.filter((r) => {
      if (typeFilter !== 'ALL' && r.assessmentType !== typeFilter) return false;
      if (statusFilter === 'PASSED' && r.passed !== true) return false;
      if (statusFilter === 'PENDING' && r.passed === true) return false;
      if (!q) return true;
      return (
        r.title.toLowerCase().includes(q) ||
        r.courseLabel.toLowerCase().includes(q) ||
        r.chapterLabel.toLowerCase().includes(q)
      );
    });
  }, [rows, typeFilter, statusFilter, search]);

  if (offeringsQuery.isLoading || workspaceQueries.some((q) => q.isLoading)) {
    return <LoadingState label="Loading your assessments..." rows={4} />;
  }

  if (offeringsQuery.error) {
    return (
      <ErrorState
        message={formatStudentApiError(offeringsQuery.error, 'Unable to load assessments.')}
      />
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div>
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">Assessments</h1>
        <p className="mt-1 text-sm text-charcoal-muted">
          View all quizzes and Java coding labs across your enrolled courses.
        </p>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <SearchBar
          value={search}
          onChange={setSearch}
          placeholder="Search assessments by title, course, or chapter..."
          ariaLabel="Search assessments"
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
                {t === 'ALL' ? 'All Types' : t === 'QUIZ' ? 'Quizzes' : 'Coding Labs'}
              </button>
            ))}
          </div>
          <select
            aria-label="Filter by completion status"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as 'ALL' | 'PENDING' | 'PASSED')}
            className="rounded-xl border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal"
          >
            <option value="ALL">All Statuses</option>
            <option value="PENDING">Pending</option>
            <option value="PASSED">Passed</option>
          </select>
        </div>
      </div>

      {filtered.length === 0 ? (
        <EmptyState
          icon={<ClipboardList className="h-6 w-6" aria-hidden="true" />}
          title="No matching assessments"
          description="Adjust your filters or enroll in an active course to view assessments."
        />
      ) : (
        <div className="space-y-3">
          {filtered.map((item) => (
            <Card key={item.id} className="rounded-2xl bg-cream transition-shadow hover:shadow-sm">
              <CardContent className="flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between">
                <div className="flex min-w-0 items-start gap-3">
                  <div
                    aria-hidden="true"
                    className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-lavender-tint text-lavender-deep"
                  >
                    {item.assessmentType === 'CODING' ? (
                      <Code2 className="h-5 w-5" />
                    ) : (
                      <CheckCircle2 className="h-5 w-5" />
                    )}
                  </div>
                  <div className="min-w-0">
                    <div className="flex flex-wrap items-center gap-2 text-xs text-charcoal-muted">
                      <span className="font-mono font-semibold text-charcoal">{item.courseLabel}</span>
                      <span aria-hidden="true">·</span>
                      <span>{item.chapterLabel}</span>
                      <StatusPill
                        label={item.assessmentType === 'CODING' ? 'Coding Lab' : 'Quiz'}
                        tone={item.assessmentType === 'CODING' ? 'lavender' : 'mustard'}
                      />
                      {!item.unlocked ? (
                        <StatusPill label="Locked" tone="neutral" icon={<Lock className="h-3 w-3" />} />
                      ) : null}
                    </div>
                    <h2 className="mt-0.5 truncate font-display text-base font-bold text-charcoal-ink">
                      {item.title}
                    </h2>
                    <p className="mt-0.5 text-xs text-charcoal-muted">
                      Pass threshold: {item.passingScorePercent}%
                      {item.dueAt ? ` · Due ${formatDateTime(item.dueAt)}` : ''}
                      {item.attemptCount > 0 ? ` · ${item.attemptCount} attempt(s)` : ''}
                    </p>
                  </div>
                </div>

                <div className="flex items-center gap-2.5 self-end sm:self-center">
                  {item.passed === true ? (
                    <StatusPill
                      label={item.bestScore !== null ? `Passed (${item.bestScore}%)` : 'Passed'}
                      tone="success"
                    />
                  ) : item.bestScore !== null ? (
                    <StatusPill label={`Best: ${item.bestScore}%`} tone="mustard" />
                  ) : null}
                  <Link
                    to={`/student/offerings/${item.offeringId}`}
                    className={cn(
                      buttonClasses({ variant: item.unlocked ? 'primary' : 'outline', size: 'sm' }),
                      'rounded-xl',
                    )}
                  >
                    <span>{item.unlocked ? 'Open' : 'View'}</span>
                    <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                  </Link>
                </div>
              </CardContent>
            </Card>
          ))}
        </div>
      )}
    </div>
  );
}
