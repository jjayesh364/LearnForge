import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowRightLeft, BookOpen, CalendarClock, Plus, ShieldCheck } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { CourseCurriculumStudio } from '../components/studio/CourseCurriculumStudio';
import { FacultyAiReviewWorkspace } from '../components/studio/FacultyAiReviewWorkspace';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { facultyControlPlaneService } from '../services/facultyControlPlaneService';
import type { CourseVersionResponse, EnrollmentResponse } from '../types/api';

export function FacultyControlPlanePage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const queryClient = useQueryClient();
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  const allowedTabs = useMemo(
    () => new Set(['offerings', 'mappings', 'progress', 'drafts', 'ai-review']),
    [],
  );
  const initialTab = searchParams.get('tab');
  const [activeTab, setActiveTab] = useState(
    initialTab && allowedTabs.has(initialTab) ? initialTab : 'offerings',
  );

  const [selectedCourseId, setSelectedCourseId] = useState('');
  const [selectedOfferingId, setSelectedOfferingId] = useState(searchParams.get('offeringId') ?? '');
  const [previewVersionId, setPreviewVersionId] = useState('');

  // Create Faculty offering form
  const [newOfferingVersionId, setNewOfferingVersionId] = useState('');
  const [newOfferingTitle, setNewOfferingTitle] = useState('');
  const [newOfferingTerm, setNewOfferingTerm] = useState('Fall 2026');

  // Upgrade & confirm
  const [upgradeTargetVersionId, setUpgradeTargetVersionId] = useState('');
  const [confirmUpgradeOpen, setConfirmUpgradeOpen] = useState(false);

  // Deadlines (NO delete/deactivation allowed)
  const [deadlineChapterId, setDeadlineChapterId] = useState('');
  const [deadlineDueAt, setDeadlineDueAt] = useState('');
  const [deadlineBlock, setDeadlineBlock] = useState(false);
  const [deadlineReason, setDeadlineReason] = useState('');
  const [historyChapterId, setHistoryChapterId] = useState('');

  // Group mapping, UUID direct enroll, drop, transfer
  const [mapGroupId, setMapGroupId] = useState('');
  const [directStudentUuid, setDirectStudentUuid] = useState('');
  const [enrollmentToDrop, setEnrollmentToDrop] = useState<EnrollmentResponse | null>(null);
  const [transferStudentUuid, setTransferStudentUuid] = useState('');
  const [transferFromId, setTransferFromId] = useState('');
  const [transferToId, setTransferToId] = useState('');
  const [transferReason, setTransferReason] = useState('');

  useEffect(() => {
    document.title = 'Faculty Control Plane | University Assessment Platform';
  }, []);

  const coursesQuery = useQuery({
    queryKey: ['faculty', 'courses'],
    queryFn: () => facultyControlPlaneService.listVisibleCourses(),
  });

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const editPermsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const activeGroupsQuery = useQuery({
    queryKey: ['faculty', 'groups'],
    queryFn: () => facultyControlPlaneService.listActiveGroups(),
  });

  const courses = coursesQuery.data ?? [];
  const selectedCourse = useMemo(
    () => courses.find((c) => c.id === selectedCourseId) ?? courses[0] ?? null,
    [courses, selectedCourseId],
  );

  const courseVersionsQuery = useQuery({
    queryKey: ['faculty', 'course-versions', selectedCourse?.id],
    enabled: Boolean(selectedCourse),
    queryFn: () => facultyControlPlaneService.listVisibleVersions(selectedCourse!.id),
  });

  const offerings = offeringsQuery.data ?? [];
  const selectedOffering = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

  const selectedOfferingCourseVersionsQuery = useQuery({
    queryKey: ['faculty', 'offering-course-versions', selectedOffering?.courseId],
    enabled: Boolean(selectedOffering),
    queryFn: () => facultyControlPlaneService.listVisibleVersions(selectedOffering!.courseId),
  });

  const offeringPreviewQuery = useQuery({
    queryKey: ['faculty', 'preview', selectedOffering?.currentCourseVersionId],
    enabled: Boolean(selectedOffering?.currentCourseVersionId),
    queryFn: () =>
      facultyControlPlaneService.previewVersion(selectedOffering!.currentCourseVersionId),
  });

  const catalogPreviewQuery = useQuery({
    queryKey: ['faculty', 'catalog-preview', previewVersionId],
    enabled: Boolean(previewVersionId),
    queryFn: () => facultyControlPlaneService.previewVersion(previewVersionId),
  });

  const deadlinesQuery = useQuery({
    queryKey: ['faculty', 'deadlines', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => facultyControlPlaneService.listDeadlines(selectedOffering!.id),
  });

  const deadlineHistoryQuery = useQuery({
    queryKey: ['faculty', 'deadline-history', selectedOffering?.id, historyChapterId],
    enabled: Boolean(selectedOffering && historyChapterId),
    queryFn: () =>
      facultyControlPlaneService.listDeadlineHistory(selectedOffering!.id, historyChapterId),
  });

  const offeringGroupsQuery = useQuery({
    queryKey: ['faculty', 'offering-groups', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => facultyControlPlaneService.listOfferingGroups(selectedOffering!.id),
  });

  const enrollmentsQuery = useQuery({
    queryKey: ['faculty', 'enrollments', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => facultyControlPlaneService.listEnrollments(selectedOffering!.id),
  });

  const progressQuery = useQuery({
    queryKey: ['faculty', 'progress', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => facultyControlPlaneService.getOfferingProgress(selectedOffering!.id),
  });

  const handleErr = (err: unknown, fallback: string) => {
    setFeedback({
      variant: 'error',
      message: err instanceof ApiClientError ? err.message : fallback,
    });
  };

  const createOfferingMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.createOffering({
        courseVersionId: newOfferingVersionId,
        title: newOfferingTitle,
        academicTerm: newOfferingTerm,
      }),
    onSuccess: async (created) => {
      setSelectedOfferingId(created.id);
      setNewOfferingTitle('');
      setFeedback({ variant: 'success', message: `Created Faculty offering "${created.title}".` });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offerings'] });
    },
    onError: (err) => handleErr(err, 'Unable to create offering.'),
  });

  const upgradeOfferingMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.upgradeOffering(selectedOffering!.id, upgradeTargetVersionId),
    onSuccess: async () => {
      setConfirmUpgradeOpen(false);
      setFeedback({ variant: 'success', message: 'Upgraded offering via security-definer routine.' });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offerings'] });
    },
    onError: (err) => {
      setConfirmUpgradeOpen(false);
      handleErr(err, 'Unable to upgrade offering version.');
    },
  });

  const upsertDeadlineMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.upsertDeadline(selectedOffering!.id, {
        chapterId: deadlineChapterId,
        dueAt: new Date(deadlineDueAt).toISOString(),
        blockAfterDeadline: deadlineBlock,
        changeReason: deadlineReason || undefined,
      }),
    onSuccess: async () => {
      setDeadlineReason('');
      setFeedback({ variant: 'success', message: 'Saved deadline and recorded history.' });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'deadlines', selectedOffering?.id] });
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'deadline-history', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Unable to save deadline.'),
  });

  const mapGroupMutation = useMutation({
    mutationFn: () => facultyControlPlaneService.mapGroupToOffering(selectedOffering!.id, mapGroupId),
    onSuccess: async () => {
      setMapGroupId('');
      setFeedback({ variant: 'success', message: 'Mapped group and synced offering roster.' });
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'offering-groups', selectedOffering?.id],
      });
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Unable to map group.'),
  });

  const enrollDirectMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.enrollStudentDirect(selectedOffering!.id, {
        registrationNumber: directStudentUuid.trim(),
      }),
    onSuccess: async () => {
      setDirectStudentUuid('');
      setFeedback({ variant: 'success', message: 'Enrolled student into offering.' });
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Unable to enroll student.'),
  });

  const dropEnrollmentMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.dropEnrollment(selectedOffering!.id, enrollmentToDrop!.id),
    onSuccess: async () => {
      setEnrollmentToDrop(null);
      setFeedback({ variant: 'success', message: 'Marked enrollment DROPPED.' });
      await queryClient.invalidateQueries({
        queryKey: ['faculty', 'enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => {
      setEnrollmentToDrop(null);
      handleErr(err, 'Unable to drop enrollment.');
    },
  });

  const transferMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.transferStudent({
        registrationNumber: transferStudentUuid.trim(),
        fromOfferingId: transferFromId,
        toOfferingId: transferToId,
        reason: transferReason || undefined,
      }),
    onSuccess: async () => {
      setTransferReason('');
      setFeedback({ variant: 'success', message: 'Transferred student across jointly taught offerings.' });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'enrollments'] });
    },
    onError: (err) => handleErr(err, 'Transfer rejected.'),
  });

  const publishedVersionsForCourse: CourseVersionResponse[] = (
    courseVersionsQuery.data ?? []
  ).filter((v) => v.status === 'PUBLISHED');

  const publishedVersionsForSelectedOffering: CourseVersionResponse[] = (
    selectedOfferingCourseVersionsQuery.data ?? []
  ).filter((v) => v.status === 'PUBLISHED');

  const activeEditableCourseIds = new Set(
    (editPermsQuery.data ?? [])
      .filter(
        (p) =>
          p.status === 'ACTIVE' &&
          !p.revokedAt &&
          (!p.expiresAt || new Date(p.expiresAt).getTime() > Date.now()),
      )
      .map((p) => p.courseId),
  );
  const permittedCourses = courses.filter((c) => activeEditableCourseIds.has(c.id));

  const tabs: TabItem[] = [
    {
      id: 'offerings',
      label: 'Published Catalog & My Offerings',
      badge: offerings.length,
      content: (
        <div className="space-y-6">
          <div className="grid gap-6 lg:grid-cols-12">
            <Card className="lg:col-span-6">
              <CardHeader>
                <CardTitle>Browse Published Master Courses</CardTitle>
                <CardDescription>
                  Select any published version to preview curriculum or launch a section offering.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-4">
                {coursesQuery.isLoading ? (
                  <LoadingState label="Loading published catalog..." />
                ) : coursesQuery.isError ? (
                  <ErrorState
                    message="Unable to load published courses."
                    action={
                      <Button size="sm" variant="outline" onClick={() => void coursesQuery.refetch()}>
                        Retry
                      </Button>
                    }
                  />
                ) : courses.length === 0 ? (
                  <EmptyState
                    icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
                    title="No published courses available"
                    description="An Admin must publish at least one course version before offerings can be created."
                  />
                ) : (
                  <div className="space-y-3">
                    <div className="flex flex-wrap gap-2">
                      {courses.map((c) => (
                        <button
                          key={c.id}
                          type="button"
                          onClick={() => {
                            setSelectedCourseId(c.id);
                            setNewOfferingVersionId('');
                            setPreviewVersionId('');
                          }}
                          className={`rounded-control border px-3 py-1.5 text-xs ${
                            selectedCourse?.id === c.id
                              ? 'border-charcoal bg-charcoal text-cream'
                              : 'border-sand-strong bg-cream text-charcoal hover:bg-sand'
                          }`}
                        >
                          <span className="font-mono font-bold">{c.code}</span> · {c.title}
                        </button>
                      ))}
                    </div>

                    {selectedCourse ? (
                      <form
                        onSubmit={(e) => {
                          e.preventDefault();
                          createOfferingMutation.mutate();
                        }}
                        className="space-y-2 rounded-card border border-sand-line bg-sand-soft p-3"
                      >
                        <p className="text-xs font-bold uppercase text-charcoal-muted">
                          Launch New Offering for {selectedCourse.code}
                        </p>
                        <div className="flex flex-wrap gap-2">
                          <select
                            aria-label="Published version to deliver"
                            required
                            value={newOfferingVersionId}
                            onChange={(e) => {
                              setNewOfferingVersionId(e.target.value);
                              setPreviewVersionId(e.target.value);
                            }}
                            className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                          >
                            <option value="">Select published version...</option>
                            {publishedVersionsForCourse.map((v) => (
                              <option key={v.id} value={v.id}>
                                v{v.versionNumber} — {v.title}
                              </option>
                            ))}
                          </select>
                        </div>
                        <div className="grid gap-2 md:grid-cols-2">
                          <input
                            aria-label="Section offering title"
                            required
                            placeholder="Section B — Morning Lab"
                            value={newOfferingTitle}
                            onChange={(e) => setNewOfferingTitle(e.target.value)}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                          />
                          <input
                            aria-label="Academic term"
                            required
                            value={newOfferingTerm}
                            onChange={(e) => setNewOfferingTerm(e.target.value)}
                            className="rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                          />
                        </div>
                        <Button
                          type="submit"
                          size="sm"
                          disabled={!newOfferingVersionId || createOfferingMutation.isPending}
                        >
                          <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                          Create Faculty Offering
                        </Button>
                      </form>
                    ) : null}

                    {catalogPreviewQuery.data ? (
                      <div className="rounded-card border border-sand-line bg-cream p-3 text-xs">
                        <p className="font-bold text-charcoal">
                          Curriculum Preview: v{catalogPreviewQuery.data.version.versionNumber} (
                          {catalogPreviewQuery.data.chapters.length} chapters)
                        </p>
                        <ul className="mt-1 space-y-1 text-charcoal-muted">
                          {catalogPreviewQuery.data.chapters.map((ch) => (
                            <li key={ch.chapter.id}>
                              Ch {ch.chapter.chapterOrder}: {ch.chapter.title} ({ch.lessons.length} lessons,{' '}
                              {ch.assessments.length} assessments)
                            </li>
                          ))}
                        </ul>
                      </div>
                    ) : null}
                  </div>
                )}
              </CardContent>
            </Card>

            <Card className="lg:col-span-6">
              <CardHeader>
                <CardTitle>My Authorized Offerings</CardTitle>
                <CardDescription>
                  Scoped strictly to offerings you created or were explicitly assigned to by Admin.
                </CardDescription>
              </CardHeader>
              <CardContent>
                <DataTable
                  caption="My Authorized Offerings"
                  columns={[
                    {
                      id: 'section',
                      header: 'Offering',
                      cell: (o) => (
                        <button
                          type="button"
                          onClick={() => setSelectedOfferingId(o.id)}
                          className="text-left hover:underline"
                        >
                          <p className="font-mono text-xs font-bold text-lavender-deep">
                            {o.courseCode} · v{o.currentVersionNumber ?? 1}
                          </p>
                          <p className="font-semibold text-charcoal">{o.title}</p>
                        </button>
                      ),
                    },
                    {
                      id: 'term',
                      header: 'Term',
                      cell: (o) => <span className="text-xs text-charcoal-muted">{o.academicTerm}</span>,
                    },
                    {
                      id: 'status',
                      header: 'Status',
                      cell: (o) => <StatusPill label={o.status} tone="success" />,
                    },
                    {
                      id: 'select',
                      header: 'Manage',
                      cell: (o) => (
                        <Button size="sm" variant="outline" onClick={() => setSelectedOfferingId(o.id)}>
                          Select
                        </Button>
                      ),
                    },
                  ]}
                  data={offerings}
                  getRowKey={(o) => o.id}
                  emptyTitle="No offerings yet"
                  emptyDescription="Create an offering from the published catalog on the left."
                />
              </CardContent>
            </Card>
          </div>

          {selectedOffering ? (
            <Card>
              <CardHeader>
                <CardTitle>
                  Manage Offering: {selectedOffering.courseCode} — {selectedOffering.title}
                </CardTitle>
              </CardHeader>
              <CardContent className="grid gap-6 lg:grid-cols-2">
                <div className="space-y-4">
                  <div className="rounded-card border border-sand-line bg-sand-soft p-3">
                    <p className="text-xs font-bold uppercase text-charcoal-muted">
                      Upgrade Offering Version
                    </p>
                    <div className="mt-2 flex gap-2">
                      <select
                        aria-label="Target published version for upgrade"
                        value={upgradeTargetVersionId}
                        onChange={(e) => setUpgradeTargetVersionId(e.target.value)}
                        className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="">Select published version...</option>
                        {publishedVersionsForSelectedOffering.map((v) => (
                          <option key={v.id} value={v.id}>
                            v{v.versionNumber} — {v.title}
                          </option>
                        ))}
                      </select>
                      <Button
                        size="sm"
                        disabled={!upgradeTargetVersionId}
                        onClick={() => setConfirmUpgradeOpen(true)}
                      >
                        Upgrade Version
                      </Button>
                    </div>
                  </div>

                  <div className="space-y-3 rounded-card border border-sand-line bg-cream p-3">
                    <p className="flex items-center gap-2 text-xs font-bold uppercase text-charcoal-muted">
                      <CalendarClock className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                      Chapter Deadlines (History Preserved)
                    </p>
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        upsertDeadlineMutation.mutate();
                      }}
                      className="grid gap-2 md:grid-cols-2"
                    >
                      <select
                        aria-label="Chapter for deadline"
                        required
                        value={deadlineChapterId}
                        onChange={(e) => {
                          setDeadlineChapterId(e.target.value);
                          setHistoryChapterId(e.target.value);
                        }}
                        className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                      >
                        <option value="">Select chapter...</option>
                        {(offeringPreviewQuery.data?.chapters ?? []).map((c) => (
                          <option key={c.chapter.id} value={c.chapter.id}>
                            Ch {c.chapter.chapterOrder}: {c.chapter.title}
                          </option>
                        ))}
                      </select>
                      <input
                        aria-label="Deadline timestamp"
                        type="datetime-local"
                        required
                        value={deadlineDueAt}
                        onChange={(e) => setDeadlineDueAt(e.target.value)}
                        className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                      />
                      <input
                        aria-label="Deadline reason"
                        placeholder="Change reason"
                        value={deadlineReason}
                        onChange={(e) => setDeadlineReason(e.target.value)}
                        className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                      />
                      <div className="flex items-center justify-between gap-2">
                        <label className="flex items-center gap-1.5 text-xs">
                          <input
                            type="checkbox"
                            checked={deadlineBlock}
                            onChange={(e) => setDeadlineBlock(e.target.checked)}
                          />
                          Block after deadline
                        </label>
                        <Button type="submit" size="sm">
                          Save
                        </Button>
                      </div>
                    </form>
                    <div className="space-y-1 text-xs">
                      {(deadlinesQuery.data ?? []).map((d) => (
                        <div
                          key={d.id}
                          className="flex items-center justify-between rounded border border-sand-line bg-sand-soft px-2 py-1"
                        >
                          <span>
                            Ch {d.chapterOrder}: {new Date(d.dueAt).toLocaleString()}
                          </span>
                          <button
                            type="button"
                            onClick={() => setHistoryChapterId(d.chapterId)}
                            className="font-semibold text-lavender-deep underline"
                          >
                            View History
                          </button>
                        </div>
                      ))}
                    </div>
                    {deadlineHistoryQuery.data && deadlineHistoryQuery.data.length > 0 ? (
                      <div className="rounded border border-sand-line bg-sand-soft p-2 text-[11px] text-charcoal-muted">
                        {deadlineHistoryQuery.data.map((h) => (
                          <p key={h.id}>
                            {new Date(h.changedAt).toLocaleString()} →{' '}
                            {new Date(h.newDueAt).toLocaleString()}
                          </p>
                        ))}
                      </div>
                    ) : null}
                  </div>
                </div>

                <div className="space-y-4">
                  <div className="space-y-2 rounded-card border border-sand-line bg-cream p-3">
                    <p className="text-xs font-bold uppercase text-charcoal-muted">
                      Map Student Group / Direct Student Enrollment
                    </p>
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        mapGroupMutation.mutate();
                      }}
                      className="flex gap-2"
                    >
                      <select
                        aria-label="Map student group"
                        required
                        value={mapGroupId}
                        onChange={(e) => setMapGroupId(e.target.value)}
                        className="flex-1 rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                      >
                        <option value="">Select active group...</option>
                        {(activeGroupsQuery.data ?? []).map((g) => (
                          <option key={g.id} value={g.id}>
                            {g.code} — {g.name} ({g.activeMemberCount})
                          </option>
                        ))}
                      </select>
                      <Button type="submit" size="sm" disabled={!mapGroupId}>
                        Map
                      </Button>
                    </form>
                    <div className="space-y-1 text-xs">
                      {(offeringGroupsQuery.data ?? [])
                        .filter((mg) => mg.status === 'ACTIVE')
                        .map((mg) => (
                          <div
                            key={mg.id}
                            className="flex items-center justify-between rounded border border-sand-line bg-sand-soft px-2 py-1"
                          >
                            <span className="font-mono">{mg.groupCode}</span>
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() =>
                                facultyControlPlaneService
                                  .unmapGroupFromOffering(selectedOffering.id, mg.groupId)
                                  .then(() => {
                                    void queryClient.invalidateQueries({
                                      queryKey: ['faculty', 'offering-groups', selectedOffering.id],
                                    });
                                    void queryClient.invalidateQueries({
                                      queryKey: ['faculty', 'enrollments', selectedOffering.id],
                                    });
                                  })
                              }
                            >
                              Unmap
                            </Button>
                          </div>
                        ))}
                    </div>

                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        enrollDirectMutation.mutate();
                      }}
                      className="flex gap-2 border-t border-sand-line pt-2"
                    >
                      <input
                        aria-label="Student Registration Number for direct enrollment"
                        required
                        placeholder="Student Registration Number (e.g. 2502050107)"
                        value={directStudentUuid}
                        onChange={(e) => setDirectStudentUuid(e.target.value)}
                        className="flex-1 rounded-control border border-sand-strong bg-cream px-2 py-1 font-mono text-xs"
                      />
                      <Button type="submit" size="sm">
                        Enroll Student
                      </Button>
                    </form>

                    <DataTable
                      caption="Offering Student Enrollments"
                      columns={[
                        {
                          id: 'studentUuid',
                          header: 'Registration Number',
                          cell: (e) => (
                            <span className="font-mono text-xs">{e.studentRegistrationNumber ?? '—'}</span>
                          ),
                        },
                        {
                          id: 'status',
                          header: 'Status',
                          cell: (e) => (
                            <StatusPill
                              label={e.status}
                              tone={e.status === 'ACTIVE' ? 'success' : 'neutral'}
                            />
                          ),
                        },
                        {
                          id: 'drop',
                          header: 'Action',
                          cell: (e) =>
                            e.status === 'ACTIVE' ? (
                              <Button
                                size="sm"
                                variant="outline"
                                onClick={() => setEnrollmentToDrop(e)}
                              >
                                Drop
                              </Button>
                            ) : null,
                        },
                      ]}
                      data={enrollmentsQuery.data ?? []}
                      getRowKey={(e) => e.id}
                      emptyTitle="No student enrollments yet"
                      emptyDescription="Map a student group or enroll a student by registration number."
                    />
                  </div>

                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      transferMutation.mutate();
                    }}
                    className="space-y-2 rounded-card border border-sand-line bg-sand-soft p-3"
                  >
                    <p className="flex items-center gap-1.5 text-xs font-bold uppercase text-charcoal-muted">
                      <ArrowRightLeft className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                      Joint-Offering Student Transfer
                    </p>
                    <input
                      aria-label="Student Registration Number for transfer"
                      required
                      placeholder="Student Registration Number"
                      value={transferStudentUuid}
                      onChange={(e) => setTransferStudentUuid(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-cream px-2 py-1 font-mono text-xs"
                    />
                    <div className="grid gap-2 md:grid-cols-2">
                      <select
                        aria-label="From offering"
                        required
                        value={transferFromId}
                        onChange={(e) => setTransferFromId(e.target.value)}
                        className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-xs"
                      >
                        <option value="">From offering...</option>
                        {offerings.map((o) => (
                          <option key={o.id} value={o.id}>
                            {o.courseCode} — {o.title}
                          </option>
                        ))}
                      </select>
                      <select
                        aria-label="To offering"
                        required
                        value={transferToId}
                        onChange={(e) => setTransferToId(e.target.value)}
                        className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-xs"
                      >
                        <option value="">To offering...</option>
                        {offerings.map((o) => (
                          <option key={o.id} value={o.id}>
                            {o.courseCode} — {o.title}
                          </option>
                        ))}
                      </select>
                    </div>
                    <input
                      aria-label="Transfer reason"
                      placeholder="Reason"
                      value={transferReason}
                      onChange={(e) => setTransferReason(e.target.value)}
                      className="w-full rounded-control border border-sand-strong bg-cream px-2 py-1 text-xs"
                    />
                    <Button type="submit" size="sm">
                      Transfer Between My Offerings
                    </Button>
                  </form>
                </div>
              </CardContent>
            </Card>
          ) : null}
        </div>
      ),
    },
    {
      id: 'progress',
      label: 'Offering Progress',
      content: selectedOffering ? (
        <Card>
          <CardHeader>
            <CardTitle>Student Progress — {selectedOffering.title}</CardTitle>
            <CardDescription>
              Student progression and assessment monitoring for this offering.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            {progressQuery.isLoading ? (
              <LoadingState label="Loading offering progress..." />
            ) : progressQuery.isError ? (
              <ErrorState
                message="Unable to load progress monitoring data."
                action={
                  <Button size="sm" variant="outline" onClick={() => void progressQuery.refetch()}>
                    Retry
                  </Button>
                }
              />
            ) : (
              <div className="grid gap-4 md:grid-cols-3">
                <div className="rounded-card border border-sand-line bg-sand-soft p-3">
                  <p className="font-mono text-xs text-charcoal-muted">Chapter Unlocks</p>
                  <p className="font-display text-2xl font-bold text-charcoal">
                    {progressQuery.data?.unlocks.length ?? 0}
                  </p>
                </div>
                <div className="rounded-card border border-sand-line bg-sand-soft p-3">
                  <p className="font-mono text-xs text-charcoal-muted">Quiz Attempts</p>
                  <p className="font-display text-2xl font-bold text-charcoal">
                    {progressQuery.data?.quizAttempts.length ?? 0}
                  </p>
                </div>
                <div className="rounded-card border border-sand-line bg-sand-soft p-3">
                  <p className="font-mono text-xs text-charcoal-muted">Coding Submissions</p>
                  <p className="font-display text-2xl font-bold text-charcoal">
                    {progressQuery.data?.codingSubmissions.length ?? 0}
                  </p>
                </div>
              </div>
            )}

            <DataTable
              caption="Student Quiz Attempts"
              columns={[
                {
                  id: 'student',
                  header: 'Registration Number',
                  cell: (a) => (
                    <span className="font-mono text-xs">{a.studentRegistrationNumber ?? '—'}</span>
                  ),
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
                  id: 'passed',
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
              ]}
              data={progressQuery.data?.quizAttempts ?? []}
              getRowKey={(a) => a.id}
              emptyTitle="No quiz attempts recorded yet"
              emptyDescription="Student quiz attempts for this offering will appear here."
            />
          </CardContent>
        </Card>
      ) : (
        <EmptyState
          icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
          title="Select an offering"
          description="Select an authorized offering in the first tab to monitor student progress."
        />
      ),
    },
    {
      id: 'drafts',
      label: 'Permitted Draft Studio',
      badge: permittedCourses.length,
      content: (
        <div className="space-y-4">
          {permittedCourses.length === 0 ? (
            <EmptyState
              icon={<ShieldCheck className="h-5 w-5" aria-hidden="true" />}
              title="No active DRAFT edit permissions"
              description="Admins can grant scoped, optionally expiring DRAFT edit permission per master course."
            />
          ) : (
            permittedCourses.map((course) => (
              <div key={course.id} className="rounded-panel border border-sand-line bg-cream p-5">
                <CourseCurriculumStudio mode="FACULTY_DRAFT" course={course} />
              </div>
            ))
          )}
        </div>
      ),
    },
    {
      id: 'ai-review',
      label: 'AI Proposal Review',
      badge: permittedCourses.length,
      content: <FacultyAiReviewWorkspace />,
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        title="Faculty Control Plane"
        description="Browse published master courses, launch and upgrade section offerings, manage cohorts and audited chapter deadlines, and edit permitted DRAFT curricula."
      />
      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}
      <Tabs
        items={tabs}
        ariaLabel="Faculty control plane workspaces"
        value={activeTab}
        onValueChange={(nextTab) => {
          setActiveTab(nextTab);
          const next = new URLSearchParams(searchParams);
          next.set('tab', nextTab);
          setSearchParams(next, { replace: true });
        }}
      />

      <ConfirmDialog
        open={confirmUpgradeOpen}
        title="Upgrade Offering Course Version?"
        description="Upgrading moves active students forward cleanly while preserving all historical quiz attempts and coding submissions under their prior offering-version assignment."
        confirmLabel="Upgrade Version"
        isSubmitting={upgradeOfferingMutation.isPending}
        onCancel={() => setConfirmUpgradeOpen(false)}
        onConfirm={() => upgradeOfferingMutation.mutate()}
      />

      <ConfirmDialog
        open={Boolean(enrollmentToDrop)}
        title="Drop Student Enrollment?"
        description="Student enrollment becomes DROPPED while retaining historical submissions."
        confirmLabel="Drop Enrollment"
        destructive
        isSubmitting={dropEnrollmentMutation.isPending}
        onCancel={() => setEnrollmentToDrop(null)}
        onConfirm={() => {
          if (enrollmentToDrop) dropEnrollmentMutation.mutate();
        }}
      />
    </div>
  );
}
