import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, BookOpen, GraduationCap, Layers, Plus, Users } from 'lucide-react';
import {
  Button,
  buttonClasses,
  Card,
  CardContent,
  DetailList,
  ErrorState,
  LoadingState,
  MetricCard,
  PageHeader,
  ProgressRow,
  SparklineAreaChart,
} from '../components/ui';
import { useAuth } from '../context/AuthContext';
import { adminService } from '../services/adminService';
import { courseStudioService } from '../services/courseStudioService';

export function AdminDashboardPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Admin Dashboard | University Assessment Platform';
  }, []);

  const dashboardQuery = useQuery({
    queryKey: ['admin', 'dashboard'],
    queryFn: () => adminService.getDashboard(),
  });

  const coursesQuery = useQuery({
    queryKey: ['admin', 'courses'],
    queryFn: () => courseStudioService.listCourses(),
  });

  const offeringsQuery = useQuery({
    queryKey: ['admin', 'offerings'],
    queryFn: () => courseStudioService.listOfferings(),
  });

  const data = dashboardQuery.data;
  const courses = coursesQuery.data ?? [];
  const offerings = offeringsQuery.data ?? [];

  const publishedCourses = useMemo(
    () => courses.filter((c) => c.latestVersionStatus === 'PUBLISHED').length,
    [courses],
  );
  const reviewCourses = useMemo(
    () => courses.filter((c) => c.latestVersionStatus === 'DRAFT' || !c.latestVersionStatus).length,
    [courses],
  );
  const activeOfferings = useMemo(
    () => offerings.filter((o) => o.status === 'ACTIVE').length,
    [offerings],
  );

  const activitySeries = useMemo(() => {
    const logs = data?.recentAuditLogs ?? [];
    if (logs.length === 0) {
      return { points: [0, 0, 0, 0, 0], labels: ['Earlier', '', 'Recent', '', 'Latest'] };
    }
    const buckets = new Map<string, number>();
    for (const entry of [...logs].reverse()) {
      const label = new Date(entry.createdAt).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
      buckets.set(label, (buckets.get(label) ?? 0) + 1);
    }
    const labels = Array.from(buckets.keys()).slice(-6);
    const points = labels.map((l) => buckets.get(l) ?? 0);
    return {
      points: points.length >= 2 ? points : [0, ...points],
      labels: labels.length >= 2 ? labels : ['Start', ...labels],
    };
  }, [data?.recentAuditLogs]);

  if (dashboardQuery.isLoading) {
    return <LoadingState label="Loading administrative metrics..." rows={6} />;
  }

  if (dashboardQuery.isError || !data) {
    return (
      <ErrorState
        title="Unable to load dashboard"
        message={
          dashboardQuery.error instanceof Error
            ? dashboardQuery.error.message
            : 'Failed to load administrative overview.'
        }
        action={
          <Button type="button" variant="outline" size="sm" onClick={() => void dashboardQuery.refetch()}>
            Retry
          </Button>
        }
      />
    );
  }

  const activeUserPct = data.totalUsers > 0 ? Math.round((data.activeUsers / data.totalUsers) * 100) : 0;
  const publishedCoursePct = courses.length > 0 ? Math.round((publishedCourses / courses.length) * 100) : 0;
  const reviewCoursePct = courses.length > 0 ? Math.round((reviewCourses / courses.length) * 100) : 0;

  return (
    <div className="space-y-5">
      <PageHeader
        title="Administrative Dashboard"
        description={
          (
            <>
              Platform overview, activity and operational health ·{' '}
              <strong className="font-semibold text-[var(--ink)] tabular-nums">{data.totalUsers}</strong>{' '}
              total accounts{user ? ` · Welcome, ${user.name}` : ''}
            </>
          ) as unknown as string
        }
        actions={
          <>
            <Link to="/admin/locks" className={buttonClasses({ variant: 'outline' })}>
              Review Locks
            </Link>
            <Link to="/admin/users/new" className={buttonClasses({ variant: 'outline' })}>
              Create User
            </Link>
            <Link to="/admin/courses" className={buttonClasses({ variant: 'primary' })}>
              <Plus className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Create Course</span>
            </Link>
          </>
        }
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Students"
          value={data.totalStudents}
          hint={`${data.activeUsers} active of ${data.totalUsers} users`}
          icon={<GraduationCap className="h-5 w-5" />}
          accent="lavender"
        />
        <MetricCard
          label="Faculty"
          value={data.totalFaculty}
          hint={`${data.totalAdmins} administrators`}
          icon={<Users className="h-5 w-5" />}
          accent="lavender"
        />
        <MetricCard
          label="Courses"
          value={courses.length}
          hint={`${publishedCourses} published · ${reviewCourses} in draft`}
          icon={<BookOpen className="h-5 w-5" />}
          accent="lavender"
        />
        <MetricCard
          label="Offerings"
          value={offerings.length}
          hint={`${activeOfferings} active sections`}
          icon={<Layers className="h-5 w-5" />}
          accent="lavender"
        />
      </div>

      <div className="grid grid-cols-1 gap-3.5 lg:grid-cols-[1.4fr_1fr]">
        <Card>
          <CardContent>
            <div className="mb-3 flex items-center justify-between gap-2">
              <h2 className="font-display text-base font-bold text-[var(--ink)]">Platform activity</h2>
              <span className="text-[11px] text-[var(--muted)]">
                Recent audit events ({data.recentAuditLogs.length})
              </span>
            </div>
            <SparklineAreaChart points={activitySeries.points} labels={activitySeries.labels} />
          </CardContent>
        </Card>

        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <h2 className="font-display text-base font-bold text-[var(--ink)]">Needs attention</h2>
              <div className="mt-2 divide-y divide-[var(--line)]">
                <div className="flex items-center gap-3.5 py-2.5">
                  <strong className="font-display text-2xl font-bold text-[var(--purple)] tabular-nums">
                    {data.invitedUsers}
                  </strong>
                  <span className="text-[11px] text-[var(--muted)]">Accounts awaiting activation</span>
                </div>
                <div className="flex items-center gap-3.5 py-2.5">
                  <strong className="font-display text-2xl font-bold text-[var(--purple)] tabular-nums">
                    {reviewCourses}
                  </strong>
                  <span className="text-[11px] text-[var(--muted)]">Courses in draft or review</span>
                </div>
                <div className="flex items-center gap-3.5 py-2.5">
                  <strong className="font-display text-2xl font-bold text-[var(--purple)] tabular-nums">
                    {data.activeLockCount}
                  </strong>
                  <span className="text-[11px] text-[var(--muted)]">Active account locks</span>
                </div>
              </div>
            </div>
            <div className="flex flex-wrap gap-2">
              <Link to="/admin/audit-logs" className={buttonClasses({ variant: 'primary', className: 'w-fit' })}>
                <span>Review activity</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
              <Link to="/admin/locks" className={buttonClasses({ variant: 'outline', className: 'w-fit' })}>
                Review Locks
              </Link>
            </div>
          </CardContent>
        </Card>
      </div>

      <div className="grid grid-cols-1 gap-3.5 lg:grid-cols-3">
        <Card>
          <CardContent>
            <div className="mb-3 flex items-center justify-between gap-2">
              <h2 className="font-display text-base font-bold text-[var(--ink)]">Active offerings</h2>
              <Link to="/admin/offerings" className="text-[11px] font-semibold text-[var(--purple-deep)] hover:underline">
                View all
              </Link>
            </div>
            {offerings.length === 0 ? (
              <p className="py-4 text-[11px] text-[var(--muted)]">No course offerings scheduled yet.</p>
            ) : (
              <DetailList
                items={offerings.slice(0, 4).map((o) => ({
                  id: o.id,
                  label: `${o.courseCode} · ${o.title}`,
                  value: o.academicTerm || o.status,
                }))}
              />
            )}
          </CardContent>
        </Card>

        <Card>
          <CardContent>
            <div className="mb-3 flex items-center justify-between gap-2">
              <h2 className="font-display text-base font-bold text-[var(--ink)]">Recent activity</h2>
              <Link to="/admin/audit-logs" className="text-[11px] font-semibold text-[var(--purple-deep)] hover:underline">
                Audit log
              </Link>
            </div>
            {data.recentAuditLogs.length === 0 ? (
              <p className="py-4 text-[11px] text-[var(--muted)]">No audit events recorded yet.</p>
            ) : (
              <DetailList
                items={data.recentAuditLogs.slice(0, 4).map((entry) => ({
                  id: entry.id,
                  label: `${entry.action} (${entry.entityType})`,
                  value: new Date(entry.createdAt).toLocaleDateString(),
                }))}
              />
            )}
          </CardContent>
        </Card>

        <Card>
          <CardContent>
            <h2 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Platform health</h2>
            <ProgressRow
              label="Active user accounts"
              valueText={`${data.activeUsers} / ${data.totalUsers}`}
              percent={activeUserPct}
            />
            <ProgressRow
              label="Published courses"
              valueText={`${publishedCourses} / ${courses.length}`}
              percent={publishedCoursePct}
            />
            <ProgressRow
              label="Draft / review courses"
              valueText={`${reviewCourses} / ${courses.length}`}
              percent={reviewCoursePct}
            />
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
