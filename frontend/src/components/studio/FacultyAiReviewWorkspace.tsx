import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useMutation, useQueries, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Check,
  Edit3,
  FileCode2,
  RefreshCw,
  RotateCcw,
  ShieldAlert,
  ShieldCheck,
  X,
} from 'lucide-react';
import { ApiClientError } from '../../api/client';
import { AlertBanner } from '../AlertBanner';
import { ConfirmDialog } from '../ConfirmDialog';
import { Button } from '../ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { EmptyState } from '../ui/EmptyState';
import { ErrorState, LoadingState } from '../ui/LoadingState';
import { StatusPill } from '../ui/StatusPill';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';
import type {
  AiProposalResponse,
  CourseSummaryResponse,
  CourseVersionResponse,
  FacultyAiJobSummaryResponse,
  FacultyAiReviewDecision,
} from '../../types/api';
import { AiJobMetadataCard } from './AiJobMetadataCard';
import { AiProposalPreview } from './AiProposalPreview';
import { AiProposalReviewHistoryList } from './AiProposalReviewHistoryList';
import {
  ADMIN_FINAL_PROPOSAL_STATUSES,
  countProposalProgress,
  doesPermissionCoverVersion,
  formatProposalTypeLabel,
  formatSourceTypeLabel,
  getGenerationStatusTone,
  getReviewStatusMeta,
  isActiveEditPermission,
  tryParseJsonObject,
} from './aiReviewHelpers';

interface PermittedDraftTarget {
  course: CourseSummaryResponse;
  version: CourseVersionResponse;
}

interface PendingConfirmation {
  proposal: AiProposalResponse;
  decision: FacultyAiReviewDecision;
  editedPayloadJson?: string;
  reviewNotes?: string;
}

function formatSafeErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof ApiClientError) {
    if (err.status === 403 || err.status === 404) {
      return 'Access is denied or this AI review resource is unavailable under your active DRAFT edit permissions.';
    }
    return err.message;
  }
  return fallback;
}

