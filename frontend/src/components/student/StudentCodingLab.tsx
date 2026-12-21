import { useEffect, useId, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Ban,
  CheckCircle2,
  Clock,
  Code2,
  FileCode2,
  Play,
  RotateCcw,
  Terminal,
  XCircle,
} from 'lucide-react';
import { AlertBanner } from '../AlertBanner';
import { Button } from '../ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { ErrorState, LoadingState } from '../ui/LoadingState';
import { StatusPill } from '../ui/StatusPill';
import {
  formatDateTime,
  formatStudentApiError,
  generateUuid,
  getUtf8ByteLength,
  MAX_CODING_SOURCE_BYTES,
} from '../../lib/safeContent';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentCodingSubmissionDetailResponse } from '../../types/api';
import { SafeMarkdown } from './SafeMarkdown';

const FIXED_FILE_NAME = 'Main.java';
const IN_FLIGHT_STATUSES = new Set(['QUEUED', 'COMPILING', 'RUNNING']);

interface StudentCodingLabProps {
  offeringId: string;
  assessmentId: string;
  accessibleForLearning: boolean;
  onWorkspaceRefresh?: () => void;
}

function submissionTone(status: string, passed: boolean) {
  if (status === 'PASSED' || passed) return 'success' as const;
  if (IN_FLIGHT_STATUSES.has(status)) return 'mustard' as const;
  if (status === 'CANCELLED') return 'neutral' as const;
  return 'danger' as const;
}

