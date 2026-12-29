import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQueries, useQuery } from '@tanstack/react-query';
import { CheckCircle2, Clock, FileCheck2, Users } from 'lucide-react';
import {
  buttonClasses,
  DataTable,
  ErrorState,
  LoadingState,
  MetricCard,
  PageHeader,
  StatusPill,
  type DataTableColumn,
} from '../../components/ui';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';
import type { OfferingProgressResponse } from '../../types/api';

interface MarkingRow {
  id: string;
  offeringId: string;
  courseLabel: string;
  offeringTitle: string;
  enrolledCount: number;
  submissionsCount: number;
  avgScorePercent: number | null;
  status: string;
}

export function FacultyMarkingPage() {
  const [selectedStatus, setSelectedStatus] = useState('');

  useEffect(() => {
    document.title = 'Marking & Submissions | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const progressQueries = useQueries({
    queries: offerings.map((o) => ({
      queryKey: ['faculty', 'offering-progress', o.id],
      queryFn: () => facultyControlPlaneService.getOfferingProgress(o.id),
      enabled: offerings.length > 0,
    })),
  });

  const rows = useMemo<MarkingRow[]>(() => {
    return offerings.map((o, idx) => {
      const prog: OfferingProgressResponse | undefined = progressQueries[idx]?.data;
      const enrollments = prog?.enrollments ?? [];
      const quizScores = (prog?.quizAttempts ?? [])
        .map((q) => q.scorePercent)
        .filter((v): v is number => typeof v === 'number');
      const codingScores = (prog?.codingSubmissions ?? [])
        .map((c) => c.scorePercent)
        .filter((v): v is number => typeof v === 'number');
      const allScores = [...quizScores, ...codingScores];
      const avg =
        allScores.length > 0
          ? Math.round(allScores.reduce((a, b) => a + b, 0) / allScores.length)
          : null;
      return {
        id: o.id,
        offeringId: o.id,
        courseLabel: o.courseCode || o.academicTerm,
        offeringTitle: o.title,
        enrolledCount: enrollments.length,
        submissionsCount: (prog?.quizAttempts.length ?? 0) + (prog?.codingSubmissions.length ?? 0),
        avgScorePercent: avg,
        status: o.status,
      };
    });
  }, [offerings, progressQueries]);

  const filtered = useMemo(
    () => (selectedStatus ? rows.filter((r) => r.status === selectedStatus) : rows),
    [rows, selectedStatus],
  );

  const totalEnrolled = rows.reduce((sum, r) => sum + r.enrolledCount, 0);
  const totalSubmissions = rows.reduce((sum, r) => sum + r.submissionsCount, 0);

  const columns: Array<DataTableColumn<MarkingRow>> = [
    {
      id: 'offering',
      header: 'Offering',
      cell: (r) => (
        <div>
          <p className="font-semibold text-[var(--ink)]">{r.offeringTitle}</p>
          <p className="font-mono text-[10px] text-[var(--muted)]">{r.courseLabel}</p>
        </div>
      ),
    },
    {
      id: 'enrolled',
      header: 'Enrolled Students',
      cell: (r) => <span className="font-mono text-xs">{r.enrolledCount}</span>,
    },
    {
      id: 'progress',
      header: 'Submissions',
      cell: (r) => <span className="font-mono text-xs">{r.submissionsCount}</span>,
    },
    {
      id: 'avg',
      header: 'Average Score',
      cell: (r) => (
        <span className="font-mono text-xs">
          {r.avgScorePercent !== null ? `${r.avgScorePercent}%` : '—'}
        </span>
      ),
    },
    {
      id: 'status',
      header: 'Status',
      cell: (r) => (
        <StatusPill
          label={r.status}
          tone={r.status === 'ACTIVE' ? 'success' : r.status === 'DRAFT' ? 'mustard' : 'neutral'}
        />
      ),
    },
    {
      id: 'action',
      header: '',
      align: 'right',
      cell: () => (
        <Link to="/faculty/control-plane" className={buttonClasses({ variant: 'primary', size: 'sm' })}>
          Review in Control Plane
        </Link>
      ),
    },
  ];

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading marking queues..." rows={5} />;
  }

  if (offeringsQuery.isError) {
    return <ErrorState message="Unable to load faculty offerings for marking." />;
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="Marking & Submissions"
        description="Review student progress, assessment scores, and offering completion"
        actions={
          <Link to="/faculty/control-plane" className={buttonClasses({ variant: 'primary' })}>
            Open Control Plane
          </Link>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Assigned Offerings"
          value={rows.length}
          hint="Active & scheduled"
          icon={<FileCheck2 className="h-5 w-5" />}
        />
        <MetricCard
          label="Enrolled Students"
          value={totalEnrolled}
          hint="Across offerings"
          icon={<Users className="h-5 w-5" />}
        />
        <MetricCard
          label="Recorded Submissions"
          value={totalSubmissions}
          hint="Quiz & coding attempts"
          icon={<CheckCircle2 className="h-5 w-5" />}
          accent="success"
        />
        <MetricCard
          label="Filter Status"
          value={selectedStatus || 'ALL'}
          hint="Offering filter"
          icon={<Clock className="h-5 w-5" />}
        />
      </div>

      <div className="flex items-center gap-2">
        <select
          value={selectedStatus}
          onChange={(e) => setSelectedStatus(e.target.value)}
          className="h-9 rounded-[8px] border border-[var(--line)] bg-[var(--paper)] px-3 text-xs"
        >
          <option value="">All offering statuses</option>
          <option value="ACTIVE">Active</option>
          <option value="UPCOMING">Upcoming</option>
          <option value="ARCHIVED">Archived</option>
        </select>
      </div>

      <DataTable
        columns={columns}
        data={filtered}
        getRowKey={(r) => r.id}
        caption="Offering submissions and marking summary"
        emptyTitle="No assigned offerings"
        emptyDescription="Assigned course offerings and student progress will appear here."
      />
    </div>
  );
}
