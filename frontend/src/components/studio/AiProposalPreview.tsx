import { BookOpen, CheckCircle2, Code2, FileText, HelpCircle, Lock } from 'lucide-react';
import { AlertBanner } from '../AlertBanner';
import { StatusPill } from '../ui/StatusPill';
import {
  type ChapterProposalData,
  type CodingProposalData,
  type LessonProposalData,
  type McqProposalData,
  extractProvenanceReferences,
  tryParseJsonObject,
} from './aiReviewHelpers';

export interface AiProposalPreviewProps {
  proposalType: string;
  payloadJson: string;
  sourceTrace?: string | null;
}

export function AiProposalPreview({
  proposalType,
  payloadJson,
  sourceTrace,
}: AiProposalPreviewProps) {
  const provenance = extractProvenanceReferences([sourceTrace]);

  if (proposalType === 'CHAPTER_OUTLINE') {
    const parsed = tryParseJsonObject<ChapterProposalData>(payloadJson);
    if (!parsed.ok) {
      return (
        <AlertBanner
          variant="error"
          title="Unable to render chapter preview"
          message={parsed.error}
        />
      );
    }
    const ch = parsed.data;
    const description = ch.summary || ch.description;
    const objectives = Array.isArray(ch.learningObjectives) ? ch.learningObjectives : [];
    const outline = Array.isArray(ch.outline)
      ? ch.outline
      : Array.isArray(ch.topics)
        ? ch.topics
        : [];

    return (
      <div
        aria-label="Proposal preview"
        className="space-y-3 rounded-card border border-sand-line bg-cream p-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <BookOpen className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
            <h4 className="font-display text-base font-bold text-charcoal">
              {ch.chapterOrder != null ? `Chapter ${ch.chapterOrder}: ` : ''}
              {ch.title || 'Untitled Chapter'}
            </h4>
          </div>
          {provenance.map((ref) => (
            <StatusPill
              key={ref.raw}
              label={ref.label}
              tone={ref.kind === 'SLIDE' ? 'mustard' : 'lavender'}
            />
          ))}
        </div>

        {description ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Description &amp; Scope
            </p>
            <p className="mt-1 text-sm leading-relaxed text-charcoal">{description}</p>
          </div>
        ) : null}

        {objectives.length > 0 ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Learning Objectives ({objectives.length})
            </p>
            <ul className="mt-1.5 list-disc space-y-1 pl-5 text-xs leading-relaxed text-charcoal">
              {objectives.map((obj, idx) => (
                <li key={idx}>{obj}</li>
              ))}
            </ul>
          </div>
        ) : null}

        {outline.length > 0 ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Chapter Outline
            </p>
            <ol className="mt-1.5 list-decimal space-y-1 pl-5 text-xs text-charcoal">
              {outline.map((item, idx) => (
                <li key={idx}>{item}</li>
              ))}
            </ol>
          </div>
        ) : null}
      </div>
    );
  }

  if (proposalType === 'LESSON_OUTLINE') {
    const parsed = tryParseJsonObject<LessonProposalData>(payloadJson);
    if (!parsed.ok) {
      return (
        <AlertBanner
          variant="error"
          title="Unable to render lesson preview"
          message={parsed.error}
        />
      );
    }
    const lesson = parsed.data;
    const objectives = Array.isArray(lesson.learningObjectives) ? lesson.learningObjectives : [];
    const materials = Array.isArray(lesson.suggestedMaterials) ? lesson.suggestedMaterials : [];

    return (
      <div
        aria-label="Proposal preview"
        className="space-y-3 rounded-card border border-sand-line bg-cream p-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <FileText className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
            <h4 className="font-display text-base font-bold text-charcoal">
              {lesson.title || 'Untitled Lesson'}
            </h4>
          </div>
          {provenance.map((ref) => (
            <StatusPill
              key={ref.raw}
              label={ref.label}
              tone={ref.kind === 'SLIDE' ? 'mustard' : 'lavender'}
            />
          ))}
        </div>

        {lesson.contentMarkdown ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Lesson Content
            </p>
            <pre className="mt-1.5 max-h-60 overflow-auto whitespace-pre-wrap rounded-control border border-sand-line bg-sand-soft p-3 font-sans text-xs leading-relaxed text-charcoal">
              {lesson.contentMarkdown}
            </pre>
          </div>
        ) : null}

        {objectives.length > 0 ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Learning Objectives
            </p>
            <ul className="mt-1.5 list-disc space-y-1 pl-5 text-xs text-charcoal">
              {objectives.map((obj, idx) => (
                <li key={idx}>{obj}</li>
              ))}
            </ul>
          </div>
        ) : null}

        <div>
          <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
            Suggested Learning Materials &amp; References ({materials.length})
          </p>
          {materials.length === 0 ? (
            <p className="mt-1 text-xs text-charcoal-muted">No suggested materials attached.</p>
          ) : (
            <ul className="mt-1.5 space-y-2">
              {materials.map((m, idx) => (
                <li
                  key={idx}
                  className="rounded-control border border-sand-line bg-sand-soft p-2.5 text-xs"
                >
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <span className="font-semibold text-charcoal">{m.title || 'Material'}</span>
                    {m.materialType ? <StatusPill label={m.materialType} tone="neutral" /> : null}
                  </div>
                  {m.contentUrl ? (
                    <p className="mt-1 break-all font-mono text-[11px] text-lavender-deep">
                      {m.contentUrl}
                    </p>
                  ) : null}
                  {m.contentText ? (
                    <p className="mt-1 text-charcoal-muted">{m.contentText}</p>
                  ) : null}
                </li>
              ))}
            </ul>
          )}
        </div>
      </div>
    );
  }

  if (proposalType === 'MCQ_QUESTION') {
    const parsed = tryParseJsonObject<McqProposalData>(payloadJson);
    if (!parsed.ok) {
      return (
        <AlertBanner
          variant="error"
          title="Unable to render MCQ preview"
          message={parsed.error}
        />
      );
    }
    const mcq = parsed.data;
    const options = Array.isArray(mcq.options) ? mcq.options : [];
    const isMulti = mcq.questionType === 'MULTIPLE_CHOICE';

    return (
      <div
        aria-label="Proposal preview"
        className="space-y-3 rounded-card border border-sand-line bg-cream p-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <HelpCircle className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
            <h4 className="font-display text-base font-bold text-charcoal">
              {mcq.topicTag ? `${mcq.topicTag} Question` : 'MCQ Proposal'}
            </h4>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            {mcq.questionType ? <StatusPill label={mcq.questionType} tone="charcoal" /> : null}
            {mcq.difficulty ? <StatusPill label={mcq.difficulty} tone="mustard" /> : null}
            {mcq.points != null ? <StatusPill label={`${mcq.points} pts`} tone="neutral" /> : null}
          </div>
        </div>

        <p className="rounded-control border border-sand-line bg-sand-soft p-3 text-sm font-medium leading-relaxed text-charcoal">
          {mcq.promptMarkdown || 'No question prompt specified.'}
        </p>

        <div className="flex flex-wrap items-center gap-2 text-xs text-charcoal-muted">
          <StatusPill
            label={
              mcq.partialCreditEnabled
                ? 'Partial credit: Enabled'
                : isMulti
                  ? 'Partial credit: All-or-nothing'
                  : 'Single-choice exact scoring'
            }
            tone={mcq.partialCreditEnabled ? 'lavender' : 'neutral'}
          />
          {provenance.map((ref) => (
            <StatusPill
              key={ref.raw}
              label={ref.label}
              tone={ref.kind === 'SLIDE' ? 'mustard' : 'lavender'}
            />
          ))}
        </div>

        <div className="space-y-2">
          <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
            Answer Choices ({options.length})
          </p>
          <ul className="space-y-1.5">
            {options.map((opt, idx) => (
              <li
                key={idx}
                className={`flex items-center justify-between gap-2 rounded-control border px-3 py-2 text-xs ${
                  opt.isCorrect
                    ? 'border-olive-border bg-olive-tint text-charcoal'
                    : 'border-sand-line bg-sand-soft text-charcoal-muted'
                }`}
              >
                <span className="font-medium text-charcoal">{opt.optionText || `Option ${idx + 1}`}</span>
                <StatusPill
                  label={opt.isCorrect ? 'Correct Answer' : 'Distractor'}
                  tone={opt.isCorrect ? 'success' : 'neutral'}
                  icon={opt.isCorrect ? <CheckCircle2 className="h-3 w-3" /> : undefined}
                />
              </li>
            ))}
          </ul>
        </div>

        {mcq.explanationMarkdown ? (
          <div className="rounded-control border border-sand-line bg-sand-soft p-3">
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Faculty Explanation
            </p>
            <p className="mt-1 text-xs leading-relaxed text-charcoal">
              {mcq.explanationMarkdown}
            </p>
          </div>
        ) : null}
      </div>
    );
  }

  if (proposalType === 'CODING_PROBLEM') {
    const parsed = tryParseJsonObject<CodingProposalData>(payloadJson);
    if (!parsed.ok) {
      return (
        <AlertBanner
          variant="error"
          title="Unable to render coding problem preview"
          message={parsed.error}
        />
      );
    }
    const coding = parsed.data;
    const publicCases = Array.isArray(coding.publicTestCases) ? coding.publicTestCases : [];
    const hiddenCount = Array.isArray(coding.hiddenTestCases) ? coding.hiddenTestCases.length : 0;

    return (
      <div
        aria-label="Proposal preview"
        className="space-y-3 rounded-card border border-sand-line bg-cream p-4"
      >
        <div className="flex flex-wrap items-center justify-between gap-2">
          <div className="flex items-center gap-2">
            <Code2 className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
            <h4 className="font-display text-base font-bold text-charcoal">
              {coding.title || 'Java 21 Coding Assessment'}
            </h4>
          </div>
          <div className="flex flex-wrap items-center gap-1.5">
            {coding.passingScorePercent != null ? (
              <StatusPill label={`Pass >= ${coding.passingScorePercent}%`} tone="mustard" />
            ) : null}
            {coding.timeLimitMs != null ? (
              <StatusPill label={`${coding.timeLimitMs} ms`} tone="neutral" />
            ) : null}
            {coding.memoryLimitMb != null ? (
              <StatusPill label={`${coding.memoryLimitMb} MB`} tone="neutral" />
            ) : null}
            {provenance.map((ref) => (
              <StatusPill
                key={ref.raw}
                label={ref.label}
                tone={ref.kind === 'SLIDE' ? 'mustard' : 'lavender'}
              />
            ))}
          </div>
        </div>

        {coding.promptMarkdown ? (
          <div>
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Problem Statement
            </p>
            <p className="mt-1 whitespace-pre-wrap text-xs leading-relaxed text-charcoal">
              {coding.promptMarkdown}
            </p>
          </div>
        ) : null}

        {(coding.constraints || coding.inputFormat || coding.outputFormat) ? (
          <div className="grid gap-2 md:grid-cols-3">
            {coding.inputFormat ? (
              <div className="rounded-control border border-sand-line bg-sand-soft p-2.5 text-xs">
                <p className="font-mono text-[10px] font-bold uppercase text-charcoal-muted">Input Format</p>
                <p className="mt-1 text-charcoal">{coding.inputFormat}</p>
              </div>
            ) : null}
            {coding.outputFormat ? (
              <div className="rounded-control border border-sand-line bg-sand-soft p-2.5 text-xs">
                <p className="font-mono text-[10px] font-bold uppercase text-charcoal-muted">Output Format</p>
                <p className="mt-1 text-charcoal">{coding.outputFormat}</p>
              </div>
            ) : null}
            {coding.constraints ? (
              <div className="rounded-control border border-sand-line bg-sand-soft p-2.5 text-xs">
                <p className="font-mono text-[10px] font-bold uppercase text-charcoal-muted">Constraints</p>
                <p className="mt-1 font-mono text-[11px] text-charcoal">{coding.constraints}</p>
              </div>
            ) : null}
          </div>
        ) : null}

        {coding.starterCode ? (
          <div className="overflow-hidden rounded-control border border-charcoal bg-charcoal-editor text-[#f5f5f4]">
            <div className="flex items-center justify-between border-b border-white/10 px-3 py-1.5 text-[11px] font-mono">
              <span className="font-semibold text-mustard">Java 21 Starter Code</span>
              <span className="text-cream/70">UTF-8</span>
            </div>
            <pre className="max-h-60 overflow-auto p-3 font-mono text-xs leading-relaxed text-[#f5f5f4]">
              <code>{coding.starterCode}</code>
            </pre>
          </div>
        ) : null}

        <div className="grid gap-3 lg:grid-cols-2">
          <div className="space-y-2 rounded-control border border-sand-line bg-sand-soft p-3">
            <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
              Public Test Cases ({publicCases.length})
            </p>
            {publicCases.length === 0 ? (
              <p className="text-xs text-charcoal-muted">No public sample cases included.</p>
            ) : (
              <div className="space-y-2">
                {publicCases.map((tc, idx) => (
                  <div
                    key={idx}
                    className="rounded-control border border-sand-line bg-cream p-2 font-mono text-[11px] text-charcoal"
                  >
                    <p className="font-bold text-lavender-deep">
                      Public Case #{idx + 1} (weight {tc.weight ?? 1})
                    </p>
                    <p className="mt-1">Input: {tc.inputData ?? ''}</p>
                    <p>Expected: {tc.expectedOutput ?? ''}</p>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="flex flex-col justify-between rounded-control border border-lavender-border bg-lavender-tint p-3">
            <div className="flex items-start gap-2">
              <Lock className="mt-0.5 h-4 w-4 shrink-0 text-lavender-deep" aria-hidden="true" />
              <div>
                <p className="font-mono text-[11px] font-bold uppercase text-lavender-deep">
                  Hidden Evaluation Suite
                </p>
                <p className="mt-1 text-sm font-bold text-charcoal">
                  {hiddenCount} hidden test case{hiddenCount === 1 ? '' : 's'}
                </p>
                <p className="mt-1 text-xs text-charcoal-muted">
                  Hidden test case inputs and expected outputs are redacted from the visual preview to preserve grading integrity.
                </p>
              </div>
            </div>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div
      aria-label="Proposal preview"
      className="rounded-card border border-sand-line bg-cream p-3"
    >
      <p className="font-mono text-xs font-semibold text-charcoal">{proposalType}</p>
      <pre className="mt-2 overflow-auto font-mono text-xs text-charcoal-muted">{payloadJson}</pre>
    </div>
  );
}