export function FacultyAiReviewWorkspace() {
  const queryClient = useQueryClient();

  const jsonEditorId = useId();
  const jsonErrorId = useId();
  const reviewNotesId = useId();
  const regenReasonId = useId();
  const regenReasonErrorId = useId();
  const regenTargetId = useId();

  const jsonEditorRef = useRef<HTMLTextAreaElement | null>(null);
  const regenReasonRef = useRef<HTMLTextAreaElement | null>(null);

  const [selectedJobId, setSelectedJobId] = useState<string>('');
  const [selectedProposalId, setSelectedProposalId] = useState<string>('');
  const [editedJsonByProposal, setEditedJsonByProposal] = useState<Record<string, string>>({});
  const [reviewNotesByProposal, setReviewNotesByProposal] = useState<Record<string, string>>({});
  const [jsonErrorByProposal, setJsonErrorByProposal] = useState<Record<string, string>>({});
  const [pendingConfirm, setPendingConfirm] = useState<PendingConfirmation | null>(null);

  const [workspaceFeedback, setWorkspaceFeedback] = useState<{
    variant: 'error' | 'success' | 'info';
    title?: string;
    message: string;
  } | null>(null);

  // Regeneration request state
  const [regenReason, setRegenReason] = useState('');
  const [regenTargetProposalId, setRegenTargetProposalId] = useState('');
  const [regenReasonError, setRegenReasonError] = useState<string | null>(null);
  const [regenTouched, setRegenTouched] = useState(false);

  const permissionsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const coursesQuery = useQuery({
    queryKey: ['faculty', 'courses'],
    queryFn: () => facultyControlPlaneService.listVisibleCourses(),
  });

  const activePermissions = useMemo(
    () => (permissionsQuery.data ?? []).filter((perm) => isActiveEditPermission(perm)),
    [permissionsQuery.data],
  );

  const activeCourseIds = useMemo(
    () => Array.from(new Set(activePermissions.map((p) => p.courseId))),
    [activePermissions],
  );

  const coursesById = useMemo(() => {
    const map = new Map<string, CourseSummaryResponse>();
    for (const course of coursesQuery.data ?? []) {
      map.set(course.id, course);
    }
    return map;
  }, [coursesQuery.data]);

  const versionQueries = useQueries({
    queries: activeCourseIds.map((courseId) => ({
      queryKey: ['faculty', 'course-versions', courseId],
      enabled: activePermissions.length > 0,
      queryFn: () => facultyControlPlaneService.listVisibleVersions(courseId),
    })),
  });

  const permittedDraftTargets: PermittedDraftTarget[] = useMemo(() => {
    const targets: PermittedDraftTarget[] = [];
    activeCourseIds.forEach((courseId, index) => {
      const course = coursesById.get(courseId);
      const versions = versionQueries[index]?.data ?? [];
      if (!course) return;
      for (const version of versions) {
        if (
          version.status === 'DRAFT' &&
          activePermissions.some((perm) => doesPermissionCoverVersion(perm, courseId, version.id))
        ) {
          targets.push({ course, version });
        }
      }
    });
    return targets;
  }, [activeCourseIds, activePermissions, coursesById, versionQueries]);

  const aiJobsQueries = useQueries({
    queries: permittedDraftTargets.map((target) => ({
      queryKey: ['faculty', 'ai-jobs', target.version.id],
      queryFn: () => facultyControlPlaneService.listAiJobsByVersion(target.version.id),
    })),
  });

  const targetByVersionId = useMemo(() => {
    const map = new Map<string, PermittedDraftTarget>();
    for (const target of permittedDraftTargets) {
      map.set(target.version.id, target);
    }
    return map;
  }, [permittedDraftTargets]);

  const allJobSummaries: FacultyAiJobSummaryResponse[] = useMemo(() => {
    const combined: FacultyAiJobSummaryResponse[] = [];
    for (const q of aiJobsQueries) {
      if (q.data) {
        combined.push(...q.data);
      }
    }
    return combined.sort(
      (a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime(),
    );
  }, [aiJobsQueries]);

  const activeSummaryJob = useMemo(
    () => allJobSummaries.find((j) => j.id === selectedJobId) ?? allJobSummaries[0] ?? null,
    [allJobSummaries, selectedJobId],
  );

  const selectedJobDetailQuery = useQuery({
    queryKey: ['faculty', 'ai-job', activeSummaryJob?.id],
    enabled: Boolean(activeSummaryJob?.id),
    queryFn: () => facultyControlPlaneService.getAiJob(activeSummaryJob!.id),
  });

  const activeProposals =
    selectedJobDetailQuery.data?.proposals ?? activeSummaryJob?.proposals ?? [];

  const activeProposal = useMemo(
    () =>
      activeProposals.find((p) => p.id === selectedProposalId) ??
      activeProposals[0] ??
      null,
    [activeProposals, selectedProposalId],
  );

  const activeHistoryQuery = useQuery({
    queryKey: ['faculty', 'ai-proposal-history', activeProposal?.id],
    enabled: Boolean(activeProposal?.id),
    queryFn: () => facultyControlPlaneService.listAiProposalHistory(activeProposal!.id),
  });

  useEffect(() => {
    if (activeSummaryJob && activeSummaryJob.id !== selectedJobId) {
      setSelectedJobId(activeSummaryJob.id);
    }
  }, [activeSummaryJob, selectedJobId]);

  useEffect(() => {
    if (activeProposal && activeProposal.id !== selectedProposalId) {
      setSelectedProposalId(activeProposal.id);
    }
  }, [activeProposal, selectedProposalId]);

  const refreshAllJobs = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ['faculty', 'edit-permissions'] }),
      ...permittedDraftTargets.map((t) =>
        queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-jobs', t.version.id] }),
      ),
      activeSummaryJob
        ? queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-job', activeSummaryJob.id] })
        : Promise.resolve(),
      activeProposal
        ? queryClient.invalidateQueries({
            queryKey: ['faculty', 'ai-proposal-history', activeProposal.id],
          })
        : Promise.resolve(),
    ]);
  };

  const reviewMutation = useMutation({
    mutationFn: (payload: PendingConfirmation) =>
      facultyControlPlaneService.reviewAiProposal(payload.proposal.id, {
        decision: payload.decision,
        editedPayloadJson: payload.editedPayloadJson,
        reviewNotes: payload.reviewNotes || undefined,
        expectedUpdatedAt: payload.proposal.updatedAt,
      }),
    onSuccess: async (updated) => {
      setPendingConfirm(null);
      setEditedJsonByProposal((prev) => {
        const next = { ...prev };
        delete next[updated.id];
        return next;
      });
      setJsonErrorByProposal((prev) => {
        const next = { ...prev };
        delete next[updated.id];
        return next;
      });
      setReviewNotesByProposal((prev) => {
        const next = { ...prev };
        delete next[updated.id];
        return next;
      });
      setWorkspaceFeedback({
        variant: 'success',
        title: `Proposal ${updated.reviewStatus}`,
        message:
          'Faculty staging decision saved. An Admin must perform final review and publish the course version.',
      });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-jobs'] }),
        queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-job', updated.jobId] }),
        queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-proposal-history', updated.id] }),
      ]);
    },
    onError: async (err, variables) => {
      setPendingConfirm(null);
      if (err instanceof ApiClientError && err.status === 409) {
        // Never overwrite newer server changes: drop stale draft & refresh latest proposal + history
        setEditedJsonByProposal((prev) => {
          const next = { ...prev };
          delete next[variables.proposal.id];
          return next;
        });
        setWorkspaceFeedback({
          variant: 'info',
          title: 'Proposal Changed Since You Opened It (HTTP 409)',
          message:
            'Another reviewer or Admin modified this proposal. We refreshed the latest proposal state and review history—please inspect the current version before submitting again.',
        });
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ['faculty', 'ai-jobs'] }),
          queryClient.invalidateQueries({
            queryKey: ['faculty', 'ai-job', variables.proposal.jobId],
          }),
          queryClient.invalidateQueries({
            queryKey: ['faculty', 'ai-proposal-history', variables.proposal.id],
          }),
        ]);
        return;
      }

      setWorkspaceFeedback({
        variant: 'error',
        title: 'Unable to submit Faculty review',
        message: formatSafeErrorMessage(err, 'Unable to save proposal review decision.'),
      });
    },
  });

  const regenerationMutation = useMutation({
    mutationFn: () =>
      facultyControlPlaneService.requestAiRegeneration(activeSummaryJob!.id, {
        reason: regenReason.trim(),
        targetProposalId: regenTargetProposalId || undefined,
      }),
    onSuccess: (res) => {
      setRegenReason('');
      setRegenTargetProposalId('');
      setRegenReasonError(null);
      setRegenTouched(false);
      setWorkspaceFeedback({
        variant: 'success',
        title: 'Regeneration Request Sent to Admin',
        message: `Logged request for Admin evaluation ("${res.reason}"). Faculty cannot trigger Gemini generation directly.`,
      });
    },
    onError: (err) => {
      setWorkspaceFeedback({
        variant: 'error',
        title: 'Unable to submit regeneration request',
        message: formatSafeErrorMessage(err, 'Unable to submit regeneration request to Admin.'),
      });
    },
  });

  const isLoadingBase =
    permissionsQuery.isLoading ||
    coursesQuery.isLoading ||
    versionQueries.some((q) => q.isLoading);

  const hasBaseError = permissionsQuery.isError || coursesQuery.isError;
  const jobsLoading = aiJobsQueries.some((q) => q.isLoading);
  const failedJobQuery = aiJobsQueries.find((q) => q.isError);

  if (isLoadingBase) {
    return <LoadingState label="Checking DRAFT edit permissions and AI generation jobs..." rows={3} />;
  }

  if (hasBaseError) {
    return (
      <ErrorState
        message={formatSafeErrorMessage(
          permissionsQuery.error ?? coursesQuery.error,
          'Unable to load Faculty AI review permissions.',
        )}
        action={
          <Button size="sm" variant="outline" onClick={() => void refreshAllJobs()}>
            Retry
          </Button>
        }
      />
    );
  }

  if (activePermissions.length === 0) {
    return (
      <EmptyState
        icon={<ShieldAlert className="h-5 w-5" aria-hidden="true" />}
        title="No active DRAFT course-edit permissions"
        description="You do not have an active, unexpired DRAFT edit permission. Ordinary published-course offering assignments do not grant DRAFT AI proposal review access—an Admin must grant scoped course or version edit access first."
      />
    );
  }

  if (permittedDraftTargets.length === 0) {
    return (
      <EmptyState
        icon={<ShieldCheck className="h-5 w-5" aria-hidden="true" />}
        title="No DRAFT course versions available for review"
        description="Your active course edit permissions do not currently cover any version in DRAFT status. Published or archived versions cannot be modified here."
      />
    );
  }

  const activeTarget = activeSummaryJob
    ? targetByVersionId.get(activeSummaryJob.targetCourseVersionId)
    : undefined;

  const currentProposalJson = activeProposal
    ? editedJsonByProposal[activeProposal.id] ??
      activeProposal.editedPayloadJson ??
      activeProposal.proposedPayloadJson
    : '';
  const currentProposalJsonError = activeProposal
    ? jsonErrorByProposal[activeProposal.id] ?? null
    : null;
  const currentReviewNotes = activeProposal
    ? reviewNotesByProposal[activeProposal.id] ?? ''
    : '';
  const isAdminFinalized = Boolean(
    activeProposal && ADMIN_FINAL_PROPOSAL_STATUSES.has(activeProposal.reviewStatus),
  );
  const previewJsonForActive = activeProposal
    ? (() => {
        const draftCheck = tryParseJsonObject(currentProposalJson);
        if (draftCheck.ok) return currentProposalJson;
        return activeProposal.editedPayloadJson ?? activeProposal.proposedPayloadJson;
      })()
    : '';

  const openConfirmDecision = (decision: FacultyAiReviewDecision) => {
    if (!activeProposal || reviewMutation.isPending || isAdminFinalized) {
      return;
    }

    if (decision === 'FACULTY_EDITED') {
      const check = tryParseJsonObject(currentProposalJson);
      if (!check.ok) {
        setJsonErrorByProposal((prev) => ({
          ...prev,
          [activeProposal.id]: `Invalid JSON syntax: ${check.error}`,
        }));
        jsonEditorRef.current?.focus();
        return;
      }
      setJsonErrorByProposal((prev) => {
        const next = { ...prev };
        delete next[activeProposal.id];
        return next;
      });
    }

    setPendingConfirm({
      proposal: activeProposal,
      decision,
      editedPayloadJson: decision === 'FACULTY_EDITED' ? currentProposalJson.trim() : undefined,
      reviewNotes: currentReviewNotes.trim() || undefined,
    });
  };

  const handleRegenerationSubmit = (e: React.FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (!activeSummaryJob || regenerationMutation.isPending) return;
    setRegenTouched(true);
    const trimmed = regenReason.trim();
    if (!trimmed) {
      setRegenReasonError('Please provide a reason explaining what Admin should regenerate.');
      regenReasonRef.current?.focus();
      return;
    }
    setRegenReasonError(null);
    regenerationMutation.mutate();
  };

  return (
    <div className="space-y-6">
      {workspaceFeedback ? (
        <AlertBanner
          variant={workspaceFeedback.variant}
          title={workspaceFeedback.title}
          message={workspaceFeedback.message}
        />
      ) : null}

      <div className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-sand-line bg-sand p-4">
        <div>
          <p className="font-mono text-[11px] font-bold uppercase tracking-wide text-lavender-deep">
            Two-Stage Option A Governance
          </p>
          <h2 className="font-display text-lg font-bold text-charcoal">
            Permitted DRAFT AI Generation Jobs ({allJobSummaries.length})
          </h2>
          <p className="text-xs text-charcoal-muted">
            Stage feedback on AI proposals here. Only an Admin can apply accepted proposals to curriculum tables or publish a course version.
          </p>
        </div>
        <Button
          size="sm"
          variant="outline"
          disabled={jobsLoading}
          onClick={() => void refreshAllJobs()}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh Jobs
        </Button>
      </div>

      {jobsLoading && allJobSummaries.length === 0 ? (
        <LoadingState label="Loading AI generation jobs..." rows={3} />
      ) : failedJobQuery && allJobSummaries.length === 0 ? (
        <ErrorState
          message={formatSafeErrorMessage(
            failedJobQuery.error,
            'Unable to load permitted AI generation jobs.',
          )}
          action={
            <Button size="sm" variant="outline" onClick={() => void refreshAllJobs()}>
              Retry
            </Button>
          }
        />
      ) : allJobSummaries.length === 0 ? (
        <EmptyState
          icon={<FileCode2 className="h-5 w-5" aria-hidden="true" />}
          title="No AI generation jobs yet"
          description="Admins have not generated AI syllabus proposals for your permitted DRAFT course versions yet."
        />
      ) : (
        <div className="grid gap-6 lg:grid-cols-12">
          {/* Job List (left column, never exposes raw sourceText) */}
          <section aria-label="AI generation job list" className="space-y-3 lg:col-span-4">
            <h3 className="font-mono text-xs font-bold uppercase tracking-wide text-charcoal-muted">
              Select Job to Inspect
            </h3>
            <div className="space-y-2.5">
              {allJobSummaries.map((job) => {
                const target = targetByVersionId.get(job.targetCourseVersionId);
                const stats = countProposalProgress(job.proposals);
                const isSelected = activeSummaryJob?.id === job.id;

                return (
                  <button
                    key={job.id}
                    type="button"
                    aria-pressed={isSelected}
                    onClick={() => {
                      setSelectedJobId(job.id);
                      setSelectedProposalId(job.proposals[0]?.id ?? '');
                      setWorkspaceFeedback(null);
                    }}
                    className={`w-full rounded-card border p-3.5 text-left transition-colors ${
                      isSelected
                        ? 'border-charcoal bg-sand shadow-sm'
                        : 'border-sand-line bg-cream hover:bg-sand-soft'
                    }`}
                  >
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <p className="font-mono text-[11px] font-bold text-lavender-deep">
                        {target ? `${target.course.code} · v${target.version.versionNumber}` : 'DRAFT Version'}
                      </p>
                      <StatusPill
                        label={job.status}
                        tone={getGenerationStatusTone(job.status)}
                        withDot
                      />
                    </div>
                    <p className="mt-1 font-display text-sm font-bold text-charcoal">
                      {job.sourceTitle || job.sanitizedFilename || formatSourceTypeLabel(job.sourceType)}
                    </p>
                    <dl className="mt-2 space-y-1 text-[11px] text-charcoal-muted">
                      <div className="flex justify-between gap-2">
                        <dt>Format</dt>
                        <dd className="font-mono font-semibold text-charcoal">{job.sourceType}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt>Filename</dt>
                        <dd className="truncate font-mono text-charcoal">
                          {job.sanitizedFilename || 'None (text)'}
                        </dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt>Provider</dt>
                        <dd className="font-mono text-charcoal">{job.providerName}</dd>
                      </div>
                      <div className="flex justify-between gap-2">
                        <dt>Created</dt>
                        <dd className="font-mono">{new Date(job.createdAt).toLocaleDateString()}</dd>
                      </div>
                    </dl>
                    <div className="mt-2.5 flex flex-wrap gap-1.5 border-t border-sand-line pt-2 font-mono text-[11px]">
                      <StatusPill label={`Total: ${job.proposalCount}`} tone="neutral" />
                      <StatusPill label={`Pending: ${stats.facultyPending}`} tone="mustard" />
                      <StatusPill label={`Reviewed: ${stats.facultyCompleted}`} tone="lavender" />
                    </div>
                  </button>
                );
              })}
            </div>
          </section>

          {/* Detail Workspace (right 8 columns) */}
          <section aria-label="Selected AI job workspace" className="space-y-6 lg:col-span-8">
            {activeSummaryJob ? (
              <>
                {selectedJobDetailQuery.isError ? (
                  <ErrorState
                    message={formatSafeErrorMessage(
                      selectedJobDetailQuery.error,
                      'Unable to inspect selected AI generation job.',
                    )}
                    action={
                      <Button
                        size="sm"
                        variant="outline"
                        onClick={() => void selectedJobDetailQuery.refetch()}
                      >
                        Retry
                      </Button>
                    }
                  />
                ) : (
                  <AiJobMetadataCard
                    courseLabel={
                      activeTarget
                        ? `${activeTarget.course.code} — ${activeTarget.course.title}`
                        : undefined
                    }
                    versionLabel={
                      activeTarget
                        ? `v${activeTarget.version.versionNumber} (${activeTarget.version.status})`
                        : undefined
                    }
                    sourceType={selectedJobDetailQuery.data?.sourceType ?? activeSummaryJob.sourceType}
                    sanitizedFilename={
                      selectedJobDetailQuery.data?.sanitizedFilename ??
                      activeSummaryJob.sanitizedFilename
                    }
                    sourceTitle={
                      selectedJobDetailQuery.data?.sourceTitle ?? activeSummaryJob.sourceTitle
                    }
                    sourceFileSha256={
                      selectedJobDetailQuery.data?.sourceFileSha256 ??
                      activeSummaryJob.sourceFileSha256
                    }
                    providerName={
                      selectedJobDetailQuery.data?.providerName ?? activeSummaryJob.providerName
                    }
                    status={selectedJobDetailQuery.data?.status ?? activeSummaryJob.status}
                    createdAt={
                      selectedJobDetailQuery.data?.createdAt ?? activeSummaryJob.createdAt
                    }
                    proposals={activeProposals}
                  />
                )}

                {/* Request Admin Regeneration (R1: request-only, zero Gemini trigger) */}
                <Card>
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">Request Admin Regeneration</CardTitle>
                      <CardDescription>
                        Requests are sent to an Admin. Faculty cannot trigger Gemini generation directly—an Admin decides whether to regenerate this job or item.
                      </CardDescription>
                    </div>
                    <StatusPill label="ADMIN DECISION REQUIRED" tone="mustard" />
                  </CardHeader>
                  <CardContent>
                    <form onSubmit={handleRegenerationSubmit} noValidate className="space-y-3">
                      <div className="grid gap-3 md:grid-cols-3">
                        <div className="md:col-span-2">
                          <label
                            htmlFor={regenReasonId}
                            className="block text-xs font-semibold text-charcoal"
                          >
                            Reason for Regeneration <span aria-hidden="true">*</span>
                          </label>
                          <textarea
                            ref={regenReasonRef}
                            id={regenReasonId}
                            name="reason"
                            rows={2}
                            required
                            maxLength={500}
                            disabled={regenerationMutation.isPending}
                            placeholder="Explain what should be improved (e.g. include harder edge-case tests for AVL rotations)."
                            aria-invalid={regenReasonError ? true : undefined}
                            aria-describedby={regenReasonError ? regenReasonErrorId : undefined}
                            value={regenReason}
                            onBlur={() => {
                              setRegenTouched(true);
                              if (!regenReason.trim()) {
                                setRegenReasonError(
                                  'Please provide a reason explaining what Admin should regenerate.',
                                );
                              }
                            }}
                            onChange={(e) => {
                              setRegenReason(e.target.value);
                              if (regenReasonError && e.target.value.trim()) {
                                setRegenReasonError(null);
                              }
                            }}
                            className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                          />
                          {regenReasonError && regenTouched ? (
                            <p
                              id={regenReasonErrorId}
                              role="alert"
                              className="mt-1 text-xs font-medium text-terracotta"
                            >
                              {regenReasonError}
                            </p>
                          ) : null}
                        </div>

                        <div>
                          <label
                            htmlFor={regenTargetId}
                            className="block text-xs font-semibold text-charcoal"
                          >
                            Target Scope (Optional)
                          </label>
                          <select
                            id={regenTargetId}
                            name="targetProposalId"
                            disabled={regenerationMutation.isPending}
                            value={regenTargetProposalId}
                            onChange={(e) => setRegenTargetProposalId(e.target.value)}
                            className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-2 text-xs text-charcoal"
                          >
                            <option value="">Entire AI generation job</option>
                            {activeProposals.map((p) => (
                              <option key={p.id} value={p.id}>
                                #{p.proposalOrder} · {p.proposalType}
                              </option>
                            ))}
                          </select>
                        </div>
                      </div>

                      <Button
                        type="submit"
                        size="sm"
                        variant="secondary"
                        disabled={regenerationMutation.isPending}
                      >
                        <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                        {regenerationMutation.isPending
                          ? 'Sending Request...'
                          : 'Send Regeneration Request to Admin'}
                      </Button>
                    </form>
                  </CardContent>
                </Card>

                {/* Proposal Queue & Active Proposal Review Panel */}
                <Card>
                  <CardHeader>
                    <div>
                      <CardTitle className="text-base">
                        Proposal Queue ({activeProposals.length})
                      </CardTitle>
                      <CardDescription>
                        Select any generated item to inspect the formatted preview, edit structured JSON if authorized, review history, and record a Faculty stage decision.
                      </CardDescription>
                    </div>
                  </CardHeader>
                  <CardContent className="space-y-5">
                    {activeProposals.length === 0 ? (
                      <EmptyState
                        title="No proposals in this AI job"
                        description="This generation job has no proposal records."
                      />
                    ) : (
                      <>
                        <div
                          className="flex flex-wrap gap-2"
                          role="group"
                          aria-label="Job proposals"
                        >
                          {activeProposals.map((p) => {
                            const statusMeta = getReviewStatusMeta(p.reviewStatus);
                            const selected = activeProposal?.id === p.id;
                            return (
                              <button
                                key={p.id}
                                type="button"
                                aria-pressed={selected}
                                onClick={() => setSelectedProposalId(p.id)}
                                className={`inline-flex items-center gap-2 rounded-control border px-3 py-1.5 text-xs transition-colors ${
                                  selected
                                    ? 'border-charcoal bg-charcoal text-cream'
                                    : 'border-sand-strong bg-cream text-charcoal hover:bg-sand'
                                }`}
                              >
                                <span className="font-mono font-bold">
                                  #{p.proposalOrder} {formatProposalTypeLabel(p.proposalType)}
                                </span>
                                <StatusPill label={statusMeta.label} tone={statusMeta.tone} />
                              </button>
                            );
                          })}
                        </div>

                        {activeProposal ? (
                          <div className="space-y-5 border-t border-sand-line pt-4">
                            <div className="flex flex-wrap items-center justify-between gap-2">
                              <div>
                                <p className="font-mono text-xs font-bold uppercase text-charcoal-muted">
                                  Proposal #{activeProposal.proposalOrder} · {activeProposal.proposalType}
                                </p>
                                <p className="font-mono text-[11px] text-charcoal-subtle">
                                  Last updated {new Date(activeProposal.updatedAt).toLocaleString()}
                                </p>
                              </div>
                              <StatusPill
                                label={getReviewStatusMeta(activeProposal.reviewStatus).label}
                                tone={getReviewStatusMeta(activeProposal.reviewStatus).tone}
                                withDot
                              />
                            </div>

                            {isAdminFinalized ? (
                              <AlertBanner
                                variant="info"
                                title="Finalized by Admin"
                                message={`This proposal has already been finalized with status ${activeProposal.reviewStatus}. Faculty staging changes are locked.`}
                              />
                            ) : (
                              <AlertBanner
                                variant="info"
                                title="Two-Stage Faculty Review"
                                message="Accepting, editing, or rejecting here records a Faculty staging decision only. An Admin reviews your feedback and performs final acceptance or rejection before publishing."
                              />
                            )}

                            <AiProposalPreview
                              proposalType={activeProposal.proposalType}
                              payloadJson={previewJsonForActive}
                              sourceTrace={activeProposal.sourceTrace}
                            />

                            {/* Structured JSON Editor + Review Notes + Action Controls */}
                            <div className="space-y-3 rounded-card border border-sand-line bg-cream p-4">
                              <div>
                                <label
                                  htmlFor={jsonEditorId}
                                  className="block text-xs font-semibold text-charcoal"
                                >
                                  Structured Proposal JSON (Validated Locally &amp; on Server)
                                </label>
                                <textarea
                                  ref={jsonEditorRef}
                                  id={jsonEditorId}
                                  rows={7}
                                  disabled={isAdminFinalized || reviewMutation.isPending}
                                  spellCheck={false}
                                  aria-invalid={currentProposalJsonError ? true : undefined}
                                  aria-describedby={
                                    currentProposalJsonError ? jsonErrorId : undefined
                                  }
                                  value={currentProposalJson}
                                  onBlur={() => {
                                    if (!activeProposal) return;
                                    const current =
                                      editedJsonByProposal[activeProposal.id];
                                    if (current === undefined) return;
                                    const check = tryParseJsonObject(current);
                                    if (!check.ok) {
                                      setJsonErrorByProposal((prev) => ({
                                        ...prev,
                                        [activeProposal.id]: `Invalid JSON syntax: ${check.error}`,
                                      }));
                                    }
                                  }}
                                  onChange={(e) => {
                                    const value = e.target.value;
                                    const pid = activeProposal.id;
                                    setEditedJsonByProposal((prev) => ({ ...prev, [pid]: value }));
                                    if (jsonErrorByProposal[pid] && tryParseJsonObject(value).ok) {
                                      setJsonErrorByProposal((prev) => {
                                        const next = { ...prev };
                                        delete next[pid];
                                        return next;
                                      });
                                    }
                                  }}
                                  className="mt-1 w-full rounded-control border border-sand-strong bg-sand-soft p-3 font-mono text-xs text-charcoal"
                                />
                                {currentProposalJsonError ? (
                                  <p
                                    id={jsonErrorId}
                                    role="alert"
                                    className="mt-1 text-xs font-medium text-terracotta"
                                  >
                                    {currentProposalJsonError}
                                  </p>
                                ) : null}
                              </div>

                              <div>
                                <label
                                  htmlFor={reviewNotesId}
                                  className="block text-xs font-semibold text-charcoal"
                                >
                                  Faculty Review Notes (Optional — Visible to Admin)
                                </label>
                                <textarea
                                  id={reviewNotesId}
                                  rows={2}
                                  maxLength={500}
                                  disabled={isAdminFinalized || reviewMutation.isPending}
                                  placeholder="Optional pedagogical rationale, requested clarification, or rejection context for Admin..."
                                  value={currentReviewNotes}
                                  onChange={(e) =>
                                    setReviewNotesByProposal((prev) => ({
                                      ...prev,
                                      [activeProposal.id]: e.target.value,
                                    }))
                                  }
                                  className="mt-1 w-full rounded-control border border-sand-strong bg-sand-soft px-3 py-2 text-xs text-charcoal"
                                />
                              </div>

                              <div className="flex flex-wrap items-center gap-2 pt-1">
                                <Button
                                  size="sm"
                                  variant="success"
                                  disabled={isAdminFinalized || reviewMutation.isPending}
                                  onClick={() => openConfirmDecision('FACULTY_ACCEPTED')}
                                >
                                  <Check className="h-3.5 w-3.5" aria-hidden="true" />
                                  Accept (Faculty Stage)
                                </Button>

                                <Button
                                  size="sm"
                                  variant="lavender"
                                  disabled={isAdminFinalized || reviewMutation.isPending}
                                  onClick={() => openConfirmDecision('FACULTY_EDITED')}
                                >
                                  <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />
                                  Save Edit (Faculty Stage)
                                </Button>

                                <Button
                                  size="sm"
                                  variant="danger"
                                  disabled={isAdminFinalized || reviewMutation.isPending}
                                  onClick={() => openConfirmDecision('FACULTY_REJECTED')}
                                >
                                  <X className="h-3.5 w-3.5" aria-hidden="true" />
                                  Reject (Faculty Stage)
                                </Button>
                              </div>
                            </div>

                            <AiProposalReviewHistoryList
                              history={activeHistoryQuery.data ?? []}
                              isLoading={activeHistoryQuery.isLoading}
                              isError={activeHistoryQuery.isError}
                              errorMessage={
                                activeHistoryQuery.isError
                                  ? formatSafeErrorMessage(
                                      activeHistoryQuery.error,
                                      'Unable to load review history.',
                                    )
                                  : undefined
                              }
                              onRetry={() => void activeHistoryQuery.refetch()}
                            />
                          </div>
                        ) : null}
                      </>
                    )}
                  </CardContent>
                </Card>
              </>
            ) : null}
          </section>
        </div>
      )}

      <ConfirmDialog
        open={Boolean(pendingConfirm)}
        title={
          pendingConfirm?.decision === 'FACULTY_ACCEPTED'
            ? 'Confirm Faculty Acceptance?'
            : pendingConfirm?.decision === 'FACULTY_EDITED'
              ? 'Save Edited AI Proposal for Admin Review?'
              : 'Flag AI Proposal as Faculty Rejected?'
        }
        description={
          pendingConfirm?.decision === 'FACULTY_REJECTED'
            ? 'This records your FACULTY_REJECTED recommendation and optional notes. An Admin will inspect your feedback and perform final resolution before any curriculum changes or publishing.'
            : 'This records your Faculty review staging decision without modifying published courses. An Admin will perform final acceptance and apply changes to the DRAFT version.'
        }
        confirmLabel={
          pendingConfirm?.decision === 'FACULTY_ACCEPTED'
            ? 'Submit FACULTY_ACCEPTED'
            : pendingConfirm?.decision === 'FACULTY_EDITED'
              ? 'Submit FACULTY_EDITED'
              : 'Submit FACULTY_REJECTED'
        }
        destructive={pendingConfirm?.decision === 'FACULTY_REJECTED'}
        isSubmitting={reviewMutation.isPending}
        onCancel={() => setPendingConfirm(null)}
        onConfirm={() => {
          if (pendingConfirm && !reviewMutation.isPending) {
            reviewMutation.mutate(pendingConfirm);
          }
        }}
      >
        {pendingConfirm?.reviewNotes ? (
          <div className="rounded-control border border-sand-line bg-sand-soft p-2.5 text-xs text-charcoal">
            <p className="font-mono text-[10px] font-bold uppercase text-charcoal-muted">
              Review Notes Attached
            </p>
            <p className="mt-1">{pendingConfirm.reviewNotes}</p>
          </div>
        ) : null}
      </ConfirmDialog>
    </div>
  );
}
