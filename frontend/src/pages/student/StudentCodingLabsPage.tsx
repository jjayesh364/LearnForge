import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import { CheckCircle2, Code2 } from 'lucide-react';
import {
  buttonClasses,
  Card,
  CardContent,
  DataTable,
  LoadingState,
  MetricCard,
  PageHeader,
  StatusPill,
  type DataTableColumn,
} from '../../components/ui';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

interface CodingLabRow {
  id: string;
  offeringId: string;
  courseLabel: string;
  chapterTitle: string;
  title: string;
  bestScore: number | null;
  passed: boolean | null;
  unlocked: boolean;
}

export function StudentCodingLabsPage() {
  useEffect(() => {
    document.title = 'Coding Labs | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const workspaceQueries = useQueries({
    queries: offerings.slice(0, 6).map((o) => ({
      queryKey: ['student', 'workspace', o.offeringId],
      queryFn: () => studentLearningService.getWorkspace(o.offeringId),
      enabled: offerings.length > 0,
    })),
  });

  const labs = useMemo<CodingLabRow[]>(() => {
    const rows: CodingLabRow[] = [];
    workspaceQueries.forEach((q) => {
      const ws: StudentWorkspaceResponse | undefined = q.data;
      if (!ws) return;
      const courseLabel = ws.offering.courseCode ?? ws.offering.offeringTitle;
      for (const ch of ws.chapters) {
        for (const a of ch.assessments) {
          if (a.assessmentType === 'CODING') {
            rows.push({
              id: a.assessmentId,
              offeringId: ws.offering.offeringId,
              courseLabel,
              chapterTitle: `Ch ${ch.chapterOrder}: ${ch.title}`,
              title: a.title,
              bestScore: a.bestEffectiveScorePercent,
              passed: a.passedEffectively,
              unlocked: ch.unlocked,
            });
          }
        }
      }
    });
    return rows;
  }, [workspaceQueries]);

  const solvedCount = labs.filter((l) => l.passed === true).length;
  const successRate = labs.length > 0 ? Math.round((solvedCount / labs.length) * 100) : 0;
  const nextLab = labs.find((l) => l.unlocked && l.passed !== true) ?? labs[0];

  const columns: Array<DataTableColumn<CodingLabRow>> = [
    {
      id: 'challenge',
      header: 'Coding Lab',
      cell: (r) => (
        <div>
          <p className="font-semibold text-[var(--ink)]">{r.title}</p>
          <p className="text-[10px] text-[var(--muted)]">
            {r.courseLabel} · {r.chapterTitle}
          </p>
        </div>
      ),
    },
    {
      id: 'lang',
      header: 'Language',
      cell: () => <span className="font-mono text-xs">Java 21</span>,
    },
    {
      id: 'score',
      header: 'Best Score',
      cell: (r) => (
        <span className="font-mono text-xs">{r.bestScore !== null ? `${r.bestScore}%` : '—'}</span>
      ),
    },
    {
      id: 'status',
      header: 'Status',
      cell: (r) => (
        <StatusPill
          label={r.passed ? 'Solved' : r.unlocked ? 'Available' : 'Locked'}
          tone={r.passed ? 'success' : r.unlocked ? 'lavender' : 'neutral'}
        />
      ),
    },
    {
      id: 'action',
      header: '',
      align: 'right',
      cell: (r) => (
        <Link to={`/student/offerings/${r.offeringId}`} className={buttonClasses({ variant: 'outline', size: 'sm' })}>
          {r.passed ? 'Review' : 'Open'}
        </Link>
      ),
    },
  ];

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading coding labs..." rows={4} />;
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="Coding Labs"
        description="Practice Java 21 programming and submit coding challenges"
      />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <StatusPill label="Java 21 Sandbox" tone="success" />
              <h2 className="mt-2 font-display text-xl font-bold text-[var(--ink)]">
                {nextLab ? nextLab.title : 'No coding labs assigned yet'}
              </h2>
              <p className="mt-1 text-xs text-[var(--muted)]">
                {nextLab
                  ? `${nextLab.courseLabel} · ${nextLab.chapterTitle}`
                  : 'Enrolled coding assessments will appear here.'}
              </p>
            </div>
            {nextLab ? (
              <Link
                to={`/student/offerings/${nextLab.offeringId}`}
                className={buttonClasses({ variant: 'primary', className: 'w-fit' })}
              >
                Open coding workspace →
              </Link>
            ) : null}
          </CardContent>
        </Card>

        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
          <MetricCard
            label="Solved"
            value={solvedCount}
            hint={`Of ${labs.length} labs`}
            icon={<Code2 className="h-5 w-5" />}
          />
          <MetricCard
            label="Completion Rate"
            value={`${successRate}%`}
            hint="Passed coding labs"
            icon={<CheckCircle2 className="h-5 w-5" />}
            accent="success"
          />
        </div>
      </div>

      <DataTable
        columns={columns}
        data={labs}
        getRowKey={(r) => r.id}
        caption="Enrolled coding labs"
        emptyTitle="No coding labs available"
        emptyDescription="Your Java 21 coding labs will appear here once enrolled."
      />
    </div>
  );
}
