import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  BarChart3,
  BookOpen,
  CalendarClock,
  CheckCircle2,
  Code2,
  FileText,
  Layers,
  Plus,
  Sparkles,
  Users,
} from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import {
  FacultyAccordion,
  FacultyCourseOfferingCard,
  FacultyProgressBar,
  FacultySectionHeader,
  FacultyStatCard,
  FacultyTermCard,
  FacultyWelcomeIllustration,
  RecentActivityPanel,
  UpcomingDeadlinesPanel,
  type FacultyActivityItem,
  type FacultyDeadlineSummaryItem,
} from '../components/faculty';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { useAuth } from '../context/AuthContext';
import { cn } from '../lib/cn';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import { workspaceService } from '../services/workspaceService';

type OfferingFilter = 'ACTIVE' | 'UPCOMING' | 'COMPLETED';

function formatShortDate(value: string | null | undefined): string {
  if (!value) return '—';
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return date.toLocaleString();
}

function getErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiClientError) {
    if (error.status === 403) {
      return 'Access denied: you are only authorized to view your assigned offerings and permitted courses.';
    }
    return error.message;
  }
  return error instanceof Error ? error.message : fallback;
}

function matchesOfferingFilter(status: string, filter: OfferingFilter): boolean {
  const s = status.toUpperCase();
  if (filter === 'ACTIVE') return s === 'ACTIVE';
  if (filter === 'UPCOMING') return s === 'UPCOMING' || s === 'PLANNED' || s === 'DRAFT';
  return s === 'COMPLETED' || s === 'ARCHIVED';
}

