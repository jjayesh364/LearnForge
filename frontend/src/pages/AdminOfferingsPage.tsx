import { useEffect, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowRightLeft, CalendarClock, Plus, Users } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { adminService } from '../services/adminService';
import { courseStudioService } from '../services/courseStudioService';
import type {
  AdminAttemptLookupResponse,
  CourseVersionResponse,
  EnrollmentResponse,
  OfferingResponse,
} from '../types/api';

export function AdminOfferingsPage() {
  const queryClient = useQueryClient();
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  // Selected offering & course
  const [selectedOfferingId, setSelectedOfferingId] = useState('');
  const [offeringCourseId, setOfferingCourseId] = useState('');
  const [offeringVersionId, setOfferingVersionId] = useState('');
  const [offeringTitle, setOfferingTitle] = useState('');
  const [offeringTerm, setOfferingTerm] = useState('Fall 2026');
  const [offeringFacultyId, setOfferingFacultyId] = useState('');

  // Upgrade & faculty assignment
  const [upgradeTargetVersionId, setUpgradeTargetVersionId] = useState('');
  const [assignFacultyId, setAssignFacultyId] = useState('');
  const [facultyToRemove, setFacultyToRemove] = useState<string | null>(null);

  // Deadlines
  const [deadlineChapterId, setDeadlineChapterId] = useState('');
  const [deadlineDueAt, setDeadlineDueAt] = useState('');
  const [deadlineBlock, setDeadlineBlock] = useState(false);
  const [deadlineReason, setDeadlineReason] = useState('');
  const [historyChapterId, setHistoryChapterId] = useState('');

  // Groups
  const [selectedGroupId, setSelectedGroupId] = useState('');
  const [groupCode, setGroupCode] = useState('');
  const [groupName, setGroupName] = useState('');
  const [groupTerm, setGroupTerm] = useState('Fall 2026');
  const [memberStudentId, setMemberStudentId] = useState('');

  // Enrollment mapping, drop, transfer & adjustment
  const [mapGroupId, setMapGroupId] = useState('');
  const [directStudentId, setDirectStudentId] = useState('');
  const [enrollmentToDrop, setEnrollmentToDrop] = useState<EnrollmentResponse | null>(null);
  const [dropReason, setDropReason] = useState('');

  const [transferStudentId, setTransferStudentId] = useState('');
  const [transferFromId, setTransferFromId] = useState('');
  const [transferToId, setTransferToId] = useState('');
  const [transferReason, setTransferReason] = useState('');

  const [adjustStudentRegNo, setAdjustStudentRegNo] = useState('');
  const [foundAttempts, setFoundAttempts] = useState<AdminAttemptLookupResponse[]>([]);
  const [attemptLookupSearched, setAttemptLookupSearched] = useState(false);
  const [adjustAttemptId, setAdjustAttemptId] = useState('');
  const [adjustScore, setAdjustScore] = useState(85);
  const [adjustPassed, setAdjustPassed] = useState(true);
  const [adjustReason, setAdjustReason] = useState('');

  useEffect(() => {
    document.title = 'Offerings & Groups | University Assessment Platform';
  }, []);

  const coursesQuery = useQuery({
    queryKey: ['admin', 'courses', 'ACTIVE'],
    queryFn: () => courseStudioService.listCourses('ACTIVE', ''),
  });

  const offeringsQuery = useQuery({
    queryKey: ['admin', 'offerings'],
    queryFn: () => courseStudioService.listOfferings(),
  });

  const groupsQuery = useQuery({
    queryKey: ['admin', 'groups'],
    queryFn: () => courseStudioService.listGroups(),
  });

  const facultyUsersQuery = useQuery({
    queryKey: ['admin', 'users', 'FACULTY'],
    queryFn: () => adminService.listUsers({ role: 'FACULTY', status: 'ACTIVE', size: 100 }),
  });

  const studentUsersQuery = useQuery({
    queryKey: ['admin', 'users', 'STUDENT'],
    queryFn: () => adminService.listUsers({ role: 'STUDENT', status: 'ACTIVE', size: 100 }),
  });

  const createCourseVersionsQuery = useQuery({
    queryKey: ['admin', 'versions-for-offering-create', offeringCourseId],
    enabled: Boolean(offeringCourseId),
    queryFn: () => courseStudioService.listVersions(offeringCourseId),
  });

  const offerings = offeringsQuery.data ?? [];
  const selectedOffering: OfferingResponse | null = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

  const selectedCourseVersionsQuery = useQuery({
    queryKey: ['admin', 'versions-for-selected-offering', selectedOffering?.courseId],
    enabled: Boolean(selectedOffering),
    queryFn: () => courseStudioService.listVersions(selectedOffering!.courseId),
  });

  const offeringPreviewQuery = useQuery({
    queryKey: ['studio', 'ADMIN', 'preview', selectedOffering?.currentCourseVersionId],
    enabled: Boolean(selectedOffering?.currentCourseVersionId),
    queryFn: () => courseStudioService.previewVersion(selectedOffering!.currentCourseVersionId),
  });

  const offeringFacultyQuery = useQuery({
    queryKey: ['admin', 'offering-faculty', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => courseStudioService.listOfferingFaculty(selectedOffering!.id),
  });

  const offeringDeadlinesQuery = useQuery({
    queryKey: ['admin', 'offering-deadlines', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => courseStudioService.listOfferingDeadlines(selectedOffering!.id),
  });

  const deadlineHistoryQuery = useQuery({
    queryKey: ['admin', 'deadline-history', selectedOffering?.id, historyChapterId],
    enabled: Boolean(selectedOffering && historyChapterId),
    queryFn: () =>
      courseStudioService.listOfferingDeadlineHistory(selectedOffering!.id, historyChapterId),
  });

  const offeringGroupsQuery = useQuery({
    queryKey: ['admin', 'offering-groups', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => courseStudioService.listOfferingGroups(selectedOffering!.id),
  });

  const offeringEnrollmentsQuery = useQuery({
    queryKey: ['admin', 'offering-enrollments', selectedOffering?.id],
    enabled: Boolean(selectedOffering),
    queryFn: () => courseStudioService.listOfferingEnrollments(selectedOffering!.id),
  });

  const groups = groupsQuery.data ?? [];
  const activeGroupId =
    selectedGroupId && groups.some((g) => g.id === selectedGroupId)
      ? selectedGroupId
      : groups[0]?.id ?? '';

  const groupMembersQuery = useQuery({
    queryKey: ['admin', 'group-members', activeGroupId],
    enabled: Boolean(activeGroupId),
    queryFn: () => courseStudioService.listGroupMembers(activeGroupId),
  });

  const handleErr = (err: unknown, fallback: string) => {
    setFeedback({
      variant: 'error',
      message: err instanceof ApiClientError ? err.message : fallback,
    });
  };

  const createOfferingMutation = useMutation({
    mutationFn: () =>
      courseStudioService.createOffering({
        courseVersionId: offeringVersionId,
        title: offeringTitle,
        academicTerm: offeringTerm,
        facultyUserId: offeringFacultyId || undefined,
      }),
    onSuccess: async (created) => {
      setSelectedOfferingId(created.id);
      setOfferingTitle('');
      setFeedback({ variant: 'success', message: `Created offering "${created.title}".` });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'offerings'] });
    },
    onError: (err) => handleErr(err, 'Failed to create offering.'),
  });

  const upgradeOfferingMutation = useMutation({
    mutationFn: () =>
      courseStudioService.upgradeOffering(selectedOffering!.id, upgradeTargetVersionId),
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Upgraded offering to selected PUBLISHED version.' });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'offerings'] });
    },
    onError: (err) => handleErr(err, 'Failed to upgrade offering version.'),
  });

  const assignFacultyMutation = useMutation({
    mutationFn: () =>
      courseStudioService.assignOfferingFaculty(selectedOffering!.id, assignFacultyId),
    onSuccess: async () => {
      setAssignFacultyId('');
      setFeedback({ variant: 'success', message: 'Assigned Faculty to offering.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-faculty', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Failed to assign Faculty.'),
  });

  const removeFacultyMutation = useMutation({
    mutationFn: (fid: string) =>
      courseStudioService.removeOfferingFaculty(selectedOffering!.id, fid),
    onSuccess: async () => {
      setFacultyToRemove(null);
      setFeedback({ variant: 'success', message: 'Removed Faculty assignment.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-faculty', selectedOffering?.id],
      });
    },
    onError: (err) => {
      setFacultyToRemove(null);
      handleErr(err, 'Failed to remove Faculty assignment.');
    },
  });

  const upsertDeadlineMutation = useMutation({
    mutationFn: () =>
      courseStudioService.upsertOfferingDeadline(selectedOffering!.id, {
        chapterId: deadlineChapterId,
        dueAt: new Date(deadlineDueAt).toISOString(),
        blockAfterDeadline: deadlineBlock,
        changeReason: deadlineReason || undefined,
      }),
    onSuccess: async () => {
      setDeadlineReason('');
      setFeedback({ variant: 'success', message: 'Saved chapter deadline and recorded history.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-deadlines', selectedOffering?.id],
      });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'deadline-history', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Failed to save chapter deadline.'),
  });

  const createGroupMutation = useMutation({
    mutationFn: () =>
      courseStudioService.createGroup({
        code: groupCode,
        name: groupName,
        academicTerm: groupTerm || undefined,
      }),
    onSuccess: async (created) => {
      setSelectedGroupId(created.id);
      setGroupCode('');
      setGroupName('');
      setFeedback({ variant: 'success', message: `Created group ${created.code}.` });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'groups'] });
    },
    onError: (err) => handleErr(err, 'Failed to create group.'),
  });

  const addGroupMemberMutation = useMutation({
    mutationFn: () => courseStudioService.addGroupMember(activeGroupId, memberStudentId),
    onSuccess: async () => {
      setMemberStudentId('');
      setFeedback({
        variant: 'success',
        message: 'Added student to group and synchronized active offering enrollments.',
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'group-members', activeGroupId] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'groups'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'offering-enrollments'] });
    },
    onError: (err) => handleErr(err, 'Failed to add student member.'),
  });

  const removeGroupMemberMutation = useMutation({
    mutationFn: (sid: string) => courseStudioService.removeGroupMember(activeGroupId, sid),
    onSuccess: async () => {
      setFeedback({
        variant: 'success',
        message: 'Removed member and resynchronized group-based enrollments.',
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'group-members', activeGroupId] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'groups'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'offering-enrollments'] });
    },
    onError: (err) => handleErr(err, 'Failed to remove student member.'),
  });

  const mapGroupMutation = useMutation({
    mutationFn: () => courseStudioService.mapGroupToOffering(selectedOffering!.id, mapGroupId),
    onSuccess: async () => {
      setMapGroupId('');
      setFeedback({ variant: 'success', message: 'Mapped group and synced student enrollments.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-groups', selectedOffering?.id],
      });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Failed to map group to offering.'),
  });

  const enrollDirectMutation = useMutation({
    mutationFn: () =>
      courseStudioService.enrollStudentDirect(selectedOffering!.id, directStudentId),
    onSuccess: async () => {
      setDirectStudentId('');
      setFeedback({ variant: 'success', message: 'Enrolled student directly into offering.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => handleErr(err, 'Failed to enroll student.'),
  });

  const dropEnrollmentMutation = useMutation({
    mutationFn: () =>
      courseStudioService.dropEnrollment(enrollmentToDrop!.id, dropReason || undefined),
    onSuccess: async () => {
      setEnrollmentToDrop(null);
      setDropReason('');
      setFeedback({
        variant: 'success',
        message: 'Enrollment marked DROPPED while preserving historical submissions.',
      });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'offering-enrollments', selectedOffering?.id],
      });
    },
    onError: (err) => {
      setEnrollmentToDrop(null);
      handleErr(err, 'Failed to drop enrollment.');
    },
  });

  const transferMutation = useMutation({
    mutationFn: () =>
      courseStudioService.transferStudent({
        studentUserId: transferStudentId,
        fromOfferingId: transferFromId,
        toOfferingId: transferToId,
        reason: transferReason || undefined,
      }),
    onSuccess: async () => {
      setTransferReason('');
      setFeedback({ variant: 'success', message: 'Transferred student between offerings cleanly.' });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'offering-enrollments'] });
    },
    onError: (err) => handleErr(err, 'Failed to execute student transfer.'),
  });

  const lookupAttemptsMutation = useMutation({
    mutationFn: () =>
      courseStudioService.listSubmittedAttemptsByRegistrationNumber(
        selectedOffering!.id,
        adjustStudentRegNo.trim(),
      ),
    onSuccess: (attempts) => {
      setFoundAttempts(attempts);
      setAttemptLookupSearched(true);
      setAdjustAttemptId(attempts.length === 1 ? attempts[0].id : '');
    },
    onError: (err) => {
      setFoundAttempts([]);
      setAttemptLookupSearched(false);
      setAdjustAttemptId('');
      handleErr(err, 'Unable to look up submitted attempts.');
    },
  });

  const adjustAttemptMutation = useMutation({
    mutationFn: () =>
      courseStudioService.adjustAttemptScore(adjustAttemptId, {
        newScorePercent: adjustScore,
        newPassed: adjustPassed,
        adjustmentReason: adjustReason,
      }),
    onSuccess: () => {
      setAdjustReason('');
      setFeedback({ variant: 'success', message: 'Recorded immutable Admin score adjustment.' });
    },
    onError: (err) => handleErr(err, 'Failed to adjust attempt score.'),
  });

  const publishedCreateVersions: CourseVersionResponse[] = (
    createCourseVersionsQuery.data ?? []
  ).filter((v) => v.status === 'PUBLISHED');

  const publishedUpgradeVersions: CourseVersionResponse[] = (
    selectedCourseVersionsQuery.data ?? []
  ).filter((v) => v.status === 'PUBLISHED');

  const tabItems: TabItem[] = [
    {
      id: 'offerings',
      label: 'Course Offerings & Deadlines',
      badge: offerings.length,
      content: (
        <div className="space-y-6">
          <div className="grid gap-6 lg:grid-cols-12">
            <Card className="lg:col-span-5">
              <CardHeader>
                <CardTitle>Create Course Offering</CardTitle>
                <CardDescription>
                  Select a published version and optionally pre-assign a Faculty member.
                </CardDescription>
              </CardHeader>
              <CardContent>
                <form
                  onSubmit={(e) => {
                    e.preventDefault();
                    createOfferingMutation.mutate();
                  }}
                  className="space-y-3"
                >
                  <select
                    aria-label="Master course for offering"
                    required
                    value={offeringCourseId}
                    onChange={(e) => {
                      setOfferingCourseId(e.target.value);
                      setOfferingVersionId('');
                    }}
                    className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                  >
                    <option value="">Select active master course...</option>
                    {(coursesQuery.data ?? []).map((c) => (
                      <option key={c.id} value={c.id}>
                        {c.code} — {c.title}
                      </option>
                    ))}
                  </select>
                  <select
                    aria-label="Published version for offering"
                    required
                    value={offeringVersionId}
                    onChange={(e) => setOfferingVersionId(e.target.value)}
                    className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                  >
                    <option value="">Select published version...</option>
                    {publishedCreateVersions.map((v) => (
                      <option key={v.id} value={v.id}>
                        v{v.versionNumber} — {v.title}
                      </option>
                    ))}
                  </select>
                  <input
                    aria-label="Offering title"
                    required
                    placeholder="Offering section title"
                    value={offeringTitle}
                    onChange={(e) => setOfferingTitle(e.target.value)}
                    className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                  />
                  <input
                    aria-label="Academic term"
                    required
                    placeholder="Fall 2026"
                    value={offeringTerm}
                    onChange={(e) => setOfferingTerm(e.target.value)}
                    className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                  />
                  <select
                    aria-label="Optional faculty instructor"
                    value={offeringFacultyId}
                    onChange={(e) => setOfferingFacultyId(e.target.value)}
                    className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                  >
                    <option value="">Unassigned (assign faculty later)</option>
                    {(facultyUsersQuery.data?.items ?? []).map((u) => (
                      <option key={u.id} value={u.id}>
                        {u.name} ({u.email})
                      </option>
                    ))}
                  </select>
                  <Button type="submit" disabled={!offeringVersionId || createOfferingMutation.isPending}>
                    <Plus className="h-4 w-4" aria-hidden="true" />
                    Create Offering
                  </Button>
                </form>
              </CardContent>
            </Card>

            <Card className="lg:col-span-7">
              <CardHeader>
                <CardTitle>Active Offerings</CardTitle>
              </CardHeader>
              <CardContent>
                {offeringsQuery.isLoading ? (
                  <LoadingState label="Loading offerings..." />
                ) : (
                  <DataTable
                    caption="Course Offerings"
                    columns={[
                      {
                        id: 'title',
                        header: 'Offering',
                        cell: (o) => (
                          <button
                            type="button"
                            onClick={() => setSelectedOfferingId(o.id)}
                            className="text-left hover:underline"
                          >
                            <p className="font-mono text-xs font-bold text-lavender-deep">
                              {o.courseCode} · {o.academicTerm}
                            </p>
                            <p className="font-semibold text-charcoal">{o.title}</p>
                          </button>
                        ),
                      },
                      {
                        id: 'version',
                        header: 'Version',
                        cell: (o) => (
                          <span className="font-mono text-xs">v{o.currentVersionNumber ?? 1}</span>
                        ),
                      },
                      {
                        id: 'status',
                        header: 'Status',
                        cell: (o) => (
                          <StatusPill
                            label={o.status}
                            tone={o.status === 'ACTIVE' ? 'success' : 'neutral'}
                          />
                        ),
                      },
                      {
                        id: 'select',
                        header: 'Inspect',
                        cell: (o) => (
                          <Button size="sm" variant="outline" onClick={() => setSelectedOfferingId(o.id)}>
                            Manage
                          </Button>
                        ),
                      },
                    ]}
                    data={offerings}
                    getRowKey={(o) => o.id}
                    emptyTitle="No offerings created"
                    emptyDescription="Create an offering on the left once a course version is published."
                  />
                )}
              </CardContent>
            </Card>
          </div>

          {selectedOffering ? (
            <Card>
              <CardHeader>
                <CardTitle>
                  Manage Offering: {selectedOffering.courseCode} — {selectedOffering.title}
                </CardTitle>
                <CardDescription>
                  Immutable version upgrades, Faculty instructors, and audited chapter deadlines.
                </CardDescription>
              </CardHeader>
              <CardContent className="grid gap-6 lg:grid-cols-2">
                <div className="space-y-4">
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      upgradeOfferingMutation.mutate();
                    }}
                    className="space-y-2 rounded-card border border-sand-line bg-sand-soft p-3"
                  >
                    <p className="text-xs font-bold uppercase text-charcoal-muted">
                      Upgrade Active Offering Version
                    </p>
                    <div className="flex gap-2">
                      <select
                        aria-label="Target published version for upgrade"
                        value={upgradeTargetVersionId}
                        onChange={(e) => setUpgradeTargetVersionId(e.target.value)}
                        className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="">Select published version...</option>
                        {publishedUpgradeVersions.map((v) => (
                          <option key={v.id} value={v.id}>
                            v{v.versionNumber} — {v.title}
                          </option>
                        ))}
                      </select>
                      <Button type="submit" size="sm" disabled={!upgradeTargetVersionId}>
                        Upgrade
                      </Button>
                    </div>
                  </form>

                  <div className="space-y-2 rounded-card border border-sand-line bg-cream p-3">
                    <p className="text-xs font-bold uppercase text-charcoal-muted">
                      Assigned Faculty Instructors
                    </p>
                    <ul className="space-y-1.5 text-xs">
                      {(offeringFacultyQuery.data ?? [])
                        .filter((f) => f.status === 'ACTIVE')
                        .map((f) => (
                          <li
                            key={f.id}
                            className="flex items-center justify-between rounded border border-sand-line bg-sand-soft px-2.5 py-1.5"
                          >
                            <span className="font-mono">
                              {f.facultyIdentifier
                                ? f.facultyName
                                  ? `${f.facultyIdentifier} (${f.facultyName})`
                                  : f.facultyIdentifier
                                : (f.facultyName ?? '—')}
                            </span>
                            <Button
                              size="sm"
                              variant="ghost"
                              onClick={() => setFacultyToRemove(f.facultyUserId)}
                            >
                              Remove
                            </Button>
                          </li>
                        ))}
                    </ul>
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        assignFacultyMutation.mutate();
                      }}
                      className="flex gap-2 pt-2"
                    >
                      <select
                        aria-label="Assign faculty instructor"
                        value={assignFacultyId}
                        onChange={(e) => setAssignFacultyId(e.target.value)}
                        className="flex-1 rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                      >
                        <option value="">Assign Faculty...</option>
                        {(facultyUsersQuery.data?.items ?? []).map((u) => (
                          <option key={u.id} value={u.id}>
                            {u.name}
                          </option>
                        ))}
                      </select>
                      <Button type="submit" size="sm" disabled={!assignFacultyId}>
                        Assign
                      </Button>
                    </form>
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
                      aria-label="Due date and time"
                      type="datetime-local"
                      required
                      value={deadlineDueAt}
                      onChange={(e) => setDeadlineDueAt(e.target.value)}
                      className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                    />
                    <input
                      aria-label="Deadline change reason"
                      placeholder="Change reason"
                      value={deadlineReason}
                      onChange={(e) => setDeadlineReason(e.target.value)}
                      className="rounded-control border border-sand-strong bg-cream px-2 py-1 text-sm"
                    />
                    <div className="flex items-center justify-between gap-2">
                      <label className="flex items-center gap-1.5 text-xs text-charcoal">
                        <input
                          type="checkbox"
                          checked={deadlineBlock}
                          onChange={(e) => setDeadlineBlock(e.target.checked)}
                        />
                        Block after deadline
                      </label>
                      <Button type="submit" size="sm">
                        Save Deadline
                      </Button>
                    </div>
                  </form>

                  <div className="space-y-1 text-xs">
                    {(offeringDeadlinesQuery.data ?? []).map((d) => (
                      <div
                        key={d.id}
                        className="flex items-center justify-between rounded border border-sand-line bg-sand-soft px-2.5 py-1.5"
                      >
                        <span>
                          Ch {d.chapterOrder}: {d.chapterTitle} —{' '}
                          <span className="font-mono">{new Date(d.dueAt).toLocaleString()}</span>
                        </span>
                        <button
                          type="button"
                          onClick={() => setHistoryChapterId(d.chapterId)}
                          className="font-semibold text-lavender-deep underline"
                        >
                          History
                        </button>
                      </div>
                    ))}
                  </div>

                  {deadlineHistoryQuery.data && deadlineHistoryQuery.data.length > 0 ? (
                    <div className="rounded border border-sand-line bg-sand-soft p-2 text-[11px] text-charcoal-muted">
                      <p className="font-bold text-charcoal">Audit History:</p>
                      {deadlineHistoryQuery.data.map((h) => (
                        <p key={h.id}>
                          {new Date(h.changedAt).toLocaleString()} →{' '}
                          {new Date(h.newDueAt).toLocaleString()} (block:{' '}
                          {String(h.newBlockAfterDeadline)}) {h.changeReason ? `· ${h.changeReason}` : ''}
                        </p>
                      ))}
                    </div>
                  ) : null}
                </div>
              </CardContent>
            </Card>
          ) : null}
        </div>
      ),
    },
    {
      id: 'groups',
      label: 'Student Groups',
      badge: groups.length,
      content: (
        <div className="grid gap-6 lg:grid-cols-12">
          <Card className="lg:col-span-5">
            <CardHeader>
              <CardTitle>Create Student Group</CardTitle>
              <CardDescription>
                Changes to group membership automatically sync enrollments across mapped offerings.
              </CardDescription>
            </CardHeader>
            <CardContent>
              <form
                onSubmit={(e) => {
                  e.preventDefault();
                  createGroupMutation.mutate();
                }}
                className="space-y-3"
              >
                <input
                  aria-label="Group code"
                  required
                  placeholder="COHORT-2026-A"
                  value={groupCode}
                  onChange={(e) => setGroupCode(e.target.value)}
                  className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 font-mono text-sm uppercase"
                />
                <input
                  aria-label="Group name"
                  required
                  placeholder="CS Honors Section A"
                  value={groupName}
                  onChange={(e) => setGroupName(e.target.value)}
                  className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                />
                <input
                  aria-label="Group academic term"
                  placeholder="Fall 2026"
                  value={groupTerm}
                  onChange={(e) => setGroupTerm(e.target.value)}
                  className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                />
                <Button type="submit" disabled={createGroupMutation.isPending}>
                  <Users className="h-4 w-4" aria-hidden="true" />
                  Create Student Group
                </Button>
              </form>
            </CardContent>
          </Card>

          <Card className="lg:col-span-7">
            <CardHeader>
              <CardTitle>Groups & Roster Sync</CardTitle>
            </CardHeader>
            <CardContent className="space-y-4">
              <div className="flex flex-wrap gap-2">
                {groups.map((g) => (
                  <button
                    key={g.id}
                    type="button"
                    onClick={() => setSelectedGroupId(g.id)}
                    className={`rounded-control border px-3 py-1.5 text-xs ${
                      g.id === activeGroupId
                        ? 'border-charcoal bg-charcoal text-cream'
                        : 'border-sand-strong bg-cream text-charcoal hover:bg-sand'
                    }`}
                  >
                    <span className="font-mono font-bold">{g.code}</span> · {g.name} ({g.activeMemberCount})
                  </button>
                ))}
              </div>

              {activeGroupId ? (
                <div className="space-y-3 border-t border-sand-line pt-3">
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      addGroupMemberMutation.mutate();
                    }}
                    className="flex gap-2"
                  >
                    <select
                      aria-label="Add student to group"
                      required
                      value={memberStudentId}
                      onChange={(e) => setMemberStudentId(e.target.value)}
                      className="flex-1 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                    >
                      <option value="">Select active student...</option>
                      {(studentUsersQuery.data?.items ?? []).map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.name} ({s.email})
                        </option>
                      ))}
                    </select>
                    <Button type="submit" size="sm" disabled={!memberStudentId}>
                      Add Member
                    </Button>
                  </form>

                  <DataTable
                    caption="Group Members"
                    columns={[
                      {
                        id: 'student',
                        header: 'Registration Number',
                        cell: (m) => (
                          <span className="font-mono text-xs">{m.studentRegistrationNumber ?? '—'}</span>
                        ),
                      },
                      {
                        id: 'status',
                        header: 'Status',
                        cell: (m) => (
                          <StatusPill
                            label={m.status}
                            tone={m.status === 'ACTIVE' ? 'success' : 'neutral'}
                          />
                        ),
                      },
                      {
                        id: 'action',
                        header: 'Action',
                        cell: (m) =>
                          m.status === 'ACTIVE' ? (
                            <Button
                              size="sm"
                              variant="outline"
                              onClick={() => removeGroupMemberMutation.mutate(m.studentUserId)}
                            >
                              Remove
                            </Button>
                          ) : null,
                      },
                    ]}
                    data={groupMembersQuery.data ?? []}
                    getRowKey={(m) => m.id}
                    emptyTitle="No group members yet"
                    emptyDescription="Add students above to enroll them across mapped offerings."
                  />
                </div>
              ) : (
                <EmptyState
                  icon={<Users className="h-5 w-5" aria-hidden="true" />}
                  title="Select or create a group"
                  description="Manage cohort rosters for automated offering enrollment."
                />
              )}
            </CardContent>
          </Card>
        </div>
      ),
    },
    {
      id: 'enrollments',
      label: 'Enrollments, Transfers & Adjustments',
      content: (
        <div className="space-y-6">
          {selectedOffering ? (
            <div className="grid gap-6 lg:grid-cols-2">
              <Card>
                <CardHeader>
                  <CardTitle>Map Groups & Enroll Students ({selectedOffering.title})</CardTitle>
                </CardHeader>
                <CardContent className="space-y-4">
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      mapGroupMutation.mutate();
                    }}
                    className="flex gap-2"
                  >
                    <select
                      aria-label="Map student group to offering"
                      required
                      value={mapGroupId}
                      onChange={(e) => setMapGroupId(e.target.value)}
                      className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                    >
                      <option value="">Map active group...</option>
                      {groups
                        .filter((g) => g.status === 'ACTIVE')
                        .map((g) => (
                          <option key={g.id} value={g.id}>
                            {g.code} — {g.name}
                          </option>
                        ))}
                    </select>
                    <Button type="submit" size="sm" disabled={!mapGroupId}>
                      Map Group
                    </Button>
                  </form>

                  <div className="space-y-1 text-xs">
                    {(offeringGroupsQuery.data ?? [])
                      .filter((mg) => mg.status === 'ACTIVE')
                      .map((mg) => (
                        <div
                          key={mg.id}
                          className="flex items-center justify-between rounded border border-sand-line bg-sand-soft px-2.5 py-1.5"
                        >
                          <span>
                            <strong className="font-mono">{mg.groupCode}</strong> — {mg.groupName}
                          </span>
                          <Button
                            size="sm"
                            variant="ghost"
                            onClick={() =>
                              courseStudioService
                                .unmapGroupFromOffering(selectedOffering.id, mg.groupId)
                                .then(() => {
                                  void queryClient.invalidateQueries({
                                    queryKey: ['admin', 'offering-groups', selectedOffering.id],
                                  });
                                  void queryClient.invalidateQueries({
                                    queryKey: ['admin', 'offering-enrollments', selectedOffering.id],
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
                    className="flex gap-2 border-t border-sand-line pt-3"
                  >
                    <select
                      aria-label="Enroll student directly"
                      required
                      value={directStudentId}
                      onChange={(e) => setDirectStudentId(e.target.value)}
                      className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                    >
                      <option value="">Direct enroll student...</option>
                      {(studentUsersQuery.data?.items ?? []).map((s) => (
                        <option key={s.id} value={s.id}>
                          {s.name} ({s.email})
                        </option>
                      ))}
                    </select>
                    <Button type="submit" size="sm" disabled={!directStudentId}>
                      Enroll
                    </Button>
                  </form>

                  <DataTable
                    caption="Offering Enrollments"
                    columns={[
                      {
                        id: 'student',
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
                        id: 'sources',
                        header: 'Sources',
                        cell: (e) => (
                          <span className="font-mono text-xs text-charcoal-muted">
                            {e.hasDirectSource ? 'Direct' : ''}
                            {e.activeGroupSourceCount > 0 ? ` Groups:${e.activeGroupSourceCount}` : ''}
                          </span>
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
                    data={offeringEnrollmentsQuery.data ?? []}
                    getRowKey={(e) => e.id}
                    emptyTitle="No enrollments yet"
                    emptyDescription="Map a group or enroll a student directly above."
                  />
                </CardContent>
              </Card>

              <div className="space-y-6">
                <Card>
                  <CardHeader>
                    <CardTitle>Cross-Offering Transfer (Same Course)</CardTitle>
                    <CardDescription>
                      Preserves dropped period history while transferring active sources cleanly.
                    </CardDescription>
                  </CardHeader>
                  <CardContent>
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        transferMutation.mutate();
                      }}
                      className="space-y-2"
                    >
                      <select
                        aria-label="Student to transfer"
                        required
                        value={transferStudentId}
                        onChange={(e) => setTransferStudentId(e.target.value)}
                        className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="">Select student...</option>
                        {(studentUsersQuery.data?.items ?? []).map((s) => (
                          <option key={s.id} value={s.id}>
                            {s.name} ({s.email})
                          </option>
                        ))}
                      </select>
                      <div className="grid gap-2 md:grid-cols-2">
                        <select
                          aria-label="Source offering"
                          required
                          value={transferFromId}
                          onChange={(e) => setTransferFromId(e.target.value)}
                          className="rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                        >
                          <option value="">From offering...</option>
                          {offerings.map((o) => (
                            <option key={o.id} value={o.id}>
                              {o.courseCode} — {o.title}
                            </option>
                          ))}
                        </select>
                        <select
                          aria-label="Destination offering"
                          required
                          value={transferToId}
                          onChange={(e) => setTransferToId(e.target.value)}
                          className="rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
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
                        placeholder="Reason (e.g. section schedule change)"
                        value={transferReason}
                        onChange={(e) => setTransferReason(e.target.value)}
                        className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                      <Button type="submit" size="sm" disabled={transferMutation.isPending}>
                        <ArrowRightLeft className="h-4 w-4" aria-hidden="true" />
                        Transfer Student
                      </Button>
                    </form>
                  </CardContent>
                </Card>

                <Card>
                  <CardHeader>
                    <CardTitle>Admin Attempt Score Adjustment</CardTitle>
                    <CardDescription>
                      Look up a student&apos;s submitted quiz attempt by registration number and record an audited manual override.
                    </CardDescription>
                  </CardHeader>
                  <CardContent>
                    <form
                      onSubmit={(e) => {
                        e.preventDefault();
                        adjustAttemptMutation.mutate();
                      }}
                      className="space-y-2"
                    >
                      <div className="flex gap-2">
                        <input
                          aria-label="Student registration number for score adjustment"
                          placeholder="Student registration number (e.g. 2502050107)"
                          value={adjustStudentRegNo}
                          onChange={(e) => {
                            setAdjustStudentRegNo(e.target.value);
                            setFoundAttempts([]);
                            setAttemptLookupSearched(false);
                            setAdjustAttemptId('');
                          }}
                          className="flex-1 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 font-mono text-sm"
                        />
                        <Button
                          type="button"
                          size="sm"
                          variant="outline"
                          disabled={!adjustStudentRegNo.trim() || lookupAttemptsMutation.isPending}
                          onClick={() => lookupAttemptsMutation.mutate()}
                        >
                          Find Attempts
                        </Button>
                      </div>

                      {attemptLookupSearched && foundAttempts.length === 0 ? (
                        <p className="text-xs text-charcoal-muted">
                          No submitted quiz attempts found for that registration number in this offering.
                        </p>
                      ) : null}

                      {foundAttempts.length === 1 ? (
                        <div className="rounded-control border border-sand-line bg-sand-soft px-2.5 py-2 text-xs text-charcoal">
                          Selected: <span className="font-semibold">{foundAttempts[0].assessmentTitle}</span> ·{' '}
                          {foundAttempts[0].chapterTitle} · {foundAttempts[0].scorePercent}% (
                          {foundAttempts[0].passed ? 'Passed' : 'Not passed'})
                          {foundAttempts[0].submittedAt
                            ? ` · ${new Date(foundAttempts[0].submittedAt).toLocaleString()}`
                            : ''}
                        </div>
                      ) : null}

                      {foundAttempts.length > 1 ? (
                        <select
                          aria-label="Select submitted quiz attempt"
                          required
                          value={adjustAttemptId}
                          onChange={(e) => setAdjustAttemptId(e.target.value)}
                          className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                        >
                          <option value="">Multiple attempts found — select exact attempt...</option>
                          {foundAttempts.map((att) => (
                            <option key={att.id} value={att.id}>
                              {att.assessmentTitle} · {att.chapterTitle} · {att.scorePercent}% (
                              {att.passed ? 'Passed' : 'Not passed'})
                              {att.submittedAt ? ` · ${new Date(att.submittedAt).toLocaleString()}` : ''}
                            </option>
                          ))}
                        </select>
                      ) : null}

                      <div className="flex items-center gap-3">
                        <input
                          aria-label="Adjusted score percentage"
                          type="number"
                          min={0}
                          max={100}
                          required
                          value={adjustScore}
                          onChange={(e) => setAdjustScore(Number(e.target.value))}
                          className="w-28 rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                        />
                        <label className="flex items-center gap-1.5 text-xs text-charcoal">
                          <input
                            type="checkbox"
                            checked={adjustPassed}
                            onChange={(e) => setAdjustPassed(e.target.checked)}
                          />
                          Passed
                        </label>
                      </div>
                      <input
                        aria-label="Adjustment justification"
                        required
                        placeholder="Mandatory audit justification"
                        value={adjustReason}
                        onChange={(e) => setAdjustReason(e.target.value)}
                        className="w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                      <Button
                        type="submit"
                        size="sm"
                        disabled={!adjustAttemptId || adjustAttemptMutation.isPending}
                      >
                        Record Adjustment
                      </Button>
                    </form>
                  </CardContent>
                </Card>
              </div>
            </div>
          ) : (
            <EmptyState
              icon={<Users className="h-5 w-5" aria-hidden="true" />}
              title="Select an offering first"
              description="Choose or create an offering in the first tab to manage groups and enrollments."
            />
          )}
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        title="Course Offerings, Groups & Enrollments"
        description="Bind published course versions to sections, manage cohorts with automatic enrollment synchronization, configure chapter deadlines, and oversee transfers."
      />
      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}
      <Tabs items={tabItems} ariaLabel="Offerings and groups management" defaultValue="offerings" />

      <ConfirmDialog
        open={Boolean(facultyToRemove)}
        title="Remove Faculty Assignment?"
        description="This faculty member will immediately lose operational control over this offering."
        confirmLabel="Remove Faculty"
        destructive
        isSubmitting={removeFacultyMutation.isPending}
        onCancel={() => setFacultyToRemove(null)}
        onConfirm={() => {
          if (facultyToRemove) removeFacultyMutation.mutate(facultyToRemove);
        }}
      />

      <ConfirmDialog
        open={Boolean(enrollmentToDrop)}
        title="Drop Student Enrollment?"
        description="Student enrollment becomes DROPPED while retaining all historical quiz attempts and coding submissions."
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
