import { useEffect, useId, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CheckCircle2, Clock, History, RotateCcw, Send, Sparkles, XCircle } from 'lucide-react';
import { AlertBanner } from '../AlertBanner';
import { ConfirmDialog } from '../ConfirmDialog';
import { Button } from '../ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { ErrorState, LoadingState } from '../ui/LoadingState';
import { StatusPill } from '../ui/StatusPill';
import { formatDateTime, formatStudentApiError, generateUuid } from '../../lib/safeContent';
import { studentLearningService } from '../../services/studentLearningService';
import type {
  StudentQuizAttemptResultResponse,
  StudentQuizAttemptSummaryResponse,
  StudentQuizDetailResponse,
  StudentQuizQuestionResponse,
} from '../../types/api';
import { SafeMarkdown } from './SafeMarkdown';

interface StudentQuizRunnerProps {
  offeringId: string;
  assessmentId: string;
  accessibleForLearning: boolean;
  onWorkspaceRefresh?: () => void;
}

export function StudentQuizRunner({
  offeringId,
  assessmentId,
  accessibleForLearning,
  onWorkspaceRefresh,
}: StudentQuizRunnerProps) {
  const queryClient = useQueryClient();
  const baseId = useId();

  const [answers, setAnswers] = useState<Record<string, string[]>>({});
  const [attemptKey, setAttemptKey] = useState<string>(() => generateUuid());
  const [confirmOpen, setConfirmOpen] = useState(false);
  const [activeResult, setActiveResult] = useState<StudentQuizAttemptResultResponse | null>(null);
  const [selectedAttemptId, setSelectedAttemptId] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [failedWithSameKey, setFailedWithSameKey] = useState(false);

  // Reset attempt state cleanly when switching between assessments
  useEffect(() => {
    setAnswers({});
    setAttemptKey(generateUuid());
    setActiveResult(null);
    setSelectedAttemptId(null);
    setSubmitError(null);
    setFailedWithSameKey(false);
    setConfirmOpen(false);
  }, [offeringId, assessmentId]);

  const quizQuery = useQuery({
    queryKey: ['student', 'quiz', offeringId, assessmentId],
    queryFn: () => studentLearningService.getQuizDetail(offeringId, assessmentId),
  });

  const attemptDetailQuery = useQuery({
    queryKey: ['student', 'quiz-attempt', offeringId, assessmentId, selectedAttemptId],
    enabled: Boolean(selectedAttemptId),
    queryFn: () =>
      studentLearningService.getQuizAttemptDetail(offeringId, assessmentId, selectedAttemptId!),
  });

  useEffect(() => {
    if (attemptDetailQuery.data) {
      setActiveResult(attemptDetailQuery.data);
    }
  }, [attemptDetailQuery.data]);

  const submitMutation = useMutation({
    mutationFn: (keyToSend: string) =>
      studentLearningService.submitQuizAttempt(offeringId, assessmentId, {
        attemptKey: keyToSend,
        answers,
      }),
    onSuccess: (result) => {
      setSubmitError(null);
      setFailedWithSameKey(false);
      setConfirmOpen(false);
      setActiveResult(result);
      setSelectedAttemptId(result.id);
      void queryClient.invalidateQueries({ queryKey: ['student', 'quiz', offeringId, assessmentId] });
      onWorkspaceRefresh?.();
    },
    onError: (err) => {
      setConfirmOpen(false);
      // Retain exact same attemptKey so retry is safely idempotent on the backend
      setFailedWithSameKey(true);
      setSubmitError(formatStudentApiError(err, 'Unable to submit quiz attempt.'));
    },
  });

  const detail: StudentQuizDetailResponse | undefined = quizQuery.data;

  const optionLookup = useMemo(() => {
    const map = new Map<string, string>();
    if (!detail) return map;
    for (const q of detail.questions) {
      for (const opt of q.options) {
        map.set(opt.id, opt.optionText);
      }
    }
    return map;
  }, [detail]);

  const questionLookup = useMemo(() => {
    const map = new Map<string, StudentQuizQuestionResponse>();
    if (!detail) return map;
    for (const q of detail.questions) {
      map.set(q.id, q);
    }
    return map;
  }, [detail]);

  const handleSingleSelect = (questionId: string, optionId: string) => {
    setAnswers((prev) => ({ ...prev, [questionId]: [optionId] }));
  };

  const handleMultiToggle = (questionId: string, optionId: string) => {
    setAnswers((prev) => {
      const existing = prev[questionId] ?? [];
      const next = existing.includes(optionId)
        ? existing.filter((id) => id !== optionId)
        : [...existing, optionId];
      return { ...prev, [questionId]: next };
    });
  };

  const handleStartRetake = () => {
    setAnswers({});
    setAttemptKey(generateUuid());
    setSubmitError(null);
    setFailedWithSameKey(false);
    setActiveResult(null);
    setSelectedAttemptId(null);
  };

  if (quizQuery.isLoading) {
    return <LoadingState label="Loading quiz questions..." rows={4} />;
  }

  if (quizQuery.error || !detail) {
    return (
      <ErrorState
        title="Quiz unavailable"
        message={formatStudentApiError(quizQuery.error, 'Unable to load quiz details.')}
        action={
          <Button variant="outline" size="sm" onClick={() => void quizQuery.refetch()}>
            Retry
          </Button>
        }
      />
    );
  }

  const canAttempt = detail.canSubmit && accessibleForLearning;
  const answeredCount = detail.questions.filter((q) => (answers[q.id]?.length ?? 0) > 0).length;

  return (
    <div className="space-y-6">
      {/* Quiz Header & Partial-Credit Policy */}
      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-start justify-between gap-3">
            <div>
              <p className="text-xs font-medium text-lavender-deep">
                Quiz · Passing score: {detail.passingScorePercent}%
              </p>
              <CardTitle className="mt-1">{detail.title}</CardTitle>
              {detail.instructionsMarkdown ? (
                <div className="mt-2">
                  <SafeMarkdown content={detail.instructionsMarkdown} />
                </div>
              ) : null}
            </div>
            <div className="flex flex-wrap items-center gap-2">
              {detail.required ? <StatusPill label="Required" tone="lavender" /> : null}
              <StatusPill
                label={canAttempt ? 'Available' : 'Closed'}
                tone={canAttempt ? 'success' : 'neutral'}
              />
            </div>
          </div>
        </CardHeader>
        {detail.deadline ? (
          <CardContent>
            <div className="flex flex-wrap items-center gap-2 rounded-control border border-sand-line bg-sand-soft px-3 py-2 text-xs text-charcoal">
              <Clock className="h-3.5 w-3.5 text-charcoal-subtle" aria-hidden="true" />
              <span>Due {formatDateTime(detail.deadline.dueAt)}</span>
              <StatusPill
                label={detail.deadline.blockAfterDeadline ? 'Closes at deadline' : 'Late submissions accepted'}
                tone={detail.deadline.blockAfterDeadline ? 'mustard' : 'neutral'}
              />
            </div>
          </CardContent>
        ) : null}
      </Card>

      {submitError ? (
        <div className="space-y-2">
          <AlertBanner variant="error" message={submitError} />
          {failedWithSameKey && canAttempt ? (
            <div>
              <Button
                variant="outline"
                size="sm"
                disabled={submitMutation.isPending}
                onClick={() => submitMutation.mutate(attemptKey)}
              >
                <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Try Again</span>
              </Button>
            </div>
          ) : null}
        </div>
      ) : null}

      {/* Question Runner Form (hidden while viewing a submitted result to prevent duplicate submissions) */}
      {!activeResult ? (
        <form
          onSubmit={(e) => {
            e.preventDefault();
            setConfirmOpen(true);
          }}
          className="space-y-4"
        >
          {detail.questions.map((question) => {
            const selected = answers[question.id] ?? [];
            const isSingle = question.questionType === 'SINGLE_CHOICE';
            return (
              <Card key={question.id}>
                <CardContent className="p-5">
                  <fieldset disabled={!canAttempt || submitMutation.isPending}>
                    <legend className="flex flex-wrap items-center justify-between gap-2 text-sm font-semibold text-charcoal w-full">
                      <span>
                        Question {question.questionOrder} ·{' '}
                        <span className="text-xs font-medium text-charcoal-muted">
                          {isSingle ? 'Single Choice' : 'Multiple Choice'}
                        </span>
                      </span>
                      <StatusPill label={`${question.points} pts`} tone="neutral" />
                    </legend>

                    <div className="mt-2.5">
                      <SafeMarkdown content={question.promptMarkdown} />
                    </div>

                    <div className="mt-4 space-y-2">
                      {question.options.map((opt) => {
                        const inputId = `${baseId}-${question.id}-${opt.id}`;
                        const checked = selected.includes(opt.id);
                        return (
                          <div
                            key={opt.id}
                            className={`flex items-start gap-3 rounded-control border px-3 py-2.5 transition-colors ${
                              checked
                                ? 'border-lavender bg-lavender-tint/50'
                                : 'border-sand-line bg-cream hover:bg-sand-soft'
                            }`}
                          >
                            <input
                              id={inputId}
                              name={`q-${question.id}`}
                              type={isSingle ? 'radio' : 'checkbox'}
                              checked={checked}
                              onChange={() =>
                                isSingle
                                  ? handleSingleSelect(question.id, opt.id)
                                  : handleMultiToggle(question.id, opt.id)
                              }
                              className="mt-0.5 h-4 w-4 shrink-0 accent-lavender-deep"
                            />
                            <label
                              htmlFor={inputId}
                              className="flex-1 cursor-pointer text-sm leading-snug text-charcoal"
                            >
                              {opt.optionText}
                            </label>
                          </div>
                        );
                      })}
                    </div>
                  </fieldset>
                </CardContent>
              </Card>
            );
          })}

          <div className="flex flex-wrap items-center justify-between gap-3 rounded-panel border border-sand-line bg-sand p-4">
            <div className="text-xs text-charcoal-muted">
              <span className="font-mono font-semibold text-charcoal">
                {answeredCount} / {detail.questions.length}
              </span>{' '}
              questions answered
            </div>

            <div className="flex flex-wrap gap-2">
              <Button
                type="submit"
                variant="primary"
                disabled={!canAttempt || submitMutation.isPending || detail.questions.length === 0}
              >
                <Send className="h-3.5 w-3.5" aria-hidden="true" />
                <span>{submitMutation.isPending ? 'Grading...' : 'Submit Quiz Attempt'}</span>
              </Button>
            </div>
          </div>
        </form>
      ) : null}

      {/* Active / Inspected Attempt Result Breakdown */}
      {activeResult ? (
        <Card className="border-sand-strong bg-cream" aria-live="polite">
          <CardHeader className="space-y-4">
            <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
              <div className="space-y-1.5">
                <CardTitle className="text-xl">Quiz Completed</CardTitle>
                <p className="text-sm text-charcoal">
                  {activeResult.effectiveScorePercent === 100
                    ? 'Excellent work! You answered all questions correctly.'
                    : activeResult.effectivePassed
                      ? 'Good job! You passed the quiz.'
                      : 'Review the answers below and try again when you are ready.'}
                </p>
                <p className="text-xs text-charcoal-muted">
                  Submitted {formatDateTime(activeResult.submittedAt ?? activeResult.startedAt)}
                </p>
              </div>

              <div className="flex shrink-0 items-baseline gap-3 rounded-panel border border-sand-line bg-sand-soft px-5 py-3.5">
                <span className="font-display text-3xl font-bold tracking-tight text-charcoal">
                  {activeResult.rawScore} / {activeResult.maxScore}
                </span>
                <span
                  className={`font-display text-lg font-bold ${
                    activeResult.effectivePassed ? 'text-olive' : 'text-terracotta'
                  }`}
                >
                  {activeResult.effectiveScorePercent}%
                </span>
              </div>
            </div>

            {activeResult.nextChapterUnlock ? (
              <div>
                <StatusPill
                  label={
                    activeResult.nextChapterUnlock.unlocked
                      ? 'Next chapter unlocked'
                      : 'Complete both the quiz and coding assessment to unlock the next chapter'
                  }
                  tone={activeResult.nextChapterUnlock.unlocked ? 'lavender' : 'mustard'}
                />
              </div>
            ) : null}
          </CardHeader>

          <CardContent className="space-y-5">
            {activeResult.adjustments.length > 0 ? (
              <div className="rounded-control border border-mustard-deep bg-mustard-tint p-3.5 text-xs text-charcoal">
                <p className="flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
                  <Sparkles className="h-4 w-4" aria-hidden="true" />
                  <span>Admin Score Adjustment Applied</span>
                </p>
                <ul className="mt-2 space-y-1.5">
                  {activeResult.adjustments.map((adj) => (
                    <li key={adj.id} className="border-t border-sand-line/70 pt-1.5 first:border-t-0 first:pt-0">
                      <span className="font-mono font-semibold">
                        {adj.previousScorePercent}% → {adj.newScorePercent}%
                      </span>{' '}
                      · {adj.adjustmentReason} ({formatDateTime(adj.adjustedAt)})
                    </li>
                  ))}
                </ul>
              </div>
            ) : null}

            <div className="overflow-hidden rounded-control border border-sand-line">
              <table className="w-full table-fixed border-collapse text-left text-xs sm:text-sm">
                <thead className="bg-sand-soft">
                  <tr className="border-b border-sand-line text-[11px] font-semibold uppercase tracking-wide text-charcoal-subtle">
                    <th scope="col" className="w-20 px-3 py-2.5 sm:w-24">
                      Question
                    </th>
                    <th scope="col" className="px-3 py-2.5">
                      Your Answer
                    </th>
                    <th scope="col" className="w-32 px-3 py-2.5 sm:w-40">
                      Result
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-sand-line bg-cream">
                  {activeResult.answers.map((ans, idx) => {
                    const q = questionLookup.get(ans.questionId);
                    const labels = ans.selectedOptionIds.map((id) => optionLookup.get(id) ?? id);
                    const isPartial = !ans.fullyCorrect && ans.earnedPoints > 0;
                    return (
                      <tr key={ans.id}>
                        <td className="px-3 py-3 align-top font-semibold text-charcoal">
                          {q ? `Q${q.questionOrder}` : `Q${idx + 1}`}
                        </td>
                        <td className="px-3 py-3 align-top break-words whitespace-normal text-charcoal-muted">
                          {labels.length > 0 ? labels.join(', ') : 'No option selected'}
                        </td>
                        <td className="px-3 py-3 align-top">
                          {ans.fullyCorrect ? (
                            <span className="inline-flex items-center gap-1.5 font-medium text-olive">
                              <CheckCircle2 className="h-4 w-4 shrink-0" aria-hidden="true" />
                              <span>Correct</span>
                            </span>
                          ) : isPartial ? (
                            <span className="inline-flex items-center gap-1.5 font-medium text-mustard-deep">
                              <span>Partially correct</span>
                            </span>
                          ) : (
                            <span className="inline-flex items-center gap-1.5 font-medium text-terracotta">
                              <XCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
                              <span>Incorrect</span>
                            </span>
                          )}
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-sand-line pt-4">
              {canAttempt ? (
                <Button variant="primary" onClick={handleStartRetake} disabled={submitMutation.isPending}>
                  <RotateCcw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Start New Attempt</span>
                </Button>
              ) : (
                <p className="text-xs text-charcoal-muted">
                  Retakes are currently unavailable for this quiz.
                </p>
              )}
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Previous Attempts */}
      <Card>
        <CardHeader>
          <div className="flex items-center gap-2">
            <History className="h-4 w-4 text-charcoal-subtle" aria-hidden="true" />
            <CardTitle>Previous Attempts ({detail.attemptHistory.length})</CardTitle>
          </div>
          <CardDescription>
            Review your previous quiz attempts and scores.
          </CardDescription>
        </CardHeader>
        <CardContent>
          {detail.attemptHistory.length === 0 ? (
            <p className="text-xs text-charcoal-muted">No quiz attempts submitted yet.</p>
          ) : (
            <div className="space-y-2">
              {detail.attemptHistory.map((att: StudentQuizAttemptSummaryResponse) => {
                const isAdjusted =
                  att.adjustedAt !== null ||
                  att.effectiveScorePercent !== att.scorePercent ||
                  att.effectivePassed !== att.passed;
                return (
                  <div
                    key={att.id}
                    className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5"
                  >
                    <div className="space-y-0.5 text-xs">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-semibold text-charcoal">
                          {att.effectiveScorePercent}%
                        </span>
                        <StatusPill
                          label={att.effectivePassed ? 'Passed' : 'Needs Improvement'}
                          tone={att.effectivePassed ? 'success' : 'danger'}
                        />
                        {isAdjusted ? (
                          <StatusPill
                            label={`Updated from ${att.scorePercent}%`}
                            tone="mustard"
                          />
                        ) : null}
                      </div>
                      <p className="text-charcoal-muted">
                        Submitted {formatDateTime(att.submittedAt ?? att.startedAt)} · {att.rawScore} / {att.maxScore} points
                        {att.adjustmentReason ? ` · Note: ${att.adjustmentReason}` : ''}
                      </p>
                    </div>
                    <Button
                      variant="outline"
                      size="sm"
                      onClick={() => setSelectedAttemptId(att.id)}
                    >
                      View Results
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </CardContent>
      </Card>

      <ConfirmDialog
        open={confirmOpen}
        title="Submit Quiz Attempt"
        description={`You have answered ${answeredCount} of ${detail.questions.length} questions. Your submission will be graded server-side and recorded immediately.`}
        confirmLabel="Submit Quiz"
        isSubmitting={submitMutation.isPending}
        onCancel={() => setConfirmOpen(false)}
        onConfirm={() => submitMutation.mutate(attemptKey)}
      />
    </div>
  );
}