export function StudentCodingLab({
  offeringId,
  assessmentId,
  accessibleForLearning,
  onWorkspaceRefresh,
}: StudentCodingLabProps) {
  const queryClient = useQueryClient();
  const editorId = useId();

  const [sourceCode, setSourceCode] = useState('');
  const [starterInitializedFor, setStarterInitializedFor] = useState<string | null>(null);
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => generateUuid());
  const [selectedSubmissionId, setSelectedSubmissionId] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [failedWithSameKey, setFailedWithSameKey] = useState(false);

  useEffect(() => {
    setStarterInitializedFor(null);
    setIdempotencyKey(generateUuid());
    setSelectedSubmissionId(null);
    setSubmitError(null);
    setFailedWithSameKey(false);
  }, [offeringId, assessmentId]);

  const submissionsQuery = useQuery({
    queryKey: ['student', 'coding', offeringId, assessmentId],
    queryFn: () => studentLearningService.listCodingSubmissions(offeringId, assessmentId),
  });

  const data = submissionsQuery.data;

  useEffect(() => {
    if (!data) return;
    if (starterInitializedFor !== assessmentId) {
      setSourceCode(
        data.problem?.starterCode ??
          'public class Main {\n  public static void main(String[] args) {\n    \n  }\n}\n',
      );
      setStarterInitializedFor(assessmentId);
    }
    if (!selectedSubmissionId && data.submissions.length > 0) {
      setSelectedSubmissionId(data.submissions[0].id);
    }
  }, [data, assessmentId, starterInitializedFor, selectedSubmissionId]);

  const selectedFromList = useMemo(
    () => data?.submissions.find((s) => s.id === selectedSubmissionId) ?? data?.submissions[0] ?? null,
    [data, selectedSubmissionId],
  );

  const inFlightSubmission = useMemo(
    () => data?.submissions.find((s) => IN_FLIGHT_STATUSES.has(s.status)) ?? null,
    [data],
  );

  const pollingTargetId = selectedFromList && IN_FLIGHT_STATUSES.has(selectedFromList.status)
    ? selectedFromList.id
    : inFlightSubmission?.id ?? null;

  const pollQuery = useQuery({
    queryKey: ['student', 'coding-submission', pollingTargetId],
    enabled: Boolean(pollingTargetId),
    queryFn: () => studentLearningService.getCodingSubmissionDetail(pollingTargetId!),
    refetchInterval: (query) => {
      const status = query.state.data?.status;
      return status && IN_FLIGHT_STATUSES.has(status) ? 2000 : false;
    },
  });

  useEffect(() => {
    const polled = pollQuery.data;
    if (!polled) return;
    if (!IN_FLIGHT_STATUSES.has(polled.status)) {
      void queryClient.invalidateQueries({ queryKey: ['student', 'coding', offeringId, assessmentId] });
      if (polled.passed || polled.nextChapterUnlock?.unlocked) {
        onWorkspaceRefresh?.();
      }
    }
  }, [pollQuery.data, queryClient, offeringId, assessmentId, onWorkspaceRefresh]);

  const submitMutation = useMutation({
    mutationFn: (payload: { fileName: string; sourceCode: string; idempotencyKey: string }) =>
      studentLearningService.submitCodingSolution(offeringId, assessmentId, payload),
    onSuccess: (created) => {
      setSubmitError(null);
      setFailedWithSameKey(false);
      setSelectedSubmissionId(created.id);
      setIdempotencyKey(generateUuid());
      void queryClient.invalidateQueries({ queryKey: ['student', 'coding', offeringId, assessmentId] });
      if (created.passed || created.nextChapterUnlock?.unlocked) {
        onWorkspaceRefresh?.();
      }
    },
    onError: (err) => {
      // Retain idempotencyKey so network retry sends the identical key
      setFailedWithSameKey(true);
      setSubmitError(formatStudentApiError(err, 'Failed to enqueue coding submission.'));
    },
  });

  const cancelMutation = useMutation({
    mutationFn: (submissionId: string) => studentLearningService.cancelCodingSubmission(submissionId),
    onSuccess: (res) => {
      setSubmitError(null);
      setSelectedSubmissionId(res.submission.id);
      void queryClient.invalidateQueries({ queryKey: ['student', 'coding', offeringId, assessmentId] });
      void queryClient.invalidateQueries({ queryKey: ['student', 'coding-submission', res.submission.id] });
    },
    onError: (err) => {
      setSubmitError(formatStudentApiError(err, 'Unable to cancel coding submission.'));
    },
  });

  if (submissionsQuery.isLoading) {
    return <LoadingState label="Loading Java 21 coding lab..." rows={4} />;
  }

  if (submissionsQuery.error || !data) {
    return (
      <ErrorState
        title="Coding Lab unavailable"
        message={formatStudentApiError(submissionsQuery.error, 'Unable to load coding workspace.')}
        action={
          <Button variant="outline" size="sm" onClick={() => void submissionsQuery.refetch()}>
            Retry
          </Button>
        }
      />
    );
  }

  const byteCount = getUtf8ByteLength(sourceCode);
  const isEmptySource = sourceCode.trim().length === 0;
  const isOversized = byteCount > MAX_CODING_SOURCE_BYTES;
  const canSubmit = data.canSubmit && accessibleForLearning;

  const activeSubmission: StudentCodingSubmissionDetailResponse | null =
    pollQuery.data && selectedFromList && pollQuery.data.id === selectedFromList.id
      ? pollQuery.data
      : selectedFromList;

  const handleSourceChange = (nextCode: string) => {
    setSourceCode(nextCode);
    if (failedWithSameKey) {
      setFailedWithSameKey(false);
      setIdempotencyKey(generateUuid());
      setSubmitError(null);
    }
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (FIXED_FILE_NAME !== 'Main.java') {
      setSubmitError('Only Main.java is accepted.');
      return;
    }
    if (isEmptySource) {
      setSubmitError('Source code cannot be blank.');
      return;
    }
    if (isOversized) {
      setSubmitError(`Source code exceeds the ${MAX_CODING_SOURCE_BYTES.toLocaleString()} byte limit.`);
      return;
    }
    submitMutation.mutate({
      fileName: FIXED_FILE_NAME,
      sourceCode,
      idempotencyKey,
    });
  };

  return (
    <div className="space-y-6">
      <div className="grid gap-6 lg:grid-cols-12">
        {/* Left: Problem Prompt & Public Sample Cases */}
        <Card className="lg:col-span-5">
          <CardHeader>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.06em] text-lavender-deep">
                Java 21 Sandbox Lab · Pass {data.passingScorePercent}%
              </p>
              {data.problem ? (
                <StatusPill
                  label={`${data.problem.timeLimitMs} ms · ${data.problem.memoryLimitMb} MB`}
                  tone="neutral"
                />
              ) : null}
            </div>
            <CardTitle>{data.problem?.title ?? data.title}</CardTitle>
            {data.instructionsMarkdown ? (
              <CardDescription>{data.instructionsMarkdown}</CardDescription>
            ) : null}
          </CardHeader>
          <CardContent className="space-y-4">
            {data.deadline ? (
              <div className="flex flex-wrap items-center gap-2 rounded-control border border-sand-line bg-sand-soft px-3 py-2 text-xs text-charcoal">
                <Clock className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
                <span>Due {formatDateTime(data.deadline.dueAt)}</span>
                <StatusPill
                  label={data.deadline.blockAfterDeadline ? 'Hard Cutoff' : 'Late Allowed'}
                  tone={data.deadline.blockAfterDeadline ? 'mustard' : 'neutral'}
                />
              </div>
            ) : null}

            {data.problem ? <SafeMarkdown content={data.problem.promptMarkdown} /> : null}

            <div className="space-y-2 border-t border-sand-line pt-4">
              <h3 className="font-display text-sm font-bold text-charcoal">
                Public Sample Test Cases ({data.problem?.publicTestCases.length ?? 0})
              </h3>
              <p className="text-xs text-charcoal-muted">
                Only public sample cases are shown. Additional hidden grading tests run securely in the isolated Java 21
                worker.
              </p>
              {data.problem && data.problem.publicTestCases.length > 0 ? (
                <div className="space-y-2.5">
                  {data.problem.publicTestCases.map((tc) => (
                    <div
                      key={tc.id}
                      className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs"
                    >
                      <div className="flex items-center justify-between font-mono font-semibold text-charcoal">
                        <span>Sample Case #{tc.caseOrder}</span>
                        <span>Weight {tc.weight}</span>
                      </div>
                      <div className="mt-2 grid gap-2 sm:grid-cols-2">
                        <div>
                          <p className="font-mono text-[10px] uppercase text-charcoal-subtle">Input</p>
                          <pre className="mt-0.5 overflow-x-auto rounded-control bg-cream p-2 font-mono text-[11px] text-charcoal">
                            {tc.inputData}
                          </pre>
                        </div>
                        <div>
                          <p className="font-mono text-[10px] uppercase text-charcoal-subtle">Expected Output</p>
                          <pre className="mt-0.5 overflow-x-auto rounded-control bg-cream p-2 font-mono text-[11px] text-charcoal">
                            {tc.expectedOutput}
                          </pre>
                        </div>
                      </div>
                    </div>
                  ))}
                </div>
              ) : (
                <p className="text-xs text-charcoal-muted">No public sample cases defined.</p>
              )}
            </div>
          </CardContent>
        </Card>

        {/* Right: Main.java Editor */}
        <Card className="lg:col-span-7">
          <CardHeader>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex flex-wrap items-center gap-2">
                <StatusPill label={FIXED_FILE_NAME} tone="lavender" icon={<FileCode2 className="h-3.5 w-3.5" />} />
                <StatusPill label="Java 21" tone="charcoal" />
              </div>
              <span
                className={`font-mono text-xs ${
                  isOversized ? 'font-semibold text-terracotta' : 'text-charcoal-muted'
                }`}
              >
                {byteCount.toLocaleString()} / {MAX_CODING_SOURCE_BYTES.toLocaleString()} bytes
              </span>
            </div>
          </CardHeader>

          <CardContent className="space-y-4">
            {submitError ? (
              <div className="space-y-2">
                <AlertBanner variant="error" message={submitError} />
                {failedWithSameKey && canSubmit && !isOversized && !isEmptySource ? (
                  <div>
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={submitMutation.isPending}
                      onClick={() =>
                        submitMutation.mutate({
                          fileName: FIXED_FILE_NAME,
                          sourceCode,
                          idempotencyKey,
                        })
                      }
                    >
                      <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>Retry Same Submission</span>
                    </Button>
                  </div>
                ) : null}
              </div>
            ) : null}

            <form onSubmit={handleSubmit} className="space-y-3">
              <div>
                <label htmlFor={editorId} className="block text-xs font-semibold text-charcoal">
                  Source Editor (Main.java)
                </label>
                <textarea
                  id={editorId}
                  value={sourceCode}
                  onChange={(e) => handleSourceChange(e.target.value)}
                  readOnly={!canSubmit}
                  rows={16}
                  spellCheck={false}
                  aria-describedby={`${editorId}-hint`}
                  className="mt-1.5 w-full rounded-control border border-charcoal bg-charcoal-editor p-3.5 font-mono text-xs leading-relaxed text-cream focus-visible:outline-charcoal"
                />
                <p id={`${editorId}-hint`} className="mt-1 text-[11px] text-charcoal-muted">
                  Entry class must match filename <span className="font-mono">Main.java</span>. Code executes strictly
                  inside the isolated Java 21 backend worker.
                </p>
              </div>

              {isOversized ? (
                <p role="alert" className="text-xs font-semibold text-terracotta">
                  Source exceeds the 65,536-byte UTF-8 maximum ({byteCount.toLocaleString()} bytes).
                </p>
              ) : null}

              <div className="flex flex-wrap items-center justify-between gap-2 border-t border-sand-line pt-3">
                <Button
                  variant="outline"
                  size="sm"
                  disabled={!canSubmit || submitMutation.isPending}
                  onClick={() =>
                    handleSourceChange(
                      data.problem?.starterCode ??
                        'public class Main {\n  public static void main(String[] args) {\n    \n  }\n}\n',
                    )
                  }
                >
                  <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Reset Starter</span>
                </Button>

                <Button
                  type="submit"
                  variant="primary"
                  disabled={
                    !canSubmit ||
                    submitMutation.isPending ||
                    Boolean(inFlightSubmission) ||
                    isEmptySource ||
                    isOversized
                  }
                >
                  <Play className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>
                    {inFlightSubmission
                      ? 'Submission In Flight...'
                      : submitMutation.isPending
                        ? 'Submitting...'
                        : 'Submit Main.java'}
                  </span>
                </Button>
              </div>
            </form>
          </CardContent>
        </Card>
      </div>

      {/* Selected / Active Submission Status, Compiler Output, Public Results & Own Source */}
      {activeSubmission ? (
        <Card aria-live="polite">
          <CardHeader>
            <div className="flex flex-wrap items-start justify-between gap-3">
              <div>
                <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.06em] text-charcoal-subtle">
                  Submission {activeSubmission.id.slice(0, 8)} · {activeSubmission.fileName}
                </p>
                <CardTitle className="mt-1">
                  Execution Result: {activeSubmission.status} ({activeSubmission.scorePercent}%)
                </CardTitle>
                <CardDescription>
                  Submitted {formatDateTime(activeSubmission.submittedAt)}
                  {activeSubmission.completedAt ? ` · Completed ${formatDateTime(activeSubmission.completedAt)}` : ''}
                </CardDescription>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <StatusPill
                  label={
                    activeSubmission.passed
                      ? 'PASSED'
                      : IN_FLIGHT_STATUSES.has(activeSubmission.status)
                        ? `${activeSubmission.status} (Polling…)`
                        : activeSubmission.status
                  }
                  tone={submissionTone(activeSubmission.status, activeSubmission.passed)}
                  icon={
                    activeSubmission.passed ? (
                      <CheckCircle2 className="h-3.5 w-3.5" />
                    ) : IN_FLIGHT_STATUSES.has(activeSubmission.status) ? (
                      <Code2 className="h-3.5 w-3.5" />
                    ) : (
                      <XCircle className="h-3.5 w-3.5" />
                    )
                  }
                />

                {IN_FLIGHT_STATUSES.has(activeSubmission.status) ? (
                  <Button
                    variant="danger"
                    size="sm"
                    disabled={cancelMutation.isPending}
                    onClick={() => cancelMutation.mutate(activeSubmission.id)}
                  >
                    <Ban className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>{cancelMutation.isPending ? 'Cancelling...' : 'Cancel Submission'}</span>
                  </Button>
                ) : null}

                {activeSubmission.nextChapterUnlock ? (
                  <StatusPill
                    label={
                      activeSubmission.nextChapterUnlock.unlocked
                        ? `Next Chapter: ${activeSubmission.nextChapterUnlock.reasonCode}`
                        : 'Next Chapter: Dual Gate Incomplete'
                    }
                    tone={activeSubmission.nextChapterUnlock.unlocked ? 'lavender' : 'mustard'}
                  />
                ) : null}
              </div>
            </div>
          </CardHeader>

          <CardContent className="space-y-4">
            {activeSubmission.compilerOutput ? (
              <div>
                <h3 className="flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
                  <Terminal className="h-4 w-4" aria-hidden="true" />
                  <span>Compiler &amp; Sandbox Output</span>
                </h3>
                <pre className="mt-1.5 overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-cream">
                  {activeSubmission.compilerOutput}
                </pre>
              </div>
            ) : null}

            <div>
              <h3 className="font-display text-sm font-bold text-charcoal">
                Public Test Case Results ({activeSubmission.publicTestCaseResults.length})
              </h3>
              {activeSubmission.publicTestCaseResults.length === 0 ? (
                <p className="mt-1 text-xs text-charcoal-muted">
                  {IN_FLIGHT_STATUSES.has(activeSubmission.status)
                    ? 'Awaiting sandbox execution results...'
                    : 'No public test-case execution output recorded for this submission.'}
                </p>
              ) : (
                <div className="mt-2 space-y-2">
                  {activeSubmission.publicTestCaseResults.map((res) => (
                    <div
                      key={res.id}
                      className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs"
                    >
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <span className="font-mono font-semibold text-charcoal">
                          Public Case #{res.caseOrder} · {res.outcome}
                        </span>
                        <div className="flex items-center gap-2">
                          {res.executionTimeMs !== null ? (
                            <span className="font-mono text-[11px] text-charcoal-muted">
                              {res.executionTimeMs} ms
                            </span>
                          ) : null}
                          <StatusPill
                            label={res.passed ? 'PASSED' : 'FAILED'}
                            tone={res.passed ? 'success' : 'danger'}
                          />
                        </div>
                      </div>
                      {res.actualOutputExcerpt ? (
                        <pre className="mt-2 overflow-x-auto rounded-control bg-cream p-2 font-mono text-[11px] text-charcoal">
                          {res.actualOutputExcerpt}
                        </pre>
                      ) : null}
                      {res.errorExcerpt ? (
                        <pre className="mt-2 overflow-x-auto rounded-control bg-terracotta-tint p-2 font-mono text-[11px] text-terracotta">
                          {res.errorExcerpt}
                        </pre>
                      ) : null}
                    </div>
                  ))}
                </div>
              )}
            </div>

            <div>
              <h3 className="font-display text-sm font-bold text-charcoal">Submitted Source ({activeSubmission.fileName})</h3>
              <pre className="mt-1.5 overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-cream">
                {activeSubmission.sourceCode}
              </pre>
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Submission History */}
      <Card>
        <CardHeader>
          <CardTitle>Submission History ({data.submissions.length})</CardTitle>
          <CardDescription>
            Select any previous submission to review its status, public results, and submitted Java source code.
          </CardDescription>
        </CardHeader>
        <CardContent>
          {data.submissions.length === 0 ? (
            <p className="text-xs text-charcoal-muted">No coding submissions recorded yet.</p>
          ) : (
            <div className="space-y-2">
              {data.submissions.map((sub) => (
                <div
                  key={sub.id}
                  className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5 text-xs"
                >
                  <div className="flex flex-wrap items-center gap-2.5">
                    <span className="font-mono font-semibold text-charcoal">{sub.fileName}</span>
                    <StatusPill
                      label={`${sub.status} · ${sub.scorePercent}%`}
                      tone={submissionTone(sub.status, sub.passed)}
                    />
                    <span className="text-charcoal-muted">{formatDateTime(sub.submittedAt)}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    {IN_FLIGHT_STATUSES.has(sub.status) ? (
                      <Button
                        variant="danger"
                        size="sm"
                        disabled={cancelMutation.isPending}
                        onClick={() => cancelMutation.mutate(sub.id)}
                      >
                        Cancel
                      </Button>
                    ) : null}
                    <Button
                      variant={activeSubmission?.id === sub.id ? 'primary' : 'outline'}
                      size="sm"
                      onClick={() => setSelectedSubmissionId(sub.id)}
                    >
                      Inspect
                    </Button>
                  </div>
                </div>
              ))}
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
