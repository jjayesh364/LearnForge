import { useEffect, useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BarChart3, BookOpen, CheckCircle2, GraduationCap, ShieldCheck } from 'lucide-react';
import {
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
import { adminService } from '../services/adminService';
import { courseStudioService } from '../services/courseStudioService';

export function AdminAnalyticsPage() {
  useEffect(() => {
    document.title = 'Analytics | University Assessment Platform';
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

  const auditTrend = useMemo(() => {
    const logs = data?.recentAuditLogs ?? [];
    if (logs.length === 0) {
      return { points: [0, 0, 0, 0], labels: ['Day 1', 'Day 2', 'Day 3', 'Today'] };
    }
    const counts = new Map<string, number>();
    for (const log of [...logs].reverse()) {
      const key = new Date(log.createdAt).toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
      counts.set(key, (counts.get(key) ?? 0) + 1);
    }
    const labels = Array.from(counts.keys()).slice(-6);
    const points = labels.map((l) => counts.get(l) ?? 0);
    return {
      points: points.length >= 2 ? points : [0, ...points],
      labels: labels.length >= 2 ? labels : ['Start', ...labels],
    };
  }, [data?.recentAuditLogs]);

  if (dashboardQuery.isLoading) {
    return <LoadingState label="Loading platform analytics..." rows={5} />;
  }

  if (dashboardQuery.isError || !data) {
    return <ErrorState message="Unable to load platform analytics." />;
  }

  const activeRate = data.totalUsers > 0 ? Math.round((data.activeUsers / data.totalUsers) * 100) : 0;
  const publishedCourses = courses.filter((c) => c.latestVersionStatus === 'PUBLISHED').length;
  const publishedRate = courses.length > 0 ? Math.round((publishedCourses / courses.length) * 100) : 0;
  const aiCourses = courses.filter((c) => c.creationSource === 'AI_GENERATED').length;
  const aiRate = courses.length > 0 ? Math.round((aiCourses / courses.length) * 100) : 0;

  return (
    <div className="space-y-5">
      <PageHeader
        title="Analytics"
        description="Platform-wide directory health, curriculum readiness, and operational activity"
      />

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
        <MetricCard
          label="Active Account Rate"
          value={`${activeRate}%`}
          hint={`${data.activeUsers} of ${data.totalUsers} accounts`}
          icon={<ShieldCheck className="h-5 w-5" />}
          accent="success"
        />
        <MetricCard
          label="Published Curriculum"
          value={`${publishedRate}%`}
          hint={`${publishedCourses} of ${courses.length} courses`}
          icon={<CheckCircle2 className="h-5 w-5" />}
        />
        <MetricCard
          label="Total Learners"
          value={data.totalStudents}
          hint={`${data.totalFaculty} faculty instructors`}
          icon={<GraduationCap className="h-5 w-5" />}
        />
        <MetricCard
          label="Active Offerings"
          value={offerings.length}
          hint={`${aiCourses} AI-authored courses`}
          icon={<BarChart3 className="h-5 w-5" />}
        />
      </div>

      <div className="grid grid-cols-1 gap-3.5 lg:grid-cols-[1.4fr_1fr]">
        <Card>
          <CardContent>
            <h2 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Audit activity over time</h2>
            <SparklineAreaChart points={auditTrend.points} labels={auditTrend.labels} />
          </CardContent>
        </Card>

        <Card>
          <CardContent>
            <h2 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Curriculum &amp; adoption breakdown</h2>
            <ProgressRow label="Active users" valueText={`${activeRate}%`} percent={activeRate} />
            <ProgressRow label="Published courses" valueText={`${publishedRate}%`} percent={publishedRate} color="#18734b" />
            <ProgressRow label="AI-generated courses" valueText={`${aiRate}%`} percent={aiRate} />
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardContent>
          <div className="mb-3 flex items-center gap-2">
            <BookOpen className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
            <h2 className="font-display text-base font-bold text-[var(--ink)]">Course inventory snapshot</h2>
          </div>
          {courses.length === 0 ? (
            <p className="text-xs text-[var(--muted)]">No courses created yet.</p>
          ) : (
            <DetailList
              items={courses.slice(0, 6).map((c) => ({
                id: c.id,
                label: `${c.code} · ${c.title}`,
                value: `${c.latestVersionStatus ?? 'DRAFT'} (v${c.latestVersionNumber ?? 1})`,
              }))}
            />
          )}
        </CardContent>
      </Card>
    </div>
  );
}
