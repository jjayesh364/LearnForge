import { useEffect, useMemo, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  ArrowUpRight,
  BookOpen,
  CalendarClock,
  CheckCircle2,
  Code2,
  Layers,
  Plus,
  Users,
} from 'lucide-react';
import { ApiClientError } from '../../api/client';
import { AlertBanner } from '../../components/AlertBanner';
import {
  FacultyAccordion,
  FacultyProgressBar,
  FacultySearchBar,
} from '../../components/faculty';
import { Button, buttonClasses } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { Tabs, type TabItem } from '../../components/ui/Tabs';
import { cn } from '../../lib/cn';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';

function getErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiClientError) {
    return error.message;
  }
  return error instanceof Error ? error.message : fallback;
}

function getDeadlineStatus(dueAt: string): { label: string; tone: 'danger' | 'mustard' | 'lavender' } {
  const due = new Date(dueAt);
  if (Number.isNaN(due.getTime())) return { label: 'Scheduled', tone: 'lavender' };
  const diffMs = due.getTime() - Date.now();
  if (diffMs < 0) return { label: 'Overdue', tone: 'danger' };
  if (diffMs <= 72 * 60 * 60 * 1000) return { label: 'Due soon', tone: 'mustard' };
  return { label: 'Upcoming', tone: 'lavender' };
}

