import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowRightLeft, Plus, Trash2, UserPlus, Users } from 'lucide-react';
import { ApiClientError } from '../../api/client';
import { AlertBanner } from '../../components/AlertBanner';
import { ConfirmDialog } from '../../components/ConfirmDialog';
import { FacultySearchBar } from '../../components/faculty';
import { Button } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';
import type { EnrollmentResponse } from '../../types/api';

function getErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiClientError) return error.message;
  return error instanceof Error ? error.message : fallback;
}

export function FacultyStudentsPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const queryClient = useQueryClient();

  const [selectedOfferingId, setSelectedOfferingId] = useState(searchParams.get('offeringId') ?? '');
  const [search, setSearch] = useState('');
  const [statusFilter, setStatusFilter] = useState<'ALL' | 'ACTIVE' | 'DROPPED'>('ALL');
  const [page, setPage] = useState(0);
  const [mapGroupId, setMapGroupId] = useState('');
  const [directRegistrationNumber, setDirectRegistrationNumber] = useState('');
  const [enrollmentToDrop, setEnrollmentToDrop] = useState<EnrollmentResponse | null>(null);
  const [transferRegistrationNumber, setTransferRegistrationNumber] = useState('');
  const [transferTargetOfferingId, setTransferTargetOfferingId] = useState('');
  const [transferReason, setTransferReason] = useState('');
  const [feedback, setFeedback] = useState<{ variant: 'success' | 'error'; message: string } | null>(
    null,
  );

  useEffect(() => {
    document.title = 'Students & Groups | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const activeGroupsQuery = useQuery({
    queryKey: ['faculty', 'groups'],
    queryFn: () => facultyControlPlaneService.listActiveGroups(),
  });

  const offerings = offeringsQuery.data ?? [];
  const selectedOffering = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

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

  const mapGroupMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering || !mapGroupId) throw new Error('Select an offering and group.');
      return facultyControlPlaneService.mapGroupToOffering(selectedOffering.id, mapGroupId);
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Cohort group mapped to offering.' });
      setMapGroupId('');
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-groups'] });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-enrollments'] });
    },
    onError: (err) => setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to map group.') }),
  });

  const unmapGroupMutation = useMutation({
    mutationFn: async (groupId: string) => {
      if (!selectedOffering) throw new Error('Select an offering.');
      return facultyControlPlaneService.unmapGroupFromOffering(selectedOffering.id, groupId);
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Group unmapped from offering.' });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-groups'] });
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-enrollments'] });
    },
    onError: (err) => setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to unmap group.') }),
  });

  const enrollMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering || !directRegistrationNumber.trim()) {
        throw new Error('Enter a valid student registration number.');
      }
      return facultyControlPlaneService.enrollStudentDirect(selectedOffering.id, {
        registrationNumber: directRegistrationNumber.trim(),
      });
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Student enrolled directly.' });
      setDirectRegistrationNumber('');
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-enrollments'] });
    },
    onError: (err) => setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to enroll student.') }),
  });

  const dropMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering || !enrollmentToDrop) throw new Error('No enrollment selected.');
      return facultyControlPlaneService.dropEnrollment(
        selectedOffering.id,
        enrollmentToDrop.id,
        'Dropped by faculty roster review',
      );
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Student enrollment marked DROPPED.' });
      setEnrollmentToDrop(null);
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-enrollments'] });
    },
    onError: (err) => setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to drop enrollment.') }),
  });

  const transferMutation = useMutation({
    mutationFn: async () => {
      if (!selectedOffering || !transferRegistrationNumber.trim() || !transferTargetOfferingId) {
        throw new Error('Enter a student registration number and choose a target offering.');
      }
      return facultyControlPlaneService.transferStudent({
        registrationNumber: transferRegistrationNumber.trim(),
        fromOfferingId: selectedOffering.id,
        toOfferingId: transferTargetOfferingId,
        reason: transferReason.trim() || undefined,
      });
    },
    onSuccess: async () => {
      setFeedback({ variant: 'success', message: 'Student transferred to target offering.' });
      setTransferRegistrationNumber('');
      setTransferReason('');
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'offering-enrollments'] });
    },
    onError: (err) => setFeedback({ variant: 'error', message: getErrorMessage(err, 'Unable to transfer student.') }),
  });

  const filteredEnrollments = useMemo(() => {
    const q = search.trim().toLowerCase();
    return (enrollmentsQuery.data ?? []).filter((e) => {
      if (statusFilter !== 'ALL' && e.status !== statusFilter) return false;
      if (!q) return true;
      return (e.studentRegistrationNumber ?? '').toLowerCase().includes(q);
    });
  }, [enrollmentsQuery.data, search, statusFilter]);

  const pageSize = 10;
  const totalPages = Math.max(1, Math.ceil(filteredEnrollments.length / pageSize));
  const pagedEnrollments = useMemo(
    () => filteredEnrollments.slice(page * pageSize, (page + 1) * pageSize),
    [filteredEnrollments, page],
  );

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading students and groups..." rows={4} />;
  }

  if (offeringsQuery.isError) {
    return <ErrorState message={getErrorMessage(offeringsQuery.error, 'Unable to load offerings.')} />;
  }

  if (!selectedOffering) {
    return (
      <div className="space-y-6 animate-faculty-enter">
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">Students &amp; Groups</h1>
        <EmptyState
          icon={<Users className="h-6 w-6" aria-hidden="true" />}
          title="No offerings available"
          description="Create or receive an offering assignment before managing student enrollments."
        />
      </div>
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">
            Students &amp; Groups
          </h1>
          <p className="mt-1 text-sm text-charcoal-muted">
            Manage cohort group mappings and student enrollments for your offerings.
          </p>
        </div>
        <select
          aria-label="Select offering"
          value={selectedOffering.id}
          onChange={(e) => {
            const nextId = e.target.value;
            setSelectedOfferingId(nextId);
            setPage(0);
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
      </div>

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      <div className="grid gap-4 lg:grid-cols-3">
        {/* Map Cohort Group */}
        <Card className="rounded-2xl">
          <CardHeader>
            <CardTitle className="text-base">Map Cohort Group</CardTitle>
            <CardDescription>Auto-enroll active students from a cohort.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            <select
              aria-label="Select group to map"
              value={mapGroupId}
              onChange={(e) => setMapGroupId(e.target.value)}
              className="w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
            >
              <option value="">Choose student group...</option>
              {(activeGroupsQuery.data ?? []).map((g) => (
                <option key={g.id} value={g.id}>
                  {g.code} · {g.name}
                </option>
              ))}
            </select>
            <Button
              size="sm"
              variant="primary"
              disabled={!mapGroupId || mapGroupMutation.isPending}
              onClick={() => mapGroupMutation.mutate()}
            >
              <Plus className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Map Group</span>
            </Button>

            <div className="space-y-1.5 pt-2">
              <p className="text-xs font-semibold text-charcoal">Mapped Groups</p>
              {(offeringGroupsQuery.data ?? []).length === 0 ? (
                <p className="text-xs text-charcoal-muted">None mapped yet.</p>
              ) : (
                <ul className="space-y-1.5">
                  {(offeringGroupsQuery.data ?? []).map((g) => (
                    <li
                      key={g.id}
                      className="flex items-center justify-between gap-2 rounded-xl border border-sand-line bg-cream px-2.5 py-1.5 text-xs"
                    >
                      <span className="truncate font-medium">
                        {g.groupCode} · {g.groupName}
                      </span>
                      <button
                        type="button"
                        aria-label={`Unmap ${g.groupCode}`}
                        onClick={() => unmapGroupMutation.mutate(g.groupId)}
                        className="rounded-lg p-1 text-terracotta hover:bg-terracotta-tint"
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                    </li>
                  ))}
                </ul>
              )}
            </div>
          </CardContent>
        </Card>

        {/* Direct Student Enrollment */}
        <Card className="rounded-2xl">
          <CardHeader>
            <CardTitle className="text-base">Direct Student Enrollment</CardTitle>
            <CardDescription>Enroll an individual student by college registration number.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            <label htmlFor="direct-enroll-reg" className="block text-xs font-semibold text-charcoal">
              Student Registration Number
            </label>
            <input
              id="direct-enroll-reg"
              type="text"
              aria-label="Student Registration Number"
              value={directRegistrationNumber}
              onChange={(e) => setDirectRegistrationNumber(e.target.value)}
              placeholder="Enter student registration number (e.g. 2502050107)"
              className="w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 font-mono text-xs text-charcoal"
            />
            <Button
              size="sm"
              variant="primary"
              disabled={!directRegistrationNumber.trim() || enrollMutation.isPending}
              onClick={() => enrollMutation.mutate()}
            >
              <UserPlus className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Enroll Student</span>
            </Button>
          </CardContent>
        </Card>

        {/* Section Transfer */}
        <Card className="rounded-2xl">
          <CardHeader>
            <CardTitle className="text-base">Transfer Between Offerings</CardTitle>
            <CardDescription>Move an enrolled student to another section.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-2.5">
            <label htmlFor="transfer-reg" className="block text-xs font-semibold text-charcoal">
              Student Registration Number
            </label>
            <input
              id="transfer-reg"
              type="text"
              aria-label="Transfer Student Registration Number"
              value={transferRegistrationNumber}
              onChange={(e) => setTransferRegistrationNumber(e.target.value)}
              placeholder="Enter student registration number"
              className="w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 font-mono text-xs text-charcoal"
            />
            <select
              aria-label="Target offering"
              value={transferTargetOfferingId}
              onChange={(e) => setTransferTargetOfferingId(e.target.value)}
              className="w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
            >
              <option value="">Target offering...</option>
              {offerings
                .filter((o) => o.id !== selectedOffering.id)
                .map((o) => (
                  <option key={o.id} value={o.id}>
                    {o.courseCode} · {o.title}
                  </option>
                ))}
            </select>
            <input
              type="text"
              aria-label="Transfer reason"
              value={transferReason}
              onChange={(e) => setTransferReason(e.target.value)}
              placeholder="Reason (optional)"
              className="w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
            />
            <Button
              size="sm"
              variant="outline"
              disabled={transferMutation.isPending}
              onClick={() => transferMutation.mutate()}
            >
              <ArrowRightLeft className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Transfer Student</span>
            </Button>
          </CardContent>
        </Card>
      </div>

      {/* Paginated Roster */}
      <Card className="rounded-2xl">
        <CardHeader>
          <div>
            <CardTitle>Enrolled Students Roster</CardTitle>
            <CardDescription>
              Students enrolled in {selectedOffering.title} by college registration number.
            </CardDescription>
          </div>
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <FacultySearchBar
              value={search}
              onChange={(v) => {
                setSearch(v);
                setPage(0);
              }}
              placeholder="Filter by registration number..."
              ariaLabel="Filter enrolled students"
              className="flex-1"
            />
            <select
              aria-label="Filter by enrollment status"
              value={statusFilter}
              onChange={(e) => {
                setStatusFilter(e.target.value as 'ALL' | 'ACTIVE' | 'DROPPED');
                setPage(0);
              }}
              className="rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs font-semibold text-charcoal"
            >
              <option value="ALL">All statuses</option>
              <option value="ACTIVE">Active only</option>
              <option value="DROPPED">Dropped only</option>
            </select>
          </div>

          <DataTable
            caption="Enrolled students roster"
            columns={[
              {
                id: 'registrationNumber',
                header: 'Registration Number',
                cell: (row) => (
                  <span className="font-mono text-xs">
                    {row.studentRegistrationNumber || 'Pending Assignment'}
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
                id: 'source',
                header: 'Enrollment Source',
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
                header: 'Enrolled Date',
                cell: (row) => (
                  <span className="text-xs text-charcoal-muted">
                    {new Date(row.enrolledAt).toLocaleDateString()}
                  </span>
                ),
              },
              {
                id: 'action',
                header: 'Actions',
                cell: (row) =>
                  row.status === 'ACTIVE' ? (
                    <Button
                      size="sm"
                      variant="outline"
                      onClick={() => setEnrollmentToDrop(row)}
                    >
                      Drop
                    </Button>
                  ) : (
                    <span className="text-xs text-charcoal-subtle">—</span>
                  ),
              },
            ]}
            data={pagedEnrollments}
            getRowKey={(row) => row.id}
            emptyTitle="No enrollments found"
            emptyDescription="Map a cohort group or enroll a student by registration number above."
          />

          {totalPages > 1 ? (
            <div className="flex items-center justify-between text-xs text-charcoal-muted">
              <span>
                Page {page + 1} of {totalPages} ({filteredEnrollments.length} enrollments)
              </span>
              <div className="flex gap-2">
                <Button
                  size="sm"
                  variant="outline"
                  disabled={page === 0}
                  onClick={() => setPage((p) => Math.max(0, p - 1))}
                >
                  Previous
                </Button>
                <Button
                  size="sm"
                  variant="outline"
                  disabled={page + 1 >= totalPages}
                  onClick={() => setPage((p) => Math.min(totalPages - 1, p + 1))}
                >
                  Next
                </Button>
              </div>
            </div>
          ) : null}
        </CardContent>
      </Card>

      <ConfirmDialog
        open={Boolean(enrollmentToDrop)}
        title="Drop Student Enrollment?"
        description="The student will be marked DROPPED while retaining historical submissions."
        confirmLabel="Drop Enrollment"
        destructive
        isSubmitting={dropMutation.isPending}
        onCancel={() => setEnrollmentToDrop(null)}
        onConfirm={() => dropMutation.mutate()}
      />
    </div>
  );
}
