import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { BookOpen, CheckCircle2, Clock, FileCheck2, Search } from 'lucide-react';
import {
  buttonClasses,
  Card,
  CardContent,
  DataTable,
  MetricCard,
  PageHeader,
  StatusPill,
  type DataTableColumn,
} from '../components/ui';
import { courseStudioService } from '../services/courseStudioService';
import type { CourseSummaryResponse } from '../types/api';

export function AdminAssessmentsPage() {
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState('');

  useEffect(() => {
    document.title = 'Assessments | University Assessment Platform';
  }, []);

  const coursesQuery = useQuery({
    queryKey: ['admin', 'courses'],
    queryFn: () => courseStudioService.listCourses(),
  });

  const offeringsQuery = useQuery({
    queryKey: ['admin', 'offerings'],
    queryFn: () => courseStudioService.listOfferings(),
  });

  const courses = coursesQuery.data ?? [];
  const offerings = offeringsQuery.data ?? [];

  const filtered = useMemo(() => {
    const q = search.trim().toLowerCase();
    return courses.filter((c) => {
      const status = c.latestVersionStatus ?? 'DRAFT';
      if (statusFilter && status !== statusFilter) return false;
      if (!q) return true;
      return c.title.toLowerCase().includes(q) || c.code.toLowerCase().includes(q);
    });
  }, [courses, search, statusFilter]);

  const publishedCount = courses.filter((c) => c.latestVersionStatus === 'PUBLISHED').length;
  const draftCount = courses.length - publishedCount;

  const columns: Array<DataTableColumn<CourseSummaryResponse>> = [
    {
      id: 'course',
      header: 'Course',
      cell: (c) => (
        <div>
          <p className="font-semibold text-[var(--ink)]">{c.title}</p>
          <p className="font-mono text-[10px] text-[var(--muted)]">{c.code}</p>
        </div>
      ),
    },
    {
      id: 'source',
      header: 'Authoring Source',
      cell: (c) => <span className="text-xs text-[var(--muted)]">{c.creationSource}</span>,
    },
    {
      id: 'versions',
      header: 'Versions',
      cell: (c) => (
        <span className="font-mono text-xs text-[var(--ink)]">
          v{c.latestVersionNumber ?? 1} ({c.versionCount} total)
        </span>
      ),
    },
    {
      id: 'status',
      header: 'Assessment Readiness',
      cell: (c) => {
        const st = c.latestVersionStatus ?? 'DRAFT';
        return (
          <StatusPill
            label={st}
            tone={st === 'PUBLISHED' ? 'success' : st === 'ARCHIVED' ? 'neutral' : 'mustard'}
          />
        );
      },
    },
    {
      id: 'updated',
      header: 'Updated',
      cell: (c) => (
        <span className="text-xs text-[var(--muted)]">{new Date(c.updatedAt).toLocaleDateString()}</span>
      ),
    },
    {
      id: 'actions',
      header: '',
      align: 'right',
      cell: () => (
        <Link to="/admin/courses" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
          Manage
        </Link>
      ),
    },
  ];

  return (
    <div className="space-y-5">
      <PageHeader
        title="Assessments"
        description="Manage course quizzes, exams, and Java 21 coding labs across master course versions"
        actions={
          <Link to="/admin/courses" className={buttonClasses({ variant: 'primary' })}>
            Open Course Studio
          </Link>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Master Courses"
          value={courses.length}
          hint="With quizzes & coding labs"
          icon={<FileCheck2 className="h-5 w-5" />}
        />
        <MetricCard
          label="Published Versions"
          value={publishedCount}
          hint="Ready for offerings"
          icon={<CheckCircle2 className="h-5 w-5" />}
          accent="success"
        />
        <MetricCard
          label="Draft / In Review"
          value={draftCount}
          hint="Awaiting review sign-off"
          icon={<Clock className="h-5 w-5" />}
          accent="mustard"
        />
        <MetricCard
          label="Active Offerings"
          value={offerings.length}
          hint="Delivered to cohorts"
          icon={<BookOpen className="h-5 w-5" />}
        />
      </div>

      <Card>
        <CardContent className="flex flex-wrap items-center gap-2.5 p-3.5">
          <div className="relative min-w-[220px] flex-1">
            <Search className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--muted)]" />
            <input
              type="search"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search courses and assessments..."
              className="h-9 w-full rounded-[8px] border border-[var(--line)] bg-[var(--paper)] pl-8 pr-3 text-xs"
            />
          </div>
          <select
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value)}
            className="h-9 rounded-[8px] border border-[var(--line)] bg-[var(--paper)] px-3 text-xs"
          >
            <option value="">All statuses</option>
            <option value="PUBLISHED">Published</option>
            <option value="DRAFT">Draft</option>
            <option value="ARCHIVED">Archived</option>
          </select>
        </CardContent>
      </Card>

      <DataTable
        columns={columns}
        data={filtered}
        getRowKey={(row) => row.id}
        caption="Course assessment readiness"
        isLoading={coursesQuery.isLoading}
        errorMessage={coursesQuery.isError ? 'Unable to load courses.' : null}
        emptyTitle="No matching courses"
        emptyDescription="Create a course in Course Studio to author quizzes and coding assessments."
      />
    </div>
  );
}