export function FacultyCoursesPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const queryClient = useQueryClient();

  const [selectedOfferingId, setSelectedOfferingId] = useState(searchParams.get('offeringId') ?? '');
  const [activeTab, setActiveTab] = useState(searchParams.get('tab') ?? 'curriculum');
  const [openChapterId, setOpenChapterId] = useState<string | null>(null);
  const [rosterSearch, setRosterSearch] = useState('');
  const [rosterPage, setRosterPage] = useState(0);
  const [deadlineChapterId, setDeadlineChapterId] = useState('');
  const [deadlineDueAt, setDeadlineDueAt] = useState('');
  const [deadlineBlock, setDeadlineBlock] = useState(false);
  const [deadlineReason, setDeadlineReason] = useState('');
  const [feedback, setFeedback] = useState<{ variant: 'success' | 'error'; message: string } | null>(
    null,
  );

  useEffect(() => {
    document.title = 'My Courses | LearnForge';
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

  const enrollmentsQuery = useQuery({
    queryKey: ['faculty', 'offering-enrollments', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.listEnrollments(selectedOffering!.id),
  });

  const groupsQuery = useQuery({
    queryKey: ['faculty', 'offering-groups', selectedOffering?.id],
    enabled: Boolean(selectedOffering?.id),
    queryFn: () => facultyControlPlaneService.listOfferingGroups(selectedOffering!.id),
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

  const saveDeadlineMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering) throw new Error('Select an offering first.');
      if (!deadlineChapterId) throw new Error('Select a chapter.');
      if (!deadlineDueAt) throw new Error('Choose a due date and time.');
      return facultyControlPlaneService.upsertDeadline(selectedOffering.id, {
        chapterId: deadlineChapterId,
        dueAt: new Date(deadlineDueAt).toISOString(),
        blockAfterDeadline: deadlineBlock,
        changeReason: deadlineReason.trim() || undefined,
      });
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Chapter deadline saved and audited.' });
      setDeadlineReason('');
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'offering-deadlines', selectedOffering?.id],
      });
    },
    onError: (err) => {
      setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to save deadline.') });
    },
  });

  const filteredRoster = useMemo(() => {
    const q = rosterSearch.trim().toLowerCase();
    const list = enrollmentsQuery.data ?? [];
    if (!q) return list;
    return list.filter(
      (e) =>
        (e.studentRegistrationNumber ?? '').toLowerCase().includes(q) ||
        e.status.toLowerCase().includes(q),
    );
  }, [enrollmentsQuery.data, rosterSearch]);

  const pageSize = 10;
  const totalRosterPages = Math.max(1, Math.ceil(filteredRoster.length / pageSize));
  const pagedRoster = useMemo(
    () => filteredRoster.slice(rosterPage * pageSize, (rosterPage + 1) * pageSize),
    [filteredRoster, rosterPage],
  );

  const chapterMap = useMemo(() => {
    const map = new Map<string, string>();
    for (const entry of previewQuery.data?.chapters ?? []) {
      map.set(entry.chapter.id, `Ch. ${entry.chapter.chapterOrder}: ${entry.chapter.title}`);
    }
    return map;
  }, [previewQuery.data]);

  const activeEnrollmentsCount = useMemo(
    () => (enrollmentsQuery.data ?? []).filter((e) => e.status === 'ACTIVE').length,
    [enrollmentsQuery.data],
  );

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading your courses and offerings..." rows={4} />;
  }

  if (offeringsQuery.isError) {
    return (
      <ErrorState
        title="Unable to load courses"
        message={getErrorMessage(offeringsQuery.error, 'Unable to load assigned offerings.')}
        action={
          <Button size="sm" variant="outline" onClick={() => void offeringsQuery.refetch()}>
            Retry
          </Button>
        }
      />
    );
  }

  if (!selectedOffering) {
    return (
      <div className="space-y-6 animate-faculty-enter">
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">My Courses</h1>
        <EmptyState
          icon={<Layers className="h-6 w-6" aria-hidden="true" />}
          title="No course offerings assigned yet"
          description="Launch an offering from any published master course in the Course Control Plane."
          action={
            <Link
              to="/faculty/control-plane?tab=offerings"
              className={buttonClasses({ variant: 'primary', size: 'sm' })}
            >
              <Plus className="h-4 w-4" aria-hidden="true" />
              <span>Create Offering</span>
            </Link>
          }
        />
      </div>
    );
  }

  const tabs: TabItem[] = [
    {
      id: 'curriculum',
      label: 'Curriculum & Assessments',
      badge: previewQuery.data?.chapters.length ?? 0,
      content: previewQuery.isLoading ? (
        <LoadingState label="Loading curriculum..." rows={3} />
      ) : previewQuery.isError ? (
        <ErrorState message={getErrorMessage(previewQuery.error, 'Unable to load curriculum.')} />
      ) : (previewQuery.data?.chapters.length ?? 0) === 0 ? (
        <EmptyState
          icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
          title="No chapters available"
          description="Chapters appear once published in the master course version."
        />
      ) : (
        <div className="space-y-3">
          {previewQuery.data!.chapters.map((entry, idx) => {
            const quizCount = entry.assessments.filter((a) => a.assessmentType === 'QUIZ').length;
            const codingCount = entry.assessments.filter((a) => a.assessmentType === 'CODING').length;
            const isOpen = openChapterId ? openChapterId === entry.chapter.id : idx === 0;

            return (
              <FacultyAccordion
                key={entry.chapter.id}
                open={isOpen}
                onToggle={() =>
                  setOpenChapterId((prev) => (prev === entry.chapter.id ? '__none__' : entry.chapter.id))
                }
                title={
                  <span>
                    <span className="mr-2 font-mono text-xs font-semibold text-lavender-deep">
                      Chapter {entry.chapter.chapterOrder}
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
                  <div className="space-y-2">
                    <p className="text-xs font-semibold uppercase tracking-wider text-charcoal-subtle">
                      Lessons &amp; Materials
                    </p>
                    {entry.lessons.length === 0 ? (
                      <p className="text-xs text-charcoal-muted">No lessons in this chapter.</p>
                    ) : (
                      <ul className="space-y-1.5">
                        {entry.lessons.map((l) => (
                          <li
                            key={l.lesson.id}
                            className="flex items-center justify-between rounded-xl border border-sand-line bg-cream px-3 py-2 text-xs"
                          >
                            <span className="font-medium text-charcoal">
                              {l.lesson.lessonOrder}. {l.lesson.title}
                            </span>
                            <span className="font-mono text-[11px] text-charcoal-muted">
                              {l.materials.length} material(s)
                            </span>
                          </li>
                        ))}
                      </ul>
                    )}
                  </div>
                  <div className="space-y-2">
                    <p className="text-xs font-semibold uppercase tracking-wider text-charcoal-subtle">
                      Assessments
                    </p>
                    {entry.assessments.length === 0 ? (
                      <p className="text-xs text-charcoal-muted">No assessments in this chapter.</p>
                    ) : (
                      <ul className="space-y-1.5">
                        {entry.assessments.map((a) => (
                          <li
                            key={a.id}
                            className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-sand-line bg-cream px-3 py-2 text-xs"
                          >
                            <div className="flex min-w-0 items-center gap-2">
                              {a.assessmentType === 'CODING' ? (
                                <Code2 className="h-3.5 w-3.5 shrink-0 text-lavender-deep" aria-hidden="true" />
                              ) : (
                                <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-olive" aria-hidden="true" />
                              )}
                              <span className="truncate font-semibold text-charcoal">{a.title}</span>
                            </div>
                            <div className="flex items-center gap-1.5">
                              <StatusPill label={a.isRequired ? 'Required' : 'Optional'} tone="neutral" />
                              <StatusPill
                                label={`Pass ${a.passingScorePercent}%`}
                                tone={a.isActive ? 'success' : 'neutral'}
                              />
                            </div>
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
          <div className="flex flex-wrap items-center justify-between gap-3">
            <FacultySearchBar
              value={rosterSearch}
              onChange={(v) => {
                setRosterSearch(v);
                setRosterPage(0);
              }}
              placeholder="Search by registration number or status..."
              ariaLabel="Search student roster"
              className="flex-1"
            />
            <Link
              to={`/faculty/students?offeringId=${encodeURIComponent(selectedOffering.id)}`}
              className={buttonClasses({ variant: 'outline', size: 'sm' })}
            >
              <Users className="h-4 w-4" aria-hidden="true" />
              <span>Manage Groups &amp; Enrollments</span>
            </Link>
          </div>

          <div className="flex flex-wrap gap-2">
            {(groupsQuery.data ?? []).map((g) => (
              <StatusPill key={g.id} label={`Group: ${g.groupCode} (${g.groupName})`} tone="lavender" />
            ))}
          </div>

          {enrollmentsQuery.isLoading ? (
            <LoadingState label="Loading enrolled students..." rows={3} />
          ) : (
            <>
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
                    header: 'Enrollment Status',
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
                        {row.activeGroupSourceCount > 0 ? `${row.activeGroupSourceCount} Group(s)` : ''}
                      </span>
                    ),
                  },
                  {
                    id: 'enrolledAt',
                    header: 'Enrolled',
                    cell: (row) => (
                      <span className="text-xs text-charcoal-muted">
                        {new Date(row.enrolledAt).toLocaleDateString()}
                      </span>
                    ),
                  },
                ]}
                data={pagedRoster}
                getRowKey={(row) => row.id}
                emptyTitle="No matching students"
                emptyDescription="Try clearing your search or map a student cohort group."
              />
              {totalRosterPages > 1 ? (
                <div className="flex items-center justify-between text-xs text-charcoal-muted">
                  <span>
                    Page {rosterPage + 1} of {totalRosterPages} ({filteredRoster.length} total)
                  </span>
                  <div className="flex gap-2">
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={rosterPage === 0}
                      onClick={() => setRosterPage((p) => Math.max(0, p - 1))}
                    >
                      Previous
                    </Button>
                    <Button
                      size="sm"
                      variant="outline"
                      disabled={rosterPage + 1 >= totalRosterPages}
                      onClick={() => setRosterPage((p) => Math.min(totalRosterPages - 1, p + 1))}
                    >
                      Next
                    </Button>
                  </div>
                </div>
              ) : null}
            </>
          )}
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
                <CardTitle className="text-base">Schedule Chapter Deadline</CardTitle>
                <CardDescription>Changes are audited and enforced on student submissions.</CardDescription>
              </div>
            </CardHeader>
            <CardContent className="space-y-3">
              <div>
                <label htmlFor="mc-deadline-chapter" className="block text-xs font-semibold text-charcoal">
                  Chapter
                </label>
                <select
                  id="mc-deadline-chapter"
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
                <label htmlFor="mc-deadline-due" className="block text-xs font-semibold text-charcoal">
                  Due Date &amp; Time
                </label>
                <input
                  id="mc-deadline-due"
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
                <label htmlFor="mc-deadline-reason" className="block text-xs font-semibold text-charcoal">
                  Audit Reason (optional)
                </label>
                <input
                  id="mc-deadline-reason"
                  type="text"
                  value={deadlineReason}
                  onChange={(e) => setDeadlineReason(e.target.value)}
                  placeholder="e.g. Lab schedule alignment"
                  className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                />
              </div>
              <Button
                variant="primary"
                disabled={saveDeadlineMutation.isPending}
                onClick={() => saveDeadlineMutation.mutate()}
              >
                <CalendarClock className="h-4 w-4" aria-hidden="true" />
                <span>{saveDeadlineMutation.isPending ? 'Saving...' : 'Save Deadline'}</span>
              </Button>
            </CardContent>
          </Card>

          <Card className="rounded-2xl">
            <CardHeader>
              <div>
                <CardTitle className="text-base">Active Deadlines</CardTitle>
                <CardDescription>Status reflects current local time.</CardDescription>
              </div>
            </CardHeader>
            <CardContent>
              <DataTable
                caption="Active chapter deadlines"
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
                    header: 'Due Date',
                    cell: (d) => (
                      <span className="font-mono text-xs">{new Date(d.dueAt).toLocaleString()}</span>
                    ),
                  },
                  {
                    id: 'status',
                    header: 'Status',
                    cell: (d) => {
                      const st = getDeadlineStatus(d.dueAt);
                      return <StatusPill label={st.label} tone={st.tone} />;
                    },
                  },
                ]}
                data={deadlinesQuery.data ?? []}
                getRowKey={(d) => d.id}
                emptyTitle="No chapter deadlines configured"
                emptyDescription="Select a chapter on the left to set a deadline."
              />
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
        <LoadingState label="Loading submissions..." rows={4} />
      ) : (
        <div className="space-y-4">
          <div className="grid gap-3 sm:grid-cols-3">
            <div className="rounded-2xl border border-sand-line bg-cream p-4">
              <p className="text-xs text-charcoal-muted">Chapter Unlocks</p>
              <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                {progressQuery.data?.unlocks.length ?? 0}
              </p>
            </div>
            <div className="rounded-2xl border border-sand-line bg-cream p-4">
              <p className="text-xs text-charcoal-muted">Quiz Attempts</p>
              <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                {progressQuery.data?.quizAttempts.length ?? 0}
              </p>
              <FacultyProgressBar
                className="mt-2"
                value={(progressQuery.data?.quizAttempts ?? []).filter((a) => a.adjustedPassed ?? a.passed).length}
                max={Math.max(1, progressQuery.data?.quizAttempts.length ?? 0)}
                tone="mustard"
              />
            </div>
            <div className="rounded-2xl border border-sand-line bg-cream p-4">
              <p className="text-xs text-charcoal-muted">Coding Submissions</p>
              <p className="mt-1 font-display text-2xl font-bold text-charcoal">
                {progressQuery.data?.codingSubmissions.length ?? 0}
              </p>
              <FacultyProgressBar
                className="mt-2"
                value={(progressQuery.data?.codingSubmissions ?? []).filter((s) => s.passed).length}
                max={Math.max(1, progressQuery.data?.codingSubmissions.length ?? 0)}
                tone="lavender"
              />
            </div>
          </div>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card className="rounded-2xl">
              <CardHeader>
                <CardTitle className="text-base">Quiz Attempts</CardTitle>
              </CardHeader>
              <CardContent>
                <DataTable
                  caption="Student quiz attempts"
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
                        <span className="text-xs">{chapterMap.get(a.chapterId) ?? a.chapterId}</span>
                      ),
                    },
                    {
                      id: 'score',
                      header: 'Score',
                      cell: (a) => (
                        <span className="font-mono text-xs">{a.adjustedScorePercent ?? a.scorePercent}%</span>
                      ),
                    },
                  ]}
                  data={progressQuery.data?.quizAttempts ?? []}
                  getRowKey={(a) => a.id}
                  emptyTitle="No quiz attempts"
                  emptyDescription="Student quiz attempts appear here."
                />
              </CardContent>
            </Card>

            <Card className="rounded-2xl">
              <CardHeader>
                <CardTitle className="text-base">Coding Submissions</CardTitle>
              </CardHeader>
              <CardContent>
                <DataTable
                  caption="Student coding submissions"
                  columns={[
                    {
                      id: 'student',
                      header: 'Registration Number',
                      cell: (s) => (
                        <span className="font-mono text-xs">{s.studentRegistrationNumber ?? '—'}</span>
                      ),
                    },
                    {
                      id: 'score',
                      header: 'Tests',
                      cell: (s) => (
                        <span className="font-mono text-xs">
                          {s.passedCount}/{s.totalCount} ({s.scorePercent}%)
                        </span>
                      ),
                    },
                    {
                      id: 'status',
                      header: 'Status',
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
                  emptyTitle="No coding submissions"
                  emptyDescription="Java 21 coding lab results appear here."
                />
              </CardContent>
            </Card>
          </div>
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6 animate-faculty-enter">
      {/* Course Overview Header */}
      <div className="rounded-2xl border border-sand-line bg-gradient-to-r from-[#F4EEFB] via-cream to-sand-soft p-5 shadow-sm">
        <div className="flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between">
          <div>
            <div className="flex flex-wrap items-center gap-2 text-xs text-charcoal-muted">
              <span className="font-mono font-semibold text-charcoal">{selectedOffering.courseCode}</span>
              <span aria-hidden="true">·</span>
              <span>{selectedOffering.academicTerm}</span>
              <span aria-hidden="true">·</span>
              <span>Version {selectedOffering.currentVersionNumber}</span>
              <StatusPill
                label={selectedOffering.status}
                tone={selectedOffering.status === 'ACTIVE' ? 'success' : 'neutral'}
              />
            </div>
            <h1 className="mt-1 font-display text-2xl font-extrabold text-charcoal-ink">
              {selectedOffering.title}
            </h1>
            <p className="mt-0.5 text-sm text-charcoal-muted">
              {selectedOffering.courseTitle} · {activeEnrollmentsCount} active enrolled students
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2.5">
            <select
              aria-label="Select course offering"
              value={selectedOffering.id}
              onChange={(e) => {
                const nextId = e.target.value;
                setSelectedOfferingId(nextId);
                setOpenChapterId(null);
                const next = new URLSearchParams(searchParams);
                next.set('offeringId', nextId);
                setSearchParams(next, { replace: true });
              }}
              className="rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs font-semibold text-charcoal"
            >
              {offerings.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.courseCode} · {o.title} ({o.academicTerm})
                </option>
              ))}
            </select>

            <Link
              to={`/faculty/control-plane?tab=offerings&offeringId=${encodeURIComponent(selectedOffering.id)}`}
              className={cn(
                buttonClasses({ variant: 'primary', size: 'sm' }),
                'rounded-xl',
              )}
            >
              <span>Offering Control Plane</span>
              <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
            </Link>
          </div>
        </div>
      </div>

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      <Tabs
        items={tabs}
        ariaLabel="Course workspace tabs"
        value={activeTab}
        onValueChange={(nextTab) => {
          setActiveTab(nextTab);
          const next = new URLSearchParams(searchParams);
          next.set('tab', nextTab);
          setSearchParams(next, { replace: true });
        }}
      />
    </div>
  );
}