export function FacultyLandingPage() {
  const { user } = useAuth();
  const queryClient = useQueryClient();

  const [offeringFilter, setOfferingFilter] = useState<OfferingFilter>('ACTIVE');
  const [selectedOfferingId, setSelectedOfferingId] = useState('');
  const [selectedGroupId, setSelectedGroupId] = useState('');
  const [openChapterId, setOpenChapterId] = useState<string | null>(null);
  const [deadlineChapterId, setDeadlineChapterId] = useState('');
  const [deadlineDueAt, setDeadlineDueAt] = useState('');
  const [deadlineBlock, setDeadlineBlock] = useState(false);
  const [deadlineReason, setDeadlineReason] = useState('');
  const [deadlineFeedback, setDeadlineFeedback] = useState<{
    variant: 'success' | 'error';
    message: string;
  } | null>(null);

  useEffect(() => {
    document.title = 'Faculty Dashboard | LearnForge';
  }, []);

  const overviewQuery = useQuery({
    queryKey: ['faculty', 'overview'],
    queryFn: () => workspaceService.getFacultyOverview(),
  });

  const coursesQuery = useQuery({
    queryKey: ['faculty', 'courses'],
    queryFn: () => facultyControlPlaneService.listVisibleCourses(),
  });

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const editPermissionsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const offerings = offeringsQuery.data ?? [];
  const courses = coursesQuery.data ?? [];
  const activeEditPermissions = useMemo(
    () => (editPermissionsQuery.data ?? []).filter((p) => p.status === 'ACTIVE'),
    [editPermissionsQuery.data],
  );

  const offeringCounts = useMemo(
    () => ({
      ACTIVE: offerings.filter((o) => matchesOfferingFilter(o.status, 'ACTIVE')).length,
      UPCOMING: offerings.filter((o) => matchesOfferingFilter(o.status, 'UPCOMING')).length,
      COMPLETED: offerings.filter((o) => matchesOfferingFilter(o.status, 'COMPLETED')).length,
    }),
    [offerings],
  );

  const filteredOfferings = useMemo(
    () => offerings.filter((o) => matchesOfferingFilter(o.status, offeringFilter)),
    [offerings, offeringFilter],
  );

  const selectedOffering = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

  const previewQuery = useQuery({
    queryKey: ['faculty', 'version-preview', selectedOffering?.currentCourseVersionId],
    enabled: Boolean(selectedOffering?.currentCourseVersionId),
    queryFn: () => facultyControlPlaneService.previewVersion(selectedOffering!.currentCourseVersionId),
  });

  const enrollmentsQuery = useQuery({
    queryKey: ['faculty', 'offering-enrollments', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.listEnrollments(selectedOffering!.id),
  });

  const offeringGroupsQuery = useQuery({
    queryKey: ['faculty', 'offering-groups', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.listOfferingGroups(selectedOffering!.id),
  });

  const mappedGroups = offeringGroupsQuery.data ?? [];
  const activeGroup = useMemo(
    () => mappedGroups.find((g) => g.groupId === selectedGroupId) ?? mappedGroups[0] ?? null,
    [mappedGroups, selectedGroupId],
  );

  const groupMembersQuery = useQuery({
    queryKey: ['faculty', 'offering-group-members', selectedOffering?.id, activeGroup?.groupId],
    enabled: Boolean(selectedOffering?.id && activeGroup?.groupId),
    queryFn: () =>
      facultyControlPlaneService.listMappedGroupMembers(selectedOffering!.id, activeGroup!.groupId),
  });

  const deadlinesQuery = useQuery({
    queryKey: ['faculty', 'offering-deadlines', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.listDeadlines(selectedOffering!.id),
  });

  const progressQuery = useQuery({
    queryKey: ['faculty', 'offering-progress', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.getOfferingProgress(selectedOffering!.id),
  });

  const upsertDeadlineMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering) throw new Error('Select an offering first.');
      if (!deadlineChapterId) throw new Error('Select a chapter.');
      if (!deadlineDueAt) throw new Error('Choose a due date and time.');
      const isoDueAt = new Date(deadlineDueAt).toISOString();
      return facultyControlPlaneService.upsertDeadline(selectedOffering.id, {
        chapterId: deadlineChapterId,
        dueAt: isoDueAt,
        blockAfterDeadline: deadlineBlock,
        changeReason: deadlineReason.trim() || undefined,
      });
    },
    onSuccess: async () => {
      setDeadlineFeedback({ variant: 'success', message: 'Chapter deadline saved and audited.' });
      setDeadlineReason('');
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'offering-deadlines', selectedOffering?.id],
      });
    },
    onError: (err) => {
      setDeadlineFeedback({
        variant: 'error',
        message: getErrorMessage(err, 'Failed to save chapter deadline.'),
      });
    },
  });

  const chapterCount = previewQuery.data?.chapters.length ?? null;
  const totalAssessmentsCount = useMemo(() => {
    if (!previewQuery.data) return null;
    return previewQuery.data.chapters.reduce((sum, ch) => sum + ch.assessments.length, 0);
  }, [previewQuery.data]);

  const activeEnrolledCount = useMemo(() => {
    if (enrollmentsQuery.data) {
      return enrollmentsQuery.data.filter((e) => e.status === 'ACTIVE').length;
    }
    if (progressQuery.data) {
      return progressQuery.data.enrollments.filter((e) => e.status === 'ACTIVE').length;
    }
    return null;
  }, [enrollmentsQuery.data, progressQuery.data]);

  const analyticsSummary = useMemo(() => {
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
        : null;

    const codingCount = progress.codingSubmissions.length;
    const codingPassed = progress.codingSubmissions.filter((s) => s.passed).length;
    const avgCodingScore =
      codingCount > 0
        ? Math.round(
            progress.codingSubmissions.reduce((sum, s) => sum + s.scorePercent, 0) / codingCount,
          )
        : null;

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

  const chapterTitleById = useMemo(() => {
    const map = new Map<string, string>();
    for (const item of previewQuery.data?.chapters ?? []) {
      map.set(item.chapter.id, `Ch. ${item.chapter.chapterOrder}: ${item.chapter.title}`);
    }
    return map;
  }, [previewQuery.data]);

  const upcomingDeadlines = useMemo<FacultyDeadlineSummaryItem[]>(() => {
    if (!selectedOffering || !deadlinesQuery.data) return [];
    return [...deadlinesQuery.data]
      .sort((a, b) => new Date(a.dueAt).getTime() - new Date(b.dueAt).getTime())
      .map((d) => ({
        id: d.id,
        offeringId: d.offeringId,
        courseCode: selectedOffering.courseCode,
        chapterTitle: d.chapterTitle,
        dueAt: d.dueAt,
        blockAfterDeadline: d.blockAfterDeadline,
      }));
  }, [selectedOffering, deadlinesQuery.data]);

  const recentActivities = useMemo<FacultyActivityItem[]>(() => {
    const items: FacultyActivityItem[] = [];
    const courseCode = selectedOffering?.courseCode;

    if (selectedOffering) {
      items.push({
        id: `offering-${selectedOffering.id}`,
        description: `Offering active: ${selectedOffering.title}`,
        courseLabel: courseCode,
        timestamp: selectedOffering.updatedAt || selectedOffering.createdAt,
        kind: 'offering',
      });
    }

    for (const q of progressQuery.data?.quizAttempts ?? []) {
      items.push({
        id: `quiz-${q.id}`,
        description: `Quiz attempt (${q.adjustedScorePercent ?? q.scorePercent}%)`,
        courseLabel: courseCode,
        timestamp: q.submittedAt ?? q.startedAt,
        kind: 'quiz',
      });
    }

    for (const c of progressQuery.data?.codingSubmissions ?? []) {
      items.push({
        id: `coding-${c.id}`,
        description: `Coding submission ${c.fileName} (${c.passedCount}/${c.totalCount})`,
        courseLabel: courseCode,
        timestamp: c.completedAt ?? c.submittedAt,
        kind: 'coding',
      });
    }

    for (const e of progressQuery.data?.enrollments ?? []) {
      items.push({
        id: `enroll-${e.id}`,
        description: `Student enrollment (${e.status})`,
        courseLabel: courseCode,
        timestamp: e.enrolledAt,
        kind: 'enrollment',
      });
    }

    return items
      .filter((i) => Boolean(i.timestamp))
      .sort((a, b) => new Date(b.timestamp).getTime() - new Date(a.timestamp).getTime());
  }, [selectedOffering, progressQuery.data]);

  if (overviewQuery.isLoading) {
    return <LoadingState label="Loading faculty workspace..." rows={4} />;
  }

  if (overviewQuery.error) {
    return (
      <ErrorState
        title="Unable to verify faculty authorization"
        message={getErrorMessage(overviewQuery.error, 'Unable to verify faculty authorization.')}
        action={
          <button
            type="button"
            onClick={() => void overviewQuery.refetch()}
            className={buttonClasses({ variant: 'outline', size: 'sm' })}
          >
            Retry
          </button>
        }
      />
    );
  }

  const offeringTabs: TabItem[] = selectedOffering
    ? [
        {
          id: 'curriculum',
          label: 'Curriculum & Assessments',
          badge: previewQuery.data?.chapters.length ?? 0,
          content: previewQuery.isLoading ? (
            <LoadingState label="Loading offering curriculum..." rows={3} />
          ) : previewQuery.isError ? (
            <ErrorState
              message={getErrorMessage(previewQuery.error, 'Unable to load offering curriculum.')}
              action={
                <Button size="sm" variant="outline" onClick={() => void previewQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : (previewQuery.data?.chapters.length ?? 0) === 0 ? (
            <EmptyState
              icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
              title="No chapters in this course version"
              description="Master course chapters appear here once authored and published by an Administrator."
            />
          ) : (
            <div className="space-y-3">
              {previewQuery.data!.chapters.map((entry, idx) => {
                const quizCount = entry.assessments.filter((a) => a.assessmentType === 'QUIZ').length;
                const codingCount = entry.assessments.filter(
                  (a) => a.assessmentType === 'CODING',
                ).length;
                const isOpen = openChapterId ? openChapterId === entry.chapter.id : idx === 0;

                return (
                  <FacultyAccordion
                    key={entry.chapter.id}
                    open={isOpen}
                    onToggle={() =>
                      setOpenChapterId((prev) =>
                        prev === entry.chapter.id ? '__none__' : entry.chapter.id,
                      )
                    }
                    title={
                      <span>
                        <span className="mr-2 font-mono text-xs font-semibold text-lavender-deep">
                          Ch. {entry.chapter.chapterOrder}
                        </span>
                        {entry.chapter.title}
                      </span>
                    }
                    subtitle={entry.chapter.summary ?? undefined}
                    badges={
                      <div className="flex flex-wrap gap-1.5">
                        <StatusPill label={`${entry.lessons.length} Lessons`} tone="neutral" />
                        <StatusPill label={`${quizCount} Quizzes`} tone="lavender" />
                        <StatusPill label={`${codingCount} Coding Labs`} tone="mustard" />
                      </div>
                    }
                  >
                    <div className="grid gap-4 md:grid-cols-2">
                      <div>
                        <p className="text-xs font-semibold uppercase tracking-wider text-charcoal-subtle">
                          Lessons &amp; Materials
                        </p>
                        {entry.lessons.length === 0 ? (
                          <p className="mt-1.5 text-xs text-charcoal-muted">No lessons yet.</p>
                        ) : (
                          <ul className="mt-2 space-y-1.5 text-xs text-charcoal">
                            {entry.lessons.map((l) => (
                              <li
                                key={l.lesson.id}
                                className="flex items-center justify-between rounded-xl border border-sand-line bg-cream px-3 py-2"
                              >
                                <span className="font-medium">
                                  {l.lesson.lessonOrder}. {l.lesson.title}
                                </span>
                                <span className="font-mono text-[11px] text-charcoal-muted">
                                  {l.materials.length} materials
                                </span>
                              </li>
                            ))}
                          </ul>
                        )}
                      </div>
                      <div>
                        <p className="text-xs font-semibold uppercase tracking-wider text-charcoal-subtle">
                          Assessments
                        </p>
                        {entry.assessments.length === 0 ? (
                          <p className="mt-1.5 text-xs text-charcoal-muted">No assessments yet.</p>
                        ) : (
                          <ul className="mt-2 space-y-1.5 text-xs text-charcoal">
                            {entry.assessments.map((a) => (
                              <li
                                key={a.id}
                                className="flex items-center justify-between gap-2 rounded-xl border border-sand-line bg-cream px-3 py-2"
                              >
                                <div className="flex items-center gap-2 min-w-0">
                                  {a.assessmentType === 'CODING' ? (
                                    <Code2 className="h-3.5 w-3.5 shrink-0 text-lavender-deep" aria-hidden="true" />
                                  ) : (
                                    <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-olive" aria-hidden="true" />
                                  )}
                                  <span className="truncate font-medium">{a.title}</span>
                                </div>
                                <StatusPill
                                  label={`Pass ${a.passingScorePercent}%`}
                                  tone={a.isActive ? 'success' : 'neutral'}
                                />
                              </li>
                            ))}
                          </ul>
                        )}
                      </div>
                    </div>
                  </FacultyAccordion>
                );
              })}
            </div>
          ),
        },
        {
          id: 'roster',
          label: 'Roster & Groups',
          badge: enrollmentsQuery.data?.length ?? 0,
          content: (
            <div className="space-y-4">
              <div className="grid gap-4 lg:grid-cols-2">
                <Card className="rounded-2xl">
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">Assigned Student Groups</CardTitle>
                      <CardDescription>
                        Cohorts mapped to {selectedOffering.title}.
                      </CardDescription>
                    </div>
                    <Link
                      to={`/faculty/control-plane?tab=mappings&offeringId=${encodeURIComponent(selectedOffering.id)}`}
                      className={buttonClasses({ variant: 'outline', size: 'sm' })}
                    >
                      Manage Groups
                    </Link>
                  </CardHeader>
                  <CardContent className="space-y-3">
                    {offeringGroupsQuery.isLoading ? (
                      <LoadingState label="Loading mapped groups..." rows={2} />
                    ) : mappedGroups.length === 0 ? (
                      <EmptyState
                        icon={<Users className="h-5 w-5" aria-hidden="true" />}
                        title="No groups mapped"
                        description="Map a student group in the Control Plane to enroll a cohort automatically."
                      />
                    ) : (
                      <>
                        <div className="flex flex-wrap gap-2">
                          {mappedGroups.map((g) => (
                            <button
                              key={g.id}
                              type="button"
                              onClick={() => setSelectedGroupId(g.groupId)}
                              className={cn(
                                'rounded-xl border px-3 py-1.5 text-xs font-semibold transition-colors',
                                activeGroup?.groupId === g.groupId
                                  ? 'border-lavender bg-lavender text-cream'
                                  : 'border-sand-strong bg-cream text-charcoal hover:bg-sand',
                              )}
                            >
                              {g.groupCode} · {g.groupName}
                            </button>
                          ))}
                        </div>
                        {activeGroup ? (
                          <div className="rounded-xl border border-sand-line bg-cream p-3">
                            <p className="text-xs font-semibold text-charcoal">
                              Group Members ({groupMembersQuery.data?.length ?? 0})
                            </p>
                            {groupMembersQuery.isLoading ? (
                              <LoadingState label="Loading members..." rows={2} />
                            ) : (groupMembersQuery.data?.length ?? 0) === 0 ? (
                              <p className="mt-1 text-xs text-charcoal-muted">No active members in this group.</p>
                            ) : (
                              <ul className="mt-2 space-y-1 text-xs">
                                {groupMembersQuery.data!.map((m) => (
                                  <li
                                    key={m.id}
                                    className="flex items-center justify-between border-b border-sand-line/60 py-1 last:border-b-0"
                                  >
                                    <span className="font-mono text-charcoal">
                                      {m.studentRegistrationNumber ?? '—'}
                                    </span>
                                    <StatusPill
                                      label={m.status}
                                      tone={m.status === 'ACTIVE' ? 'success' : 'neutral'}
                                    />
                                  </li>
                                ))}
                              </ul>
                            )}
                          </div>
                        ) : null}
                      </>
                    )}
                  </CardContent>
                </Card>

                <Card className="rounded-2xl">
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">Enrolled Roster</CardTitle>
                      <CardDescription>
                        Active and historical enrollments isolated to this offering.
                      </CardDescription>
                    </div>
                  </CardHeader>
                  <CardContent>
                    {enrollmentsQuery.isLoading ? (
                      <LoadingState label="Loading roster..." rows={3} />
                    ) : (
                      <DataTable
                        caption="Enrolled students roster"
                        columns={[
                          {
                            id: 'student',
                            header: 'Registration Number',
                            cell: (row) => (
                              <span className="font-mono text-xs">{row.studentRegistrationNumber ?? '—'}</span>
                            ),
                          },
                          {
                            id: 'status',
                            header: 'Status',
                            cell: (row) => (
                              <StatusPill
                                label={row.status}
                                tone={row.status === 'ACTIVE' ? 'success' : 'neutral'}
                              />
                            ),
                          },
                          {
                            id: 'source',
                            header: 'Source',
                            cell: (row) => (
                              <span className="text-xs text-charcoal-muted">
                                {row.hasDirectSource ? 'Direct' : ''}
                                {row.hasDirectSource && row.activeGroupSourceCount > 0 ? ' + ' : ''}
                                {row.activeGroupSourceCount > 0
                                  ? `${row.activeGroupSourceCount} Group(s)`
                                  : ''}
                              </span>
                            ),
                          },
                        ]}
                        data={enrollmentsQuery.data ?? []}
                        getRowKey={(row) => row.id}
                        emptyTitle="No students enrolled yet"
                        emptyDescription="Map a cohort group or enroll a student in the Control Plane."
                      />
                    )}
                  </CardContent>
                </Card>
              </div>
            </div>
          ),
        },
        {
          id: 'deadlines',
          label: 'Chapter Deadlines',
          badge: deadlinesQuery.data?.length ?? 0,
          content: (
            <div className="grid gap-4 lg:grid-cols-2">
              <Card className="rounded-2xl">
                <CardHeader>
                  <div>
                    <CardTitle className="text-base">Set or Update Chapter Deadline</CardTitle>
                    <CardDescription>
                      Configure chapter due dates and optional late-submission lock for {selectedOffering.title}.
                    </CardDescription>
                  </div>
                </CardHeader>
                <CardContent className="space-y-3">
                  {deadlineFeedback ? (
                    <AlertBanner variant={deadlineFeedback.variant} message={deadlineFeedback.message} />
                  ) : null}

                  <div>
                    <label htmlFor="faculty-deadline-chapter" className="block text-xs font-semibold text-charcoal">
                      Chapter
                    </label>
                    <select
                      id="faculty-deadline-chapter"
                      aria-label="Deadline chapter"
                      value={deadlineChapterId}
                      onChange={(e) => setDeadlineChapterId(e.target.value)}
                      className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                    >
                      <option value="">Select chapter...</option>
                      {(previewQuery.data?.chapters ?? []).map((entry) => (
                        <option key={entry.chapter.id} value={entry.chapter.id}>
                          Ch. {entry.chapter.chapterOrder}: {entry.chapter.title}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label htmlFor="faculty-deadline-due" className="block text-xs font-semibold text-charcoal">
                      Due Date &amp; Time
                    </label>
                    <input
                      id="faculty-deadline-due"
                      aria-label="Deadline due date"
                      type="datetime-local"
                      value={deadlineDueAt}
                      onChange={(e) => setDeadlineDueAt(e.target.value)}
                      className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                    />
                  </div>

                  <label className="flex items-center gap-2 text-xs text-charcoal">
                    <input
                      type="checkbox"
                      checked={deadlineBlock}
                      onChange={(e) => setDeadlineBlock(e.target.checked)}
                    />
                    <span>Block submissions after deadline</span>
                  </label>

                  <div>
                    <label htmlFor="faculty-deadline-reason" className="block text-xs font-semibold text-charcoal">
                      Audit Reason (optional)
                    </label>
                    <input
                      id="faculty-deadline-reason"
                      type="text"
                      value={deadlineReason}
                      onChange={(e) => setDeadlineReason(e.target.value)}
                      placeholder="e.g. Extended for lab maintenance"
                      className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                    />
                  </div>

                  <Button
                    variant="primary"
                    disabled={upsertDeadlineMutation.isPending}
                    onClick={() => upsertDeadlineMutation.mutate()}
                  >
                    <CalendarClock className="h-4 w-4" aria-hidden="true" />
                    <span>{upsertDeadlineMutation.isPending ? 'Saving...' : 'Save Deadline'}</span>
                  </Button>
                </CardContent>
              </Card>

              <Card className="rounded-2xl">
                <CardHeader>
                  <div>
                    <CardTitle className="text-base">Configured Chapter Deadlines</CardTitle>
                    <CardDescription>Audited deadlines currently active on this offering.</CardDescription>
                  </div>
                </CardHeader>
                <CardContent>
                  {deadlinesQuery.isLoading ? (
                    <LoadingState label="Loading deadlines..." rows={3} />
                  ) : (
                    <DataTable
                      caption="Configured chapter deadlines"
                      columns={[
                        {
                          id: 'chapter',
                          header: 'Chapter',
                          cell: (d) => (
                            <span className="text-xs font-semibold text-charcoal">
                              Ch. {d.chapterOrder}: {d.chapterTitle}
                            </span>
                          ),
                        },
                        {
                          id: 'dueAt',
                          header: 'Due At',
                          cell: (d) => <span className="font-mono text-xs">{formatShortDate(d.dueAt)}</span>,
                        },
                        {
                          id: 'policy',
                          header: 'Late Policy',
                          cell: (d) => (
                            <StatusPill
                              label={d.blockAfterDeadline ? 'Blocked' : 'Grace Allowed'}
                              tone={d.blockAfterDeadline ? 'danger' : 'neutral'}
                            />
                          ),
                        },
                      ]}
                      data={deadlinesQuery.data ?? []}
                      getRowKey={(d) => d.id}
                      emptyTitle="No chapter deadlines set"
                      emptyDescription="Use the form on the left to set a deadline for any chapter."
                    />
                  )}
                </CardContent>
              </Card>
            </div>
          ),
        },
        {
          id: 'progress',
          label: 'Progress & Submissions',
          badge:
            (progressQuery.data?.quizAttempts.length ?? 0) +
            (progressQuery.data?.codingSubmissions.length ?? 0),
          content: progressQuery.isLoading ? (
            <LoadingState label="Loading student progress and submissions..." rows={4} />
          ) : progressQuery.isError ? (
            <ErrorState
              message={getErrorMessage(progressQuery.error, 'Unable to load offering progress.')}
              action={
                <Button size="sm" variant="outline" onClick={() => void progressQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : (
            <div className="space-y-4">
              {analyticsSummary ? (
                <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
                  <div className="rounded-2xl border border-sand-line bg-cream p-3.5">
                    <p className="text-xs text-charcoal-muted">Active Enrollments</p>
                    <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                      {analyticsSummary.activeEnrollments} / {analyticsSummary.totalEnrollments}
                    </p>
                    <FacultyProgressBar
                      className="mt-2"
                      value={analyticsSummary.activeEnrollments}
                      max={Math.max(1, analyticsSummary.totalEnrollments)}
                      tone="olive"
                    />
                  </div>
                  <div className="rounded-2xl border border-sand-line bg-cream p-3.5">
                    <p className="text-xs text-charcoal-muted">Chapter Unlocks</p>
                    <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                      {analyticsSummary.unlocksCount}
                    </p>
                  </div>
                  <div className="rounded-2xl border border-sand-line bg-cream p-3.5">
                    <p className="text-xs text-charcoal-muted">Quiz Pass Rate</p>
                    <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                      {analyticsSummary.quizPassed} / {analyticsSummary.quizCount}
                      {analyticsSummary.avgQuizScore !== null ? ` (${analyticsSummary.avgQuizScore}% avg)` : ''}
                    </p>
                    <FacultyProgressBar
                      className="mt-2"
                      value={analyticsSummary.avgQuizScore ?? 0}
                      tone="mustard"
                    />
                  </div>
                  <div className="rounded-2xl border border-sand-line bg-cream p-3.5">
                    <p className="text-xs text-charcoal-muted">Coding Lab Pass Rate</p>
                    <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                      {analyticsSummary.codingPassed} / {analyticsSummary.codingCount}
                      {analyticsSummary.avgCodingScore !== null ? ` (${analyticsSummary.avgCodingScore}% avg)` : ''}
                    </p>
                    <FacultyProgressBar
                      className="mt-2"
                      value={analyticsSummary.avgCodingScore ?? 0}
                      tone="lavender"
                    />
                  </div>
                </div>
              ) : null}

              <div className="grid gap-4 lg:grid-cols-2">
                <Card className="rounded-2xl">
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">Quiz Attempts</CardTitle>
                      <CardDescription>Auto-graded and effective scores by student registration number.</CardDescription>
                    </div>
                  </CardHeader>
                  <CardContent>
                    <DataTable
                      caption="Quiz attempts by student"
                      columns={[
                        {
                          id: 'student',
                          header: 'Registration Number',
                          cell: (a) => (
                            <span className="font-mono text-xs">{a.studentRegistrationNumber ?? '—'}</span>
                          ),
                        },
                        {
                          id: 'chapter',
                          header: 'Chapter',
                          cell: (a) => (
                            <span className="text-xs">
                              {chapterTitleById.get(a.chapterId) ?? a.chapterId}
                            </span>
                          ),
                        },
                        {
                          id: 'score',
                          header: 'Score',
                          cell: (a) => (
                            <span className="font-mono text-xs">
                              {a.adjustedScorePercent ?? a.scorePercent}%
                            </span>
                          ),
                        },
                        {
                          id: 'passed',
                          header: 'Outcome',
                          cell: (a) => (
                            <StatusPill
                              label={(a.adjustedPassed ?? a.passed) ? 'PASSED' : 'NOT_PASSED'}
                              tone={(a.adjustedPassed ?? a.passed) ? 'success' : 'danger'}
                            />
                          ),
                        },
                      ]}
                      data={progressQuery.data?.quizAttempts ?? []}
                      getRowKey={(a) => a.id}
                      emptyTitle="No quiz attempts recorded"
                      emptyDescription="Quiz submissions for this offering will appear here."
                    />
                  </CardContent>
                </Card>

                <Card className="rounded-2xl">
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">Coding Lab Submissions</CardTitle>
                      <CardDescription>Java 21 coding assessment summaries by student registration number.</CardDescription>
                    </div>
                  </CardHeader>
                  <CardContent>
                    <DataTable
                      caption="Coding lab submissions by student"
                      columns={[
                        {
                          id: 'student',
                          header: 'Registration Number',
                          cell: (s) => (
                            <span className="font-mono text-xs">{s.studentRegistrationNumber ?? '—'}</span>
                          ),
                        },
                        {
                          id: 'file',
                          header: 'File',
                          cell: (s) => <span className="font-mono text-xs">{s.fileName}</span>,
                        },
                        {
                          id: 'score',
                          header: 'Tests / Score',
                          cell: (s) => (
                            <span className="font-mono text-xs">
                              {s.passedCount}/{s.totalCount} ({s.scorePercent}%)
                            </span>
                          ),
                        },
                        {
                          id: 'status',
                          header: 'Result',
                          cell: (s) => (
                            <StatusPill
                              label={s.passed ? 'PASSED' : s.status}
                              tone={s.passed ? 'success' : 'danger'}
                            />
                          ),
                        },
                      ]}
                      data={progressQuery.data?.codingSubmissions ?? []}
                      getRowKey={(s) => s.id}
                      emptyTitle="No coding submissions recorded"
                      emptyDescription="Java 21 coding lab results for this offering will appear here."
                    />
                  </CardContent>
                </Card>
              </div>
            </div>
          ),
        },
      ]
    : [];

  return (
    <div className="space-y-6 animate-faculty-enter">
      {/* Accessible page title preserved for assistive tech and tests */}
      <h1 className="sr-only">Faculty Workspace</h1>

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_320px]">
        {/* Primary Dashboard Column */}
        <div className="min-w-0 space-y-6">
          {/* Welcome Banner */}
          <section
            aria-label="Faculty welcome banner"
            className="relative overflow-hidden rounded-[12px] border border-[var(--line)] bg-[var(--soft)] p-5 sm:p-6"
          >
            <div className="flex flex-col justify-between gap-4 md:flex-row md:items-center">
              <div className="min-w-0 max-w-xl">
                <p className="text-xs font-medium text-[var(--muted)]">Welcome back,</p>
                <h1 className="mt-0.5 font-display text-2xl font-bold tracking-tight text-[var(--ink)] sm:text-3xl">
                  {user?.name ?? 'Faculty Member'}
                </h1>
                <p className="mt-2 text-sm text-charcoal-muted">
                  Manage your course offerings, assessments, student cohorts, and track learning progress all in one place.
                </p>
                {overviewQuery.data?.message ? (
                  <div className="mt-1.5 space-y-0.5 text-xs font-medium text-charcoal-muted">
                    <p>{overviewQuery.data.message}</p>
                    <p className="font-mono text-[11px] text-charcoal-subtle">
                      Verified Server Role: {overviewQuery.data.role}
                    </p>
                  </div>
                ) : null}
                {activeEditPermissions.length > 0 ? (
                  <div className="mt-3 inline-flex items-center gap-1.5 rounded-full border border-lavender-border bg-cream/85 px-3 py-1 text-xs font-semibold text-lavender-deep">
                    <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>
                      {activeEditPermissions.length} active Draft Studio permission
                      {activeEditPermissions.length === 1 ? '' : 's'}
                    </span>
                  </div>
                ) : null}
              </div>
              <div className="shrink-0 self-center md:self-auto">
                <FacultyWelcomeIllustration className="h-32 w-auto sm:h-36" />
              </div>
            </div>
          </section>

          {/* 4 Statistics Cards */}
          <section aria-label="Faculty summary metrics" className="grid gap-3.5 sm:grid-cols-2 xl:grid-cols-4">
            <FacultyStatCard
              title="My Offerings"
              value={offerings.length}
              description="Assigned teaching sections"
              icon={<BookOpen className="h-5 w-5" />}
              tone="lavender"
              to="/faculty/courses"
            />
            <FacultyStatCard
              title="Published Courses"
              value={courses.length}
              description="Available in master catalog"
              icon={<Layers className="h-5 w-5" />}
              tone="mustard"
              to="/faculty/courses"
            />
            <FacultyStatCard
              title="Total Assessments"
              value={totalAssessmentsCount}
              description={selectedOffering ? `In ${selectedOffering.courseCode}` : 'Quizzes & coding labs'}
              icon={<Code2 className="h-5 w-5" />}
              tone="purple"
              to="/faculty/assessments"
            />
            <FacultyStatCard
              title="Enrolled Students"
              value={activeEnrolledCount}
              description={selectedOffering ? `Active in ${selectedOffering.courseCode}` : 'Across active offering'}
              icon={<Users className="h-5 w-5" />}
              tone="olive"
              to="/faculty/students"
            />
          </section>

          {/* Quick Actions */}
          <section aria-label="Quick Actions" className="space-y-3">
            <FacultySectionHeader title="Quick Actions" />
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-3 lg:grid-cols-5">
              <Link
                to="/faculty/control-plane?tab=offerings"
                className="group flex flex-col items-center justify-center gap-2 rounded-[12px] border border-[var(--line)] bg-[var(--paper)] px-3 py-4 text-center transition-all hover:-translate-y-0.5 hover:shadow-sm"
              >
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--sand)] text-[var(--sand-ink)] transition-transform group-hover:scale-105">
                  <Plus className="h-4 w-4" aria-hidden="true" />
                </span>
                <span className="text-xs font-semibold text-[var(--ink)]">Create Offering</span>
              </Link>

              <Link
                to="/faculty/assessments"
                className="group flex flex-col items-center justify-center gap-2 rounded-[12px] border border-[var(--line)] bg-[var(--paper)] px-3 py-4 text-center transition-all hover:-translate-y-0.5 hover:shadow-sm"
              >
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--lav)] text-[var(--purple)] transition-transform group-hover:scale-105">
                  <FileText className="h-4 w-4" aria-hidden="true" />
                </span>
                <span className="text-xs font-semibold text-[var(--ink)]">Create Assessment</span>
              </Link>

              <Link
                to="/faculty/drafts"
                className="group flex flex-col items-center justify-center gap-2 rounded-[12px] border border-[var(--line)] bg-[var(--paper)] px-3 py-4 text-center transition-all hover:-translate-y-0.5 hover:shadow-sm"
              >
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--lav)] text-[var(--purple)] transition-transform group-hover:scale-105">
                  <Sparkles className="h-4 w-4" aria-hidden="true" />
                </span>
                <span className="text-xs font-semibold text-[var(--ink)]">Open Draft Studio</span>
              </Link>

              <Link
                to="/faculty/students"
                className="group flex flex-col items-center justify-center gap-2 rounded-2xl border border-sand-line bg-cream px-3 py-4 text-center transition-all hover:-translate-y-0.5 hover:border-lavender-border hover:shadow-sm"
              >
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-sand-soft text-charcoal transition-transform group-hover:scale-105">
                  <Users className="h-4 w-4" aria-hidden="true" />
                </span>
                <span className="text-xs font-semibold text-charcoal">Manage Groups</span>
              </Link>

              <Link
                to="/faculty/analytics"
                className="group flex flex-col items-center justify-center gap-2 rounded-2xl border border-sand-line bg-cream px-3 py-4 text-center transition-all hover:-translate-y-0.5 hover:border-lavender-border hover:shadow-sm"
              >
                <span className="flex h-9 w-9 items-center justify-center rounded-xl bg-sand-soft text-charcoal transition-transform group-hover:scale-105">
                  <BarChart3 className="h-4 w-4" aria-hidden="true" />
                </span>
                <span className="text-xs font-semibold text-charcoal">View Reports</span>
              </Link>
            </div>
          </section>

          {/* My Course Offerings */}
          <section aria-label="My Course Offerings" className="space-y-3.5">
            <FacultySectionHeader
              title="My Course Offerings"
              action={
                <Link
                  to="/faculty/control-plane?tab=offerings"
                  className="inline-flex items-center gap-1.5 rounded-xl bg-lavender-deep px-3.5 py-2 text-xs font-semibold text-cream shadow-sm transition-colors hover:bg-lavender"
                >
                  <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Create / Upgrade Offering</span>
                </Link>
              }
            />

            {/* Status Filter Pills */}
            <div className="flex flex-wrap items-center gap-2 border-b border-sand-line pb-2.5" role="group" aria-label="Filter offerings by status">
              {(
                [
                  { id: 'ACTIVE', label: `Active (${offeringCounts.ACTIVE})` },
                  { id: 'UPCOMING', label: `Upcoming (${offeringCounts.UPCOMING})` },
                  { id: 'COMPLETED', label: `Completed (${offeringCounts.COMPLETED})` },
                ] as const
              ).map((tab) => {
                const active = offeringFilter === tab.id;
                return (
                  <button
                    key={tab.id}
                    type="button"
                    aria-pressed={active}
                    onClick={() => setOfferingFilter(tab.id)}
                    className={cn(
                      'rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors',
                      active
                        ? 'bg-lavender-tint text-lavender-deep'
                        : 'text-charcoal-muted hover:bg-sand-soft hover:text-charcoal',
                    )}
                  >
                    {tab.label}
                  </button>
                );
              })}
            </div>

            {offeringsQuery.isLoading ? (
              <LoadingState label="Loading assigned offerings..." rows={3} />
            ) : offeringsQuery.isError ? (
              <ErrorState
                message={getErrorMessage(offeringsQuery.error, 'Unable to load offerings.')}
                action={
                  <Button size="sm" variant="outline" onClick={() => void offeringsQuery.refetch()}>
                    Retry
                  </Button>
                }
              />
            ) : offerings.length === 0 ? (
              <EmptyState
                icon={<Layers className="h-5 w-5" aria-hidden="true" />}
                title="No offerings assigned yet"
                description="Create an offering from a published master course in the Course Control Plane."
                action={
                  <Link
                    to="/faculty/control-plane?tab=offerings"
                    className={buttonClasses({ variant: 'primary', size: 'sm' })}
                  >
                    Open Control Plane
                  </Link>
                }
              />
            ) : filteredOfferings.length === 0 ? (
              <EmptyState
                icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
                title={`No ${offeringFilter.toLowerCase()} offerings`}
                description="Switch filters or launch a new offering from a published master course."
              />
            ) : (
              <div className="space-y-3">
                {filteredOfferings.map((offering) => {
                  const isCurrent = selectedOffering?.id === offering.id;
                  return (
                    <FacultyCourseOfferingCard
                      key={offering.id}
                      offering={offering}
                      isSelected={isCurrent}
                      studentCount={isCurrent ? activeEnrolledCount : null}
                      chapterCount={isCurrent ? chapterCount : null}
                      assessmentCount={isCurrent ? totalAssessmentsCount : null}
                      onOpenOffering={(id) => {
                        setSelectedOfferingId(id);
                        setSelectedGroupId('');
                        setOpenChapterId(null);
                      }}
                      controlPlaneTo={`/faculty/courses?offeringId=${encodeURIComponent(offering.id)}`}
                    />
                  );
                })}
              </div>
            )}
          </section>
        </div>

        {/* Right Rail: Term, Deadlines, Recent Activity */}
        <aside aria-label="Deadlines and recent activity" className="space-y-4">
          <FacultyTermCard academicTerm={selectedOffering?.academicTerm} />
          <UpcomingDeadlinesPanel
            deadlines={upcomingDeadlines}
            isLoading={deadlinesQuery.isLoading}
            viewAllTo={
              selectedOffering
                ? `/faculty/courses?offeringId=${encodeURIComponent(selectedOffering.id)}&tab=deadlines`
                : '/faculty/courses'
            }
          />
          <RecentActivityPanel
            activities={recentActivities}
            isLoading={progressQuery.isLoading}
            viewAllTo="/faculty/analytics"
          />
        </aside>
      </div>

      {/* Selected Offering Interactive Workspace (Curriculum, Roster, Deadlines, Progress) */}
      {selectedOffering ? (
        <section
          aria-label="Selected offering workspace"
          className="rounded-2xl border border-sand-line bg-sand-soft/55 p-5 shadow-sm"
        >
          <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
            <div>
              <p className="text-xs font-semibold uppercase tracking-wider text-lavender-deep">
                Offering Workspace
              </p>
              <h2 className="font-display text-lg font-bold text-charcoal-ink">
                {selectedOffering.courseCode} · {selectedOffering.title}
              </h2>
            </div>
            <Link
              to={`/faculty/courses?offeringId=${encodeURIComponent(selectedOffering.id)}`}
              className={buttonClasses({ variant: 'outline', size: 'sm' })}
            >
              Open Full Course Workspace
            </Link>
          </div>

          <Tabs
            items={offeringTabs}
            ariaLabel="Offering workspace sections"
            defaultValue="curriculum"
          />
        </section>
      ) : null}
    </div>
  );
}
