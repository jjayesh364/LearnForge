import { useEffect, useId, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Ban,
  CheckCircle2,
  ChevronDown,
  Clock,
  FileCode2,
  Loader2,
  Play,
  RotateCcw,
  Terminal,
  XCircle,
} from 'lucide-react';
import { AlertBanner } from '../AlertBanner';
import { Button } from '../ui/Button';
import { Card, CardContent, CardHeader, CardTitle } from '../ui/Card';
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
import type {
  StudentCodingRunResponse,
  StudentCodingSubmissionDetailResponse,
} from '../../types/api';
import { SafeMarkdown } from './SafeMarkdown';

const FIXED_FILE_NAME = 'Main.java';
const IN_FLIGHT_STATUSES = new Set(['QUEUED', 'COMPILING', 'RUNNING']);

interface StudentCodingLabProps {
  offeringId: string;
  assessmentId: string;
  accessibleForLearning: boolean;
  onWorkspaceRefresh?: () => void;
}

function getFriendlyStatusLabel(status: string, passed: boolean): string {
  if (passed || status === 'PASSED') return 'Passed';
  if (IN_FLIGHT_STATUSES.has(status)) return 'Checking...';
  if (status === 'CANCELLED') return 'Cancelled';
  if (status === 'COMPILATION_ERROR') return 'Compilation Error';
  if (status === 'TIME_LIMIT_EXCEEDED') return 'Time Limit Exceeded';
  if (status === 'RUNTIME_ERROR') return 'Runtime Error';
  if (status === 'WRONG_ANSWER') return 'Incorrect Output';
  return 'Needs Improvement';
}

