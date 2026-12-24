import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowUpRight,
  BookOpen,
  CalendarClock,
  CheckCircle2,
  Code2,
  FileSpreadsheet,
  KeyRound,
  Layers,
  ShieldCheck,
  Users,
} from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { VerificationBadge } from '../components/StatusBadge';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { useAuth } from '../context/AuthContext';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import { workspaceService } from '../services/workspaceService';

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

export function FacultyLandingPage() {
  const { user } = useAuth();
  const queryClient = useQueryClient();

  const [selectedOfferingId, setSelectedOfferingId] = useState('');
  const [selectedGroupId, setSelectedGroupId] = useState('');
  const [deadlineChapterId, setDeadlineChapterId] = useState('');
  const [deadlineDueAt, setDeadlineDueAt] = useState('');
  const [deadlineBlock, setDeadlineBlock] = useState(false);
  const [deadlineReason, setDeadlineReason] = useState('');
  const [deadlineFeedback, setDeadlineFeedback] = useState<{
    variant: 'success' | 'error';
    message: string;
  } | null>(null);

  useEffect(() => {
    document.title = 'Faculty Workspace | University Assessment Platform';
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
            <div className="space-y-4">
              {previewQuery.data!.chapters.map((entry) => {
                const quizCount = entry.assessments.filter((a) => a.assessmentType === 'QUIZ').length;
                const codingCount = entry.assessments.filter(
                  (a) => a.assessmentType === 'CODING',
                ).length;

                return (
                  <div
                    key={entry.chapter.id}
                    className="rounded-card border border-sand-line bg-cream p-4 space-y-3"
                  >
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <div>
                        <p className="font-mono text-xs text-charcoal-muted">
                          Chapter {entry.chapter.chapterOrder}
                        </p>
                        <h3 className="font-display text-base font-bold text-charcoal">
                          {entry.chapter.title}
                        </h3>
                        {entry.chapter.summary ? (
                          <p className="mt-1 text-xs text-charcoal-muted">
                            {entry.chapter.summary}
                          </p>
                        ) : null}
                      </div>
                      <div className="flex flex-wrap gap-1.5">
                        <StatusPill
                          label={`${entry.lessons.length} Lessons`}
                          tone="neutral"
                        />
                        <StatusPill label={`${quizCount} Quizzes`} tone="lavender" />
                        <StatusPill label={`${codingCount} Coding Labs`} tone="mustard" />
                      </div>
                    </div>

                    {entry.lessons.length > 0 ? (
                      <div className="space-y-1.5 border-t border-sand-line pt-3">
                        <p className="font-mono text-[11px] font-semibold uppercase tracking-wide text-charcoal-muted">
                          Lessons &amp; Materials
                        </p>
                        <ul className="grid gap-1.5 sm:grid-cols-2">
                          {entry.lessons.map((lessonEntry) => (
                            <li
                              key={lessonEntry.lesson.id}
                              className="flex items-center justify-between rounded-control border border-sand-line bg-sand-soft px-3 py-1.5 text-xs"
                            >
                              <span className="font-medium text-charcoal">
                                {lessonEntry.lesson.lessonOrder}. {lessonEntry.lesson.title}
                              </span>
                              <span className="font-mono text-[11px] text-charcoal-muted">
                                {lessonEntry.materials.length} material
                                {lessonEntry.materials.length === 1 ? '' : 's'}
                              </span>
                            </li>
                          ))}
                        </ul>
                      </div>
                    ) : null}

                    {entry.assessments.length > 0 ? (
                      <div className="space-y-1.5 border-t border-sand-line pt-3">
                        <p className="font-mono text-[11px] font-semibold uppercase tracking-wide text-charcoal-muted">
                          Assessments
                        </p>
                        <div className="grid gap-2 sm:grid-cols-2">
                          {entry.assessments.map((assessment) => (
                            <div
                              key={assessment.id}
                              className="flex items-center justify-between rounded-control border border-sand-line bg-sand-soft px-3 py-2 text-xs"
                            >
                              <div className="min-w-0">
                                <p className="truncate font-semibold text-charcoal">
                                  {assessment.title}
                                </p>
                                <p className="font-mono text-[11px] text-charcoal-muted">
                                  Pass threshold: {assessment.passingScorePercent}%
                                  {assessment.isRequired ? ' · Required' : ' · Optional'}
                                </p>
                              </div>
                              <StatusPill
                                label={assessment.assessmentType}
                                tone={assessment.assessmentType === 'CODING' ? 'mustard' : 'lavender'}
                              />
                            </div>
                          ))}
                        </div>
                      </div>
                    ) : null}
                  </div>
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
            <div className="space-y-5">
              <div className="flex flex-wrap items-center justify-between gap-3">
                <p className="text-xs text-charcoal-muted">
                  Student records are isolated to authorized offerings using Student UUIDs.
                </p>
                <Link
                  to={`/faculty/control-plane?tab=mappings&offeringId=${selectedOffering.id}`}
                  className={buttonClasses({ variant: 'outline', size: 'sm' })}
                >
                  <span>Manage Roster &amp; Groups</span>
                  <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Link>
              </div>

              {enrollmentsQuery.isLoading || offeringGroupsQuery.isLoading ? (
                <LoadingState label="Loading offering roster and mapped groups..." rows={3} />
              ) : enrollmentsQuery.isError ? (
                <ErrorState
                  message={getErrorMessage(enrollmentsQuery.error, 'Unable to load enrollments.')}
                />
              ) : (
                <div className="grid gap-5 lg:grid-cols-12">
                  <div className="lg:col-span-7">
                    <DataTable
                      caption="Enrolled Students (UUID-Scoped)"
                      columns={[
                        {
                          id: 'studentUserId',
                          header: 'Student UUID',
                          cell: (row) => (
                            <span className="font-mono text-xs text-charcoal">
                              {row.studentUserId}
                            </span>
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
                          id: 'enrolledAt',
                          header: 'Enrolled',
                          cell: (row) => (
                            <span className="text-xs text-charcoal-muted">
                              {formatShortDate(row.enrolledAt)}
                            </span>
                          ),
                        },
                      ]}
                      data={enrollmentsQuery.data ?? []}
                      getRowKey={(row) => row.id}
                      emptyTitle="No students enrolled yet"
                      emptyDescription="Map a student group or enroll a student UUID in the Control Plane."
                    />
                  </div>

                  <div className="space-y-3 lg:col-span-5">
                    <div className="rounded-card border border-sand-line bg-cream p-4 space-y-3">
                      <h3 className="font-display text-sm font-bold text-charcoal">
                        Mapped Student Groups ({mappedGroups.length})
                      </h3>
                      {mappedGroups.length === 0 ? (
                        <p className="text-xs text-charcoal-muted">
                          No cohorts mapped to this offering yet.
                        </p>
                      ) : (
                        <>
                          <div className="flex flex-wrap gap-1.5">
                            {mappedGroups.map((g) => (
                              <Button
                                key={g.groupId}
                                size="sm"
                                variant={activeGroup?.groupId === g.groupId ? 'primary' : 'outline'}
                                onClick={() => setSelectedGroupId(g.groupId)}
                              >
                                {g.groupCode} · {g.groupName}
                              </Button>
                            ))}
                          </div>
                          {activeGroup ? (
                            <div className="border-t border-sand-line pt-3 space-y-2">
                              <p className="font-mono text-xs text-charcoal-muted">
                                Members in {activeGroup.groupCode}
                              </p>
                              {groupMembersQuery.isLoading ? (
                                <LoadingState label="Loading group members..." rows={2} />
                              ) : groupMembersQuery.isError ? (
                                <ErrorState
                                  message={getErrorMessage(
                                    groupMembersQuery.error,
                                    'Unable to load group members.',
                                  )}
                                />
                              ) : (groupMembersQuery.data?.length ?? 0) === 0 ? (
                                <p className="text-xs text-charcoal-muted">
                                  No active members in this mapped group.
                                </p>
                              ) : (
                                <ul className="max-h-48 space-y-1 overflow-y-auto">
                                  {groupMembersQuery.data!.map((m) => (
                                    <li
                                      key={m.id}
                                      className="flex items-center justify-between rounded-control bg-sand-soft px-2.5 py-1 text-xs"
                                    >
                                      <span className="font-mono text-charcoal">
                                        {m.studentUserId}
                                      </span>
                                      <StatusPill label={m.status} tone="neutral" />
                                    </li>
                                  ))}
                                </ul>
                              )}
                            </div>
                          ) : null}
                        </>
                      )}
                    </div>
                  </div>
                </div>
              )}
            </div>
          ),
        },
        {
          id: 'deadlines',
          label: 'Chapter Deadlines',
          badge: deadlinesQuery.data?.length ?? 0,
          content: (
            <div className="space-y-4">
              {deadlineFeedback ? (
                <AlertBanner
                  variant={deadlineFeedback.variant}
                  message={deadlineFeedback.message}
                />
              ) : null}

              <div className="grid gap-5 lg:grid-cols-12">
                <div className="lg:col-span-7">
                  {deadlinesQuery.isLoading ? (
                    <LoadingState label="Loading chapter deadlines..." rows={3} />
                  ) : deadlinesQuery.isError ? (
                    <ErrorState
                      message={getErrorMessage(
                        deadlinesQuery.error,
                        'Unable to load chapter deadlines.',
                      )}
                    />
                  ) : (
                    <DataTable
                      caption="Configured Chapter Deadlines"
                      columns={[
                        {
                          id: 'chapter',
                          header: 'Chapter',
                          cell: (d) => (
                            <span className="text-xs font-medium text-charcoal">
                              {chapterTitleById.get(d.chapterId) ?? d.chapterId}
                            </span>
                          ),
                        },
                        {
                          id: 'dueAt',
                          header: 'Due At',
                          cell: (d) => (
                            <span className="font-mono text-xs text-charcoal">
                              {formatShortDate(d.dueAt)}
                            </span>
                          ),
                        },
                        {
                          id: 'policy',
                          header: 'After Deadline',
                          cell: (d) => (
                            <StatusPill
                              label={d.blockAfterDeadline ? 'BLOCKED' : 'ALLOW_LATE'}
                              tone={d.blockAfterDeadline ? 'danger' : 'neutral'}
                            />
                          ),
                        },
                      ]}
                      data={deadlinesQuery.data ?? []}
                      getRowKey={(d) => d.id}
                      emptyTitle="No chapter deadlines set"
                      emptyDescription="Use the form to assign an audited deadline for any chapter in this offering."
                    />
                  )}
                </div>

                <form
                  className="rounded-card border border-sand-line bg-cream p-4 space-y-3 lg:col-span-5"
                  onSubmit={(e) => {
                    e.preventDefault();
                    setDeadlineFeedback(null);
                    upsertDeadlineMutation.mutate();
                  }}
                >
                  <h3 className="font-display text-sm font-bold text-charcoal">
                    Set or Update Chapter Deadline
                  </h3>

                  <label className="block space-y-1 text-xs">
                    <span className="font-medium text-charcoal">Chapter</span>
                    <select
                      aria-label="Deadline chapter"
                      required
                      value={deadlineChapterId}
                      onChange={(e) => setDeadlineChapterId(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-sand-soft px-2.5 py-1.5 text-xs text-charcoal"
                    >
                      <option value="">Select chapter...</option>
                      {(previewQuery.data?.chapters ?? []).map((entry) => (
                        <option key={entry.chapter.id} value={entry.chapter.id}>
                          Ch. {entry.chapter.chapterOrder}: {entry.chapter.title}
                        </option>
                      ))}
                    </select>
                  </label>

                  <label className="block space-y-1 text-xs">
                    <span className="font-medium text-charcoal">Due Date &amp; Time</span>
                    <input
                      aria-label="Deadline due date"
                      type="datetime-local"
                      required
                      value={deadlineDueAt}
                      onChange={(e) => setDeadlineDueAt(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-sand-soft px-2.5 py-1.5 text-xs text-charcoal"
                    />
                  </label>

                  <label className="flex items-center gap-2 text-xs text-charcoal">
                    <input
                      type="checkbox"
                      checked={deadlineBlock}
                      onChange={(e) => setDeadlineBlock(e.target.checked)}
                    />
                    <span>Block new submissions after deadline</span>
                  </label>

                  <label className="block space-y-1 text-xs">
                    <span className="font-medium text-charcoal">Audit Reason (optional)</span>
                    <input
                      aria-label="Deadline audit reason"
                      type="text"
                      placeholder="e.g., Extended for lab schedule"
                      value={deadlineReason}
                      onChange={(e) => setDeadlineReason(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-sand-soft px-2.5 py-1.5 text-xs text-charcoal"
                    />
                  </label>

                  <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                    <Button
                      type="submit"
                      size="sm"
                      disabled={upsertDeadlineMutation.isPending}
                    >
                      {upsertDeadlineMutation.isPending ? 'Saving...' : 'Save Deadline'}
                    </Button>
                    <Link
                      to={`/faculty/control-plane?tab=mappings&offeringId=${selectedOffering.id}`}
                      className="text-xs font-medium text-charcoal underline underline-offset-2"
                    >
                      View deadline history
                    </Link>
                  </div>
                </form>
              </div>
            </div>
          ),
        },
        {
          id: 'analytics',
          label: 'Progress & Submissions',
          badge:
            (progressQuery.data?.quizAttempts.length ?? 0) +
            (progressQuery.data?.codingSubmissions.length ?? 0),
          content: progressQuery.isLoading ? (
            <LoadingState label="Loading offering progress and submissions..." rows={4} />
          ) : progressQuery.isError ? (
            <ErrorState
              message={getErrorMessage(
                progressQuery.error,
                'Unable to load offering progress and submission results.',
              )}
              action={
                <Button size="sm" variant="outline" onClick={() => void progressQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : (
            <div className="space-y-5">
              <div className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-4">
                <div className="rounded-card border border-sand-line bg-sand-soft p-3.5">
                  <p className="font-mono text-xs text-charcoal-muted">Active Enrollments</p>
                  <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                    {analyticsSummary?.activeEnrollments ?? 0}
                    <span className="ml-1 text-sm font-normal text-charcoal-muted">
                      / {analyticsSummary?.totalEnrollments ?? 0}
                    </span>
                  </p>
                </div>

                <div className="rounded-card border border-sand-line bg-sand-soft p-3.5">
                  <p className="font-mono text-xs text-charcoal-muted">Chapter Unlocks</p>
                  <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                    {analyticsSummary?.unlocksCount ?? 0}
                  </p>
                </div>

                <div className="rounded-card border border-sand-line bg-sand-soft p-3.5">
                  <p className="font-mono text-xs text-charcoal-muted">Quiz Attempts</p>
                  <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                    {analyticsSummary?.quizCount ?? 0}
                    <span className="ml-2 text-xs font-normal text-charcoal-muted">
                      {analyticsSummary?.avgQuizScore !== null && analyticsSummary
                        ? `Avg ${analyticsSummary.avgQuizScore}% · ${analyticsSummary.quizPassed} passed`
                        : 'No attempts yet'}
                    </span>
                  </p>
                </div>

                <div className="rounded-card border border-sand-line bg-sand-soft p-3.5">
                  <p className="font-mono text-xs text-charcoal-muted">Coding Submissions</p>
                  <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                    {analyticsSummary?.codingCount ?? 0}
                    <span className="ml-2 text-xs font-normal text-charcoal-muted">
                      {analyticsSummary?.avgCodingScore !== null && analyticsSummary
                        ? `Avg ${analyticsSummary.avgCodingScore}% · ${analyticsSummary.codingPassed} passed`
                        : 'No submissions yet'}
                    </span>
                  </p>
                </div>
              </div>

              <div className="space-y-4">
                <DataTable
                  caption="Quiz Attempts (UUID-Scoped)"
                  columns={[
                    {
                      id: 'student',
                      header: 'Student UUID',
                      cell: (a) => <span className="font-mono text-xs">{a.studentUserId}</span>,
                    },
                    {
                      id: 'score',
                      header: 'Effective Score',
                      cell: (a) => (
                        <span className="font-mono text-xs font-bold">
                          {a.adjustedScorePercent ?? a.scorePercent}%
                        </span>
                      ),
                    },
                    {
                      id: 'gate',
                      header: 'Gate Status',
                      cell: (a) => (
                        <StatusPill
                          label={(a.adjustedPassed ?? a.passed) ? 'PASSED' : 'NOT_PASSED'}
                          tone={(a.adjustedPassed ?? a.passed) ? 'success' : 'danger'}
                        />
                      ),
                    },
                    {
                      id: 'status',
                      header: 'Attempt Status',
                      cell: (a) => <span className="font-mono text-xs">{a.status}</span>,
                    },
                    {
                      id: 'submittedAt',
                      header: 'Submitted',
                      cell: (a) => (
                        <span className="text-xs text-charcoal-muted">
                          {formatShortDate(a.submittedAt)}
                        </span>
                      ),
                    },
                  ]}
                  data={progressQuery.data?.quizAttempts ?? []}
                  getRowKey={(a) => a.id}
                  emptyTitle="No quiz attempts recorded yet"
                  emptyDescription="Completed and in-progress quiz attempts for this offering will appear here."
                />

                <DataTable
                  caption="Coding Assessment Submissions (UUID-Scoped)"
                  columns={[
                    {
                      id: 'student',
                      header: 'Student UUID',
                      cell: (s) => <span className="font-mono text-xs">{s.studentUserId}</span>,
                    },
                    {
                      id: 'fileName',
                      header: 'File',
                      cell: (s) => <span className="font-mono text-xs">{s.fileName}</span>,
                    },
                    {
                      id: 'cases',
                      header: 'Test Cases',
                      cell: (s) => (
                        <span className="font-mono text-xs">
                          {s.passedCount}/{s.totalCount} ({s.scorePercent}%)
                        </span>
                      ),
                    },
                    {
                      id: 'passed',
                      header: 'Result',
                      cell: (s) => (
                        <StatusPill
                          label={s.passed ? 'PASSED' : s.status}
                          tone={s.passed ? 'success' : 'danger'}
                        />
                      ),
                    },
                    {
                      id: 'submittedAt',
                      header: 'Submitted',
                      cell: (s) => (
                        <span className="text-xs text-charcoal-muted">
                          {formatShortDate(s.submittedAt)}
                        </span>
                      ),
                    },
                  ]}
                  data={progressQuery.data?.codingSubmissions ?? []}
                  getRowKey={(s) => s.id}
                  emptyTitle="No coding submissions recorded yet"
                  emptyDescription="Java 21 coding lab submissions for this offering will appear here."
                />
              </div>
            </div>
          ),
        },
      ]
    : [];

  return (
    <div className="space-y-8">
      {/* Hero + Real Live Metrics */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">
              Welcome{user ? `, ${user.name}` : ''} · Teaching Portal
            </p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              Faculty Workspace
            </h1>
            <p className="mt-3 text-sm leading-relaxed text-charcoal-muted">
              {overviewQuery.data?.message}
            </p>

            <div className="mt-4">
              <p className="inline-flex items-center rounded-control border border-sand-strong bg-cream px-2.5 py-1 font-mono text-xs text-charcoal">
                Verified Server Role: {overviewQuery.data?.role}
              </p>
            </div>

            <div className="mt-5 flex flex-wrap gap-2.5">
              <Link to="/faculty/control-plane" className={buttonClasses({ variant: 'primary' })}>
                <Layers className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Course Delivery &amp; Studio</span>
                <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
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
                <p className="font-mono text-xs font-semibold text-charcoal">01 · MY OFFERINGS</p>
                <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                  {offeringsQuery.isLoading ? '…' : offerings.length}
                </p>
                <p className="text-xs text-charcoal-muted">Assigned course sections</p>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">
                  02 · PUBLISHED COURSES
                </p>
                <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                  {coursesQuery.isLoading ? '…' : courses.length}
                </p>
                <p className="text-xs text-charcoal">Available master curricula</p>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">
                  03 · DRAFT PERMISSIONS
                </p>
                <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                  {editPermissionsQuery.isLoading ? '…' : activeEditPermissions.length}
                </p>
                <p className="text-xs text-charcoal">Active scoped edit grants</p>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* My Courses & Assigned Offerings */}
      <section className="grid gap-6 lg:grid-cols-12">
        <div className="space-y-4 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 className="font-display text-xl font-bold tracking-tight text-charcoal">
                My Courses &amp; Offerings
              </h2>
              <p className="text-xs text-charcoal-muted">
                Select an offering to inspect chapters, assessments, student roster, chapter
                deadlines, and submission analytics.
              </p>
            </div>
            <Link
              to="/faculty/control-plane?tab=offerings"
              className={buttonClasses({ variant: 'outline', size: 'sm' })}
            >
              <span>Create / Upgrade Offering</span>
              <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
            </Link>
          </div>

          {offeringsQuery.isLoading ? (
            <LoadingState label="Loading assigned offerings..." rows={3} />
          ) : offeringsQuery.isError ? (
            <ErrorState
              message={getErrorMessage(offeringsQuery.error, 'Unable to load your offerings.')}
              action={
                <Button size="sm" variant="outline" onClick={() => void offeringsQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : offerings.length === 0 ? (
            <EmptyState
              icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
              title="No offerings assigned yet"
              description="Launch an offering from a published master course in Course Delivery & Studio, or wait for an Administrator to assign a section."
              action={
                <Link
                  to="/faculty/control-plane?tab=offerings"
                  className={buttonClasses({ variant: 'primary', size: 'sm' })}
                >
                  Open Course Delivery &amp; Studio
                </Link>
              }
            />
          ) : (
            <div className="grid gap-3.5 sm:grid-cols-2">
              {offerings.map((offering) => {
                const isSelected = selectedOffering?.id === offering.id;
                return (
                  <Card
                    key={offering.id}
                    className={isSelected ? 'border-charcoal ring-1 ring-charcoal' : undefined}
                  >
                    <CardHeader className="pb-2">
                      <div className="flex items-start justify-between gap-2">
                        <div>
                          <p className="font-mono text-xs text-charcoal-muted">
                            {offering.courseCode} · {offering.academicTerm}
                          </p>
                          <CardTitle className="mt-0.5 text-base">{offering.title}</CardTitle>
                        </div>
                        <StatusPill
                          label={offering.status}
                          tone={offering.status === 'ACTIVE' ? 'success' : 'neutral'}
                        />
                      </div>
                      <CardDescription>
                        {offering.courseTitle} · Version{' '}
                        {offering.currentVersionNumber ?? '—'}
                      </CardDescription>
                    </CardHeader>
                    <CardContent className="flex flex-wrap items-center justify-between gap-2 pt-2">
                      <Button
                        size="sm"
                        variant={isSelected ? 'primary' : 'outline'}
                        onClick={() => setSelectedOfferingId(offering.id)}
                      >
                        {isSelected ? 'Inspecting Below' : 'Open Offering'}
                      </Button>
                      <Link
                        to={`/faculty/control-plane?tab=progress&offeringId=${offering.id}`}
                        className="text-xs font-medium text-charcoal underline underline-offset-2"
                      >
                        Control Plane
                      </Link>
                    </CardContent>
                  </Card>
                );
              })}
            </div>
          )}

          {/* Selected Offering Interactive Workspace */}
          {selectedOffering ? (
            <Card>
              <CardHeader>
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <p className="font-mono text-xs text-charcoal-muted">
                      {selectedOffering.courseCode} · {selectedOffering.academicTerm} · v
                      {selectedOffering.currentVersionNumber ?? '—'}
                    </p>
                    <CardTitle>{selectedOffering.title}</CardTitle>
                    <CardDescription>{selectedOffering.courseTitle}</CardDescription>
                  </div>
                  <div className="flex flex-wrap gap-2">
                    <Link
                      to={`/faculty/control-plane?tab=mappings&offeringId=${selectedOffering.id}`}
                      className={buttonClasses({ variant: 'outline', size: 'sm' })}
                    >
                      <Users className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Enrollments &amp; Groups</span>
                    </Link>
                  </div>
                </div>
              </CardHeader>
              <CardContent>
                <Tabs
                  items={offeringTabs}
                  ariaLabel="Selected offering workspace"
                  defaultValue="curriculum"
                />
              </CardContent>
            </Card>
          ) : null}
        </div>

        {/* Right Rail: Published Courses & Governance Summary */}
        <aside className="space-y-4 lg:col-span-4">
          <Card>
            <CardHeader>
              <CardTitle className="text-base">Published Master Courses</CardTitle>
              <CardDescription>
                Master curricula are owned by Administrators. Faculty can launch section offerings
                from published versions.
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-2.5">
              {coursesQuery.isLoading ? (
                <LoadingState label="Loading visible courses..." rows={2} />
              ) : coursesQuery.isError ? (
                <ErrorState
                  message={getErrorMessage(coursesQuery.error, 'Unable to load courses.')}
                />
              ) : courses.length === 0 ? (
                <p className="text-xs text-charcoal-muted">No published courses visible yet.</p>
              ) : (
                courses.map((course) => (
                  <div
                    key={course.id}
                    className="rounded-control border border-sand-line bg-sand-soft p-3 space-y-1"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-mono text-xs font-semibold text-charcoal">
                        {course.code}
                      </span>
                      <StatusPill
                        label={course.latestVersionStatus === 'PUBLISHED' ? 'PUBLISHED' : course.status}
                        tone={course.latestVersionStatus === 'PUBLISHED' ? 'success' : 'neutral'}
                      />
                    </div>
                    <p className="text-sm font-medium text-charcoal">{course.title}</p>
                  </div>
                ))
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader>
              <div className="flex items-center gap-2">
                <ShieldCheck className="h-4 w-4 text-charcoal" aria-hidden="true" />
                <CardTitle className="text-base">Draft &amp; AI Review Access</CardTitle>
              </div>
              <CardDescription>
                Scoped DRAFT editing and two-stage AI proposal review require an Admin grant.
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-3">
              <div className="flex items-center justify-between rounded-control border border-sand-line bg-sand-soft px-3 py-2 text-xs">
                <span className="text-charcoal">Active DRAFT permissions</span>
                <StatusPill
                  label={`${activeEditPermissions.length}`}
                  tone={activeEditPermissions.length > 0 ? 'lavender' : 'neutral'}
                />
              </div>

              <div className="flex flex-wrap gap-2">
                <Link
                  to="/faculty/control-plane?tab=drafts"
                  className={buttonClasses({ variant: 'outline', size: 'sm' })}
                >
                  <FileSpreadsheet className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Draft Studio</span>
                </Link>
                <Link
                  to="/faculty/control-plane?tab=ai-review"
                  className={buttonClasses({ variant: 'outline', size: 'sm' })}
                >
                  <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>AI Proposal Review</span>
                </Link>
              </div>

              <div className="border-t border-sand-line pt-3 space-y-1.5 text-xs text-charcoal-muted">
                <p className="flex items-center gap-1.5 font-medium text-charcoal">
                  <CalendarClock className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Deadlines &amp; Monitoring Scope</span>
                </p>
                <p>
                  Quiz attempt scores and Java 21 coding test-case results are monitored by Student
                  UUID. Question-level answer sheets and raw student source code remain isolated.
                </p>
              </div>
            </CardContent>
          </Card>

          <Card>
            <CardContent className="flex items-start gap-2.5 pt-4 text-xs text-charcoal-muted">
              <Code2 className="mt-0.5 h-4 w-4 shrink-0 text-charcoal" aria-hidden="true" />
              <p>
                Need full enrollment transfers, group mapping, or offering version upgrades? Open{' '}
                <Link
                  to="/faculty/control-plane"
                  className="font-medium text-charcoal underline underline-offset-2"
                >
                  Course Delivery &amp; Studio
                </Link>
                .
              </p>
            </CardContent>
          </Card>
        </aside>
      </section>
    </div>
  );
}