function getFriendlyTestOutcome(outcome: string, passed: boolean): string {
  if (passed || outcome === 'PASSED') return 'Passed';
  if (outcome === 'WRONG_ANSWER') return 'Incorrect Output';
  if (outcome === 'TIME_LIMIT_EXCEEDED') return 'Time Limit Exceeded';
  if (outcome === 'COMPILATION_ERROR') return 'Compilation Error';
  if (outcome === 'RUNTIME_ERROR') return 'Runtime Error';
  return 'Not Passed';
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
  const [stdin, setStdin] = useState('');
  const [starterInitializedFor, setStarterInitializedFor] = useState<string | null>(null);
  const [idempotencyKey, setIdempotencyKey] = useState<string>(() => generateUuid());
  const [selectedSubmissionId, setSelectedSubmissionId] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [failedWithSameKey, setFailedWithSameKey] = useState(false);
  const [runResult, setRunResult] = useState<StudentCodingRunResponse | null>(null);
  const [runError, setRunError] = useState<string | null>(null);

  useEffect(() => {
    setStarterInitializedFor(null);
    setStdin('');
    setIdempotencyKey(generateUuid());
    setSelectedSubmissionId(null);
    setSubmitError(null);
    setFailedWithSameKey(false);
    setRunResult(null);
    setRunError(null);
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

  const runMutation = useMutation({
    mutationFn: (payload: { fileName: string; sourceCode: string; stdin: string }) =>
      studentLearningService.runCodingPreview(offeringId, assessmentId, payload),
    onSuccess: (res) => {
      setRunError(null);
      setRunResult(res);
    },
    onError: (err) => {
      setRunResult(null);
      setRunError(formatStudentApiError(err, 'Unable to run your code right now.'));
    },
  });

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
      setSubmitError(formatStudentApiError(err, 'Unable to submit your code right now.'));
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
      setSubmitError(formatStudentApiError(err, 'Unable to cancel this submission.'));
    },
  });

  const lineCount = useMemo(() => Math.max(20, sourceCode.split('\n').length), [sourceCode]);

  if (submissionsQuery.isLoading) {
    return <LoadingState label="Loading coding assessment..." rows={4} />;
  }

  if (submissionsQuery.error || !data) {
    return (
      <ErrorState
        title="Coding Assessment unavailable"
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

  // Render the problem statement once (preferring promptMarkdown; fallback to instructionsMarkdown)
  const problemStatement = data.problem?.promptMarkdown?.trim()
    ? data.problem.promptMarkdown
    : data.instructionsMarkdown;

  const activeSubmission: StudentCodingSubmissionDetailResponse | null =
    pollQuery.data && selectedFromList && pollQuery.data.id === selectedFromList.id
      ? pollQuery.data
      : selectedFromList;

  const isChecking = Boolean(activeSubmission && IN_FLIGHT_STATUSES.has(activeSubmission.status));
  const isCancelled = activeSubmission?.status === 'CANCELLED';

  const handleSourceChange = (nextCode: string) => {
    setSourceCode(nextCode);
    if (failedWithSameKey) {
      setFailedWithSameKey(false);
      setIdempotencyKey(generateUuid());
      setSubmitError(null);
    }
  };

  const handleEditorKeyDown = (e: React.KeyboardEvent<HTMLTextAreaElement>) => {
    if (e.key !== 'Tab' || !canSubmit) return;
    e.preventDefault();
    const target = e.currentTarget;
    const start = target.selectionStart;
    const end = target.selectionEnd;
    const nextValue = `${sourceCode.slice(0, start)}  ${sourceCode.slice(end)}`;
    handleSourceChange(nextValue);
    requestAnimationFrame(() => {
      target.selectionStart = start + 2;
      target.selectionEnd = start + 2;
    });
  };

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (FIXED_FILE_NAME !== 'Main.java') {
      setSubmitError('Only Main.java is accepted.');
      return;
    }
    if (isEmptySource) {
      setSubmitError('Please write your solution before submitting.');
      return;
    }
    if (isOversized) {
      setSubmitError('Your code exceeds the maximum allowed size. Please shorten it and try again.');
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
      <div className="grid gap-5 lg:grid-cols-12 lg:items-start">
        {/* Left Panel — Problem */}
        <Card className="lg:col-span-5">
          <CardHeader className="space-y-2.5">
            <p className="text-xs font-medium text-lavender-deep">Coding Assessment</p>
            <CardTitle className="text-xl leading-snug">
              {data.problem?.title ?? data.title}
            </CardTitle>
            <div className="flex flex-wrap items-center gap-2 pt-0.5">
              <StatusPill label={`Pass: ${data.passingScorePercent}%`} tone="lavender" />
            </div>
          </CardHeader>

          <CardContent className="space-y-5">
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

            {problemStatement ? <SafeMarkdown content={problemStatement} /> : null}

            <div className="space-y-2.5 border-t border-sand-line pt-4">
              <h3 className="font-display text-sm font-bold text-charcoal">
                Sample Test Cases ({data.problem?.publicTestCases.length ?? 0})
              </h3>
              {data.problem && data.problem.publicTestCases.length > 0 ? (
                <div className="space-y-2">
                  {data.problem.publicTestCases.map((tc, index) => (
                    <details
                      key={tc.id}
                      open={index === 0}
                      className="group rounded-control border border-sand-line bg-sand-soft text-xs"
                    >
                      <summary className="flex cursor-pointer list-none items-center justify-between px-3 py-2.5 font-medium text-charcoal">
                        <span className="flex items-center gap-1.5">
                          <ChevronDown
                            className="h-3.5 w-3.5 text-charcoal-subtle transition-transform group-open:rotate-180"
                            aria-hidden="true"
                          />
                          <span>Sample {tc.caseOrder}</span>
                        </span>
                      </summary>
                      <div className="grid gap-2.5 border-t border-sand-line p-3 sm:grid-cols-2">
                        <div>
                          <p className="text-[11px] font-medium text-charcoal-muted">Sample Input</p>
                          <pre className="mt-1 overflow-x-auto rounded-control border border-sand-line bg-cream p-2.5 font-mono text-[11px] leading-relaxed text-charcoal">
                            {tc.inputData}
                          </pre>
                        </div>
                        <div>
                          <p className="text-[11px] font-medium text-charcoal-muted">
                            Expected Output
                          </p>
                          <pre className="mt-1 overflow-x-auto rounded-control border border-sand-line bg-cream p-2.5 font-mono text-[11px] leading-relaxed text-charcoal">
                            {tc.expectedOutput}
                          </pre>
                        </div>
                      </div>
                    </details>
                  ))}
                </div>
              ) : (
                <p className="text-xs text-charcoal-muted">No sample test cases provided.</p>
              )}
            </div>
          </CardContent>
        </Card>

        {/* Right Panel — Your Code & Results */}
        <div className="space-y-5 lg:col-span-7">
          <Card className="overflow-hidden">
            <form onSubmit={handleSubmit}>
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-sand-line bg-sand-soft px-4 py-2.5">
                <div className="flex items-center gap-2">
                  <span className="inline-flex items-center gap-1.5 rounded-control border border-sand-strong bg-cream px-2.5 py-1 font-mono text-xs font-semibold text-charcoal">
                    <FileCode2 className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                    <span>{FIXED_FILE_NAME}</span>
                  </span>
                  <span className="text-xs text-charcoal-muted">Java</span>
                </div>

                <Button
                  type="button"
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
                  <span>Reset Code</span>
                </Button>
              </div>

              <CardContent className="space-y-3 p-4">
                {submitError ? (
                  <div className="space-y-2">
                    <AlertBanner variant="error" message={submitError} />
                    {failedWithSameKey && canSubmit && !isOversized && !isEmptySource ? (
                      <div>
                        <Button
                          type="button"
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
                          <span>Try Again</span>
                        </Button>
                      </div>
                    ) : null}
                  </div>
                ) : null}

                <div>
                  <label htmlFor={editorId} className="sr-only">
                    Source Editor (Main.java)
                  </label>
                  <div className="flex overflow-hidden rounded-control border border-charcoal bg-charcoal-editor">
                    <div
                      aria-hidden="true"
                      className="select-none border-r border-charcoal-muted/30 bg-charcoal-editor px-2.5 py-3.5 text-right font-mono text-xs leading-relaxed text-[#9ca3af]"
                    >
                      {Array.from({ length: lineCount }, (_, idx) => (
                        <div key={idx + 1}>{idx + 1}</div>
                      ))}
                    </div>
                    <textarea
                      id={editorId}
                      value={sourceCode}
                      onChange={(e) => handleSourceChange(e.target.value)}
                      onKeyDown={handleEditorKeyDown}
                      readOnly={!canSubmit}
                      rows={20}
                      spellCheck={false}
                      className="min-h-[420px] w-full resize-y bg-charcoal-editor p-3.5 font-mono text-xs leading-relaxed text-[#f5f5f4] caret-[#f5f5f4] selection:bg-[#49466e] focus:outline-none"
                    />
                  </div>
                </div>

                {isOversized ? (
                  <p role="alert" className="text-xs font-semibold text-terracotta">
                    Your code exceeds the maximum allowed size. Please shorten it and try again.
                  </p>
                ) : null}

                <div className="space-y-2">
                  <label
                    htmlFor={`${editorId}-stdin`}
                    className="block text-xs font-semibold text-[var(--ink)]"
                  >
                    Custom Input (stdin)
                  </label>
                  <textarea
                    id={`${editorId}-stdin`}
                    value={stdin}
                    onChange={(e) => setStdin(e.target.value)}
                    readOnly={!canSubmit}
                    rows={3}
                    placeholder="Optional standard input passed to System.in when clicking Run Code..."
                    className="w-full resize-y rounded-[8px] border border-[var(--line)] bg-[var(--paper)] p-2.5 font-mono text-xs text-[var(--ink)]"
                  />
                </div>

                <div className="flex flex-wrap items-center justify-end gap-2 border-t border-sand-line pt-3">
                  <Button
                    type="button"
                    variant="outline"
                    disabled={
                      !canSubmit ||
                      runMutation.isPending ||
                      submitMutation.isPending ||
                      isEmptySource ||
                      isOversized
                    }
                    onClick={() =>
                      runMutation.mutate({
                        fileName: FIXED_FILE_NAME,
                        sourceCode,
                        stdin,
                      })
                    }
                  >
                    <Terminal className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>{runMutation.isPending ? 'Running Java 25...' : 'Run Code'}</span>
                  </Button>
                  <Button
                    type="submit"
                    variant="primary"
                    disabled={
                      !canSubmit ||
                      submitMutation.isPending ||
                      runMutation.isPending ||
                      Boolean(inFlightSubmission) ||
                      isEmptySource ||
                      isOversized
                    }
                  >
                    <Play className="h-3.5 w-3.5" aria-hidden="true" />
                    <span>
                      {inFlightSubmission || submitMutation.isPending
                        ? 'Submitting your code...'
                        : 'Submit Assessment'}
                    </span>
                  </Button>
                </div>
              </CardContent>
            </form>
          </Card>

          {(runError || runResult) ? (
            <Card aria-live="polite">
              <CardHeader className="flex flex-row items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <Terminal className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
                  <CardTitle className="text-base">Console Output (Java 25)</CardTitle>
                </div>
                {runResult ? (
                  <div className="flex flex-wrap items-center gap-2">
                    <StatusPill
                      label={runResult.status}
                      tone={
                        runResult.status === 'SUCCESS'
                          ? 'success'
                          : runResult.timedOut || runResult.memoryExceeded
                            ? 'mustard'
                            : 'danger'
                      }
                    />
                    {runResult.exitCode !== null ? (
                      <span className="font-mono text-[11px] text-[var(--muted)]">
                        exit {runResult.exitCode}
                      </span>
                    ) : null}
                    {runResult.executionTimeMs !== null ? (
                      <span className="font-mono text-[11px] text-[var(--muted)]">
                        {runResult.executionTimeMs} ms
                      </span>
                    ) : null}
                    {runResult.memoryKb !== null ? (
                      <span className="font-mono text-[11px] text-[var(--muted)]">
                        {Math.round(runResult.memoryKb)} KB
                      </span>
                    ) : null}
                  </div>
                ) : null}
              </CardHeader>
              <CardContent className="space-y-3">
                {runError ? (
                  <AlertBanner variant="error" title="Execution unavailable" message={runError} />
                ) : null}
                {runResult ? (
                  <>
                    <p className="text-xs text-[var(--muted)]">{runResult.message}</p>
                    {runResult.outputTruncated ? (
                      <AlertBanner
                        variant="info"
                        message="Output exceeded the 64 KB buffer and was truncated."
                      />
                    ) : null}
                    {runResult.stdout ? (
                      <div>
                        <p className="mb-1 font-mono text-[10px] font-semibold uppercase text-[var(--muted)]">
                          Standard Output
                        </p>
                        <pre className="max-h-60 overflow-auto rounded-[8px] border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-[#f5f5f4]">
                          {runResult.stdout}
                        </pre>
                      </div>
                    ) : null}
                    {runResult.stderr ? (
                      <div>
                        <p className="mb-1 font-mono text-[10px] font-semibold uppercase text-[var(--rose-ink)]">
                          Compiler / Standard Error
                        </p>
                        <pre className="max-h-60 overflow-auto rounded-[8px] border border-[var(--rose-border)] bg-[var(--rose)] p-3 font-mono text-xs text-[var(--rose-ink)]">
                          {runResult.stderr}
                        </pre>
                      </div>
                    ) : null}
                  </>
                ) : null}
              </CardContent>
            </Card>
          ) : null}

          {/* Submission Result */}
          {activeSubmission ? (
            <Card aria-live="polite">
              <CardHeader className="space-y-3">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="space-y-1">
                    <p className="text-xs font-medium text-charcoal-muted">Your Submission Result</p>
                    {isChecking ? (
                      <div className="flex items-center gap-2">
                        <Loader2
                          className="h-4 w-4 animate-spin text-mustard-deep"
                          aria-hidden="true"
                        />
                        <CardTitle className="text-lg">Your code is being checked...</CardTitle>
                      </div>
                    ) : isCancelled ? (
                      <CardTitle className="text-lg">Submission Cancelled</CardTitle>
                    ) : activeSubmission.passed ? (
                      <div className="flex items-center gap-2">
                        <CheckCircle2 className="h-5 w-5 text-olive" aria-hidden="true" />
                        <CardTitle className="text-lg">Great work! All tests passed.</CardTitle>
                      </div>
                    ) : (
                      <div className="flex items-center gap-2">
                        <XCircle className="h-5 w-5 text-terracotta" aria-hidden="true" />
                        <CardTitle className="text-lg">
                          Some tests didn&apos;t pass. Review your code and try again.
                        </CardTitle>
                      </div>
                    )}
                    <p className="text-xs text-charcoal-muted">
                      Submitted {formatDateTime(activeSubmission.submittedAt)}
                    </p>
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    {!isChecking && !isCancelled ? (
                      <span className="font-display text-2xl font-bold text-charcoal">
                        {activeSubmission.scorePercent}%
                      </span>
                    ) : null}

                    <StatusPill
                      label={getFriendlyStatusLabel(
                        activeSubmission.status,
                        activeSubmission.passed,
                      )}
                      tone={submissionTone(activeSubmission.status, activeSubmission.passed)}
                    />

                    {isChecking ? (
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
                  </div>
                </div>

                {activeSubmission.nextChapterUnlock ? (
                  <div>
                    <StatusPill
                      label={
                        activeSubmission.nextChapterUnlock.unlocked
                          ? 'Next chapter unlocked'
                          : 'Complete both quiz and coding assessment to unlock the next chapter'
                      }
                      tone={activeSubmission.nextChapterUnlock.unlocked ? 'lavender' : 'mustard'}
                    />
                  </div>
                ) : null}
              </CardHeader>

              <CardContent className="space-y-4">
                {isChecking ? (
                  <p className="rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5 text-xs text-charcoal">
                    Your code is being checked. This may take a few moments.
                  </p>
                ) : null}

                {isCancelled ? (
                  <p className="rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5 text-xs text-charcoal-muted">
                    This submission was cancelled before grading finished.
                  </p>
                ) : null}

                {activeSubmission.compilerOutput ? (
                  <div>
                    <h3 className="flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
                      <Terminal className="h-4 w-4" aria-hidden="true" />
                      <span>Compiler Feedback</span>
                    </h3>
                    <pre className="mt-1.5 overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-[#f5f5f4]">
                      {activeSubmission.compilerOutput}
                    </pre>
                  </div>
                ) : null}

                {!isChecking && !isCancelled ? (
                  <div>
                    <h3 className="font-display text-sm font-bold text-charcoal">
                      Test Results ({activeSubmission.publicTestCaseResults.length})
                    </h3>
                    {activeSubmission.publicTestCaseResults.length === 0 ? (
                      <p className="mt-1 text-xs text-charcoal-muted">
                        No sample test results are available for this submission.
                      </p>
                    ) : (
                      <div className="mt-2 space-y-2">
                        {activeSubmission.publicTestCaseResults.map((res) => (
                          <div
                            key={res.id}
                            className="rounded-control border border-sand-line bg-sand-soft p-3 text-xs"
                          >
                            <div className="flex flex-wrap items-center justify-between gap-2">
                              <span className="font-medium text-charcoal">
                                Test {res.caseOrder} —{' '}
                                {getFriendlyTestOutcome(res.outcome, res.passed)}
                              </span>
                              <StatusPill
                                label={res.passed ? 'Passed' : 'Not Passed'}
                                tone={res.passed ? 'success' : 'danger'}
                              />
                            </div>
                            {res.actualOutputExcerpt ? (
                              <div className="mt-2">
                                <p className="text-[11px] font-medium text-charcoal-muted">
                                  Your Output
                                </p>
                                <pre className="mt-1 overflow-x-auto rounded-control bg-cream p-2 font-mono text-[11px] text-charcoal">
                                  {res.actualOutputExcerpt}
                                </pre>
                              </div>
                            ) : null}
                            {res.errorExcerpt ? (
                              <div className="mt-2">
                                <p className="text-[11px] font-medium text-terracotta">Error</p>
                                <pre className="mt-1 overflow-x-auto rounded-control bg-terracotta-tint p-2 font-mono text-[11px] text-terracotta">
                                  {res.errorExcerpt}
                                </pre>
                              </div>
                            ) : null}
                          </div>
                        ))}
                      </div>
                    )}
                  </div>
                ) : null}

                <details className="rounded-control border border-sand-line bg-sand-soft p-3">
                  <summary className="cursor-pointer font-display text-xs font-bold text-charcoal">
                    View Your Submitted Code
                  </summary>
                  <pre className="mt-2 overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-[#f5f5f4]">
                    {activeSubmission.sourceCode}
                  </pre>
                </details>
              </CardContent>
            </Card>
          ) : null}
        </div>
      </div>

      {/* Previous Submissions */}
      <Card>
        <CardHeader>
          <CardTitle>Previous Submissions</CardTitle>
        </CardHeader>
        <CardContent>
          {data.submissions.length === 0 ? (
            <p className="text-xs text-charcoal-muted">No submissions yet.</p>
          ) : (
            <div className="space-y-2">
              {data.submissions.map((sub) => {
                const subInFlight = IN_FLIGHT_STATUSES.has(sub.status);
                const resultLabel = sub.passed
                  ? 'Passed'
                  : subInFlight
                    ? 'Checking...'
                    : sub.status === 'CANCELLED'
                      ? 'Cancelled'
                      : 'Needs Improvement';

                return (
                  <div
                    key={sub.id}
                    className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5 text-xs"
                  >
                    <div className="flex flex-wrap items-center gap-3">
                      <span className="text-charcoal">{formatDateTime(sub.submittedAt)}</span>
                      <StatusPill
                        label={resultLabel}
                        tone={submissionTone(sub.status, sub.passed)}
                      />
                      {!subInFlight && sub.status !== 'CANCELLED' ? (
                        <span className="font-semibold text-charcoal">{sub.scorePercent}%</span>
                      ) : null}
                    </div>
                    <div className="flex items-center gap-2">
                      {subInFlight ? (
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
                        View Code
                      </Button>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
