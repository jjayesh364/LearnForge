import { useState } from 'react';
import { Lock } from 'lucide-react';
import { Button } from '../ui/Button';
import { StatusPill } from '../ui/StatusPill';
import type {
  CodingRepairProposalDto,
  ReviewStudioCodingCaseDto,
  ReviewStudioCodingProblemDto,
  SaveFullCodingProblemRequest,
} from '../../types/api';

interface CodingRepairProposalDiffProps {
  current: ReviewStudioCodingProblemDto;
  proposal: CodingRepairProposalDto;
  previewMode: boolean;
  isBusy: boolean;
  onAccept: () => Promise<void>;
  onRefresh?: () => Promise<void>;
  onRebase?: (resolutions?: Record<string, 'CURRENT' | 'PROPOSED'>) => Promise<void>;
  onReject: () => Promise<void>;
}

interface TextFieldDiff {
  key: string;
  label: string;
  before: string;
  after: string;
  multiline?: boolean;
  code?: boolean;
  adminOnly?: boolean;
}

function formatCases(
  cases: Array<
    | Pick<ReviewStudioCodingCaseDto, 'inputData' | 'expectedOutput' | 'weight'>
    | SaveFullCodingProblemRequest['publicTestCases'][number]
  >,
): string {
  if (cases.length === 0) return '(none)';
  return cases
    .map(
      (c, i) =>
        `Case #${i + 1} (weight ${c.weight})\nInput:\n${c.inputData}\nExpected:\n${c.expectedOutput}`,
    )
    .join('\n---\n');
}

export function CodingRepairProposalDiff({
  current,
  proposal,
  previewMode,
  isBusy,
  onAccept,
  onRefresh,
  onRebase,
  onReject,
}: CodingRepairProposalDiffProps) {
  const [showUnchanged, setShowUnchanged] = useState(false);
  const [resolutions, setResolutions] = useState<Record<string, 'CURRENT' | 'PROPOSED'>>({});
  const p = proposal.proposedAssessment;

  const fields: TextFieldDiff[] = [
    { key: 'title', label: 'Title', before: current.title, after: p.title },
    { key: 'difficulty', label: 'Difficulty', before: current.difficulty, after: p.difficulty },
    {
      key: 'passingScorePercent',
      label: 'Passing Score (%)',
      before: String(current.passingScorePercent),
      after: String(p.passingScorePercent),
    },
    {
      key: 'timeLimitMs',
      label: 'Time Limit (ms)',
      before: String(current.timeLimitMs),
      after: String(p.timeLimitMs),
    },
    {
      key: 'memoryLimitMb',
      label: 'Memory Limit (MB)',
      before: String(current.memoryLimitMb),
      after: String(p.memoryLimitMb),
    },
    {
      key: 'problemStatement',
      label: 'Problem Statement',
      before: current.promptMarkdown,
      after: p.promptMarkdown,
      multiline: true,
    },
    {
      key: 'inputFormat',
      label: 'Input Format',
      before: current.inputFormat ?? '',
      after: p.inputFormat ?? '',
      multiline: true,
    },
    {
      key: 'outputFormat',
      label: 'Output Format',
      before: current.outputFormat ?? '',
      after: p.outputFormat ?? '',
      multiline: true,
    },
    {
      key: 'constraintsText',
      label: 'Constraints',
      before: current.constraintsText ?? '',
      after: p.constraintsText ?? '',
      multiline: true,
    },
    {
      key: 'starterCode',
      label: 'Java 21 Starter Code (Main.java)',
      before: current.starterCode ?? '',
      after: p.starterCode,
      code: true,
    },
    {
      key: 'referenceSolution',
      label: 'Admin Reference Solution (Admin-Only)',
      before: current.referenceSolutionCode ?? '',
      after: p.referenceSolutionCode,
      code: true,
      adminOnly: true,
    },
    {
      key: 'publicTestCases',
      label: 'Public Test Cases',
      before: formatCases(current.publicTestCases),
      after: formatCases(p.publicTestCases),
      code: true,
    },
    {
      key: 'hiddenTestCases',
      label: 'Hidden Test Cases (Admin-Only)',
      before: formatCases(current.hiddenTestCases),
      after: formatCases(p.hiddenTestCases),
      code: true,
      adminOnly: true,
    },
  ];

  const visibleFields = fields.filter((f) => {
    if (f.adminOnly && previewMode) return false;
    const isChanged = f.before !== f.after || proposal.changedFields.includes(f.key);
    return showUnchanged || isChanged;
  });

  const isStale =
    proposal.baseUpdatedAt !== current.updatedAt ||
    proposal.status === 'STALE' ||
    proposal.status === 'REBASE_AVAILABLE' ||
    proposal.status === 'CONFLICT_REVIEW_REQUIRED';
  const conflictReport = proposal.conflictReport ?? null;
  const conflicts = conflictReport?.conflictedFields ?? [];
  const hasConflicts = proposal.status === 'CONFLICT_REVIEW_REQUIRED' || conflicts.length > 0;
  const allConflictsResolved = conflicts.every((c) => resolutions[c.field] === 'CURRENT' || resolutions[c.field] === 'PROPOSED');

  return (
    <div className="mt-3 space-y-3 rounded-control border border-sand-strong bg-cream p-3 text-xs">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-bold text-charcoal">Pending Repair Proposal</span>
            <StatusPill label={proposal.status} tone={isStale ? 'mustard' : 'lavender'} />
            <StatusPill label={proposal.source} tone="lavender" />
            <StatusPill label={proposal.correctionScope} tone="mustard" />
          </div>
          <p className="text-charcoal-muted">
            Created {new Date(proposal.createdAt).toLocaleString()} · Changed fields:{' '}
            {proposal.changedFields.join(', ') || 'No semantic changes detected'}
          </p>
        </div>
        <label className="flex cursor-pointer items-center gap-1.5 text-[11px] font-semibold text-charcoal">
          <input
            type="checkbox"
            checked={showUnchanged}
            onChange={(e) => setShowUnchanged(e.target.checked)}
          />
          Show unchanged fields
        </label>
      </div>

      {isStale ? (
        <div className="space-y-2 rounded-control border border-semantic-danger/40 bg-semantic-danger/10 p-2.5 text-charcoal">
          <p className="font-semibold text-semantic-danger">
            {hasConflicts
              ? 'Conflict Review Required: Both the current assessment and this proposal modified one or more fields.'
              : 'Rebase Available: The assessment was updated after this proposal was created, but your proposed changes can be safely rebased.'}
          </p>
          {conflictReport ? (
            <div className="space-y-1 text-[11px] text-charcoal-muted">
              <p>
                Changed since proposal creation:{' '}
                {conflictReport.changedInCurrent.length > 0
                  ? conflictReport.changedInCurrent.join(', ')
                  : 'Metadata/validation only (no content changes)'}
              </p>
              {conflictReport.autoMergedFields.length > 0 ? (
                <p>Safely retained proposed changes: {conflictReport.autoMergedFields.join(', ')}</p>
              ) : null}
              {conflictReport.sameValueFields.length > 0 ? (
                <p>Already matched in current assessment: {conflictReport.sameValueFields.join(', ')}</p>
              ) : null}
            </div>
          ) : null}
          {conflicts.length > 0 ? (
            <div className="space-y-2 pt-1">
              <p className="font-semibold text-charcoal">Review Conflicts</p>
              {conflicts.map((conflict) => (
                <div key={conflict.field} className="rounded border border-semantic-danger/30 bg-cream p-2">
                  <div className="mb-1 flex flex-wrap items-center justify-between gap-2">
                    <span className="font-semibold text-charcoal">{conflict.label}</span>
                    <div className="flex items-center gap-2 text-[11px]">
                      <label className="flex cursor-pointer items-center gap-1">
                        <input
                          type="radio"
                          name={`conflict-${conflict.field}`}
                          checked={resolutions[conflict.field] === 'CURRENT'}
                          onChange={() => setResolutions((prev) => ({ ...prev, [conflict.field]: 'CURRENT' }))}
                        />
                        Keep Current
                      </label>
                      <label className="flex cursor-pointer items-center gap-1">
                        <input
                          type="radio"
                          name={`conflict-${conflict.field}`}
                          checked={resolutions[conflict.field] === 'PROPOSED'}
                          onChange={() => setResolutions((prev) => ({ ...prev, [conflict.field]: 'PROPOSED' }))}
                        />
                        Use Proposed
                      </label>
                    </div>
                  </div>
                  <div className="grid gap-2 md:grid-cols-2">
                    <div className="rounded border border-sand-line bg-sand-soft p-1.5 text-[11px] break-words">
                      <span className="font-mono text-[10px] uppercase text-charcoal-muted">Current: </span>
                      {conflict.currentValue || '(empty)'}
                    </div>
                    <div className="rounded border border-lavender/40 bg-sand-soft p-1.5 text-[11px] break-words">
                      <span className="font-mono text-[10px] uppercase text-lavender-deep">Proposed: </span>
                      {conflict.proposedValue || '(empty)'}
                    </div>
                  </div>
                </div>
              ))}
            </div>
          ) : null}
        </div>
      ) : null}

      {visibleFields.length === 0 ? (
        <p className="text-charcoal-muted">No field differences detected.</p>
      ) : (
        <div className="space-y-2.5">
          {visibleFields.map((field) => {
            const changed = field.before !== field.after || proposal.changedFields.includes(field.key);
            return (
              <div
                key={field.key}
                className={`rounded-control border p-2.5 ${
                  changed ? 'border-lavender/50 bg-sand-soft' : 'border-sand-line bg-cream'
                }`}
              >
                <div className="mb-1.5 flex items-center justify-between gap-2">
                  <span className="flex items-center gap-1.5 font-semibold text-charcoal">
                    {field.adminOnly ? <Lock className="h-3 w-3 text-lavender-deep" aria-hidden="true" /> : null}
                    {field.label}
                  </span>
                  <StatusPill
                    label={changed ? 'Changed' : 'Unchanged'}
                    tone={changed ? 'lavender' : 'neutral'}
                  />
                </div>
                <div className="grid gap-3 md:grid-cols-2">
                  <div className="min-w-0">
                    <p className="mb-1 font-mono text-[10px] font-bold uppercase text-charcoal-muted">
                      Current
                    </p>
                    {field.code ? (
                      <pre className="max-h-96 overflow-auto rounded border border-charcoal/20 bg-charcoal-editor p-2.5 font-mono text-[11px] leading-relaxed text-[#f5f5f4] whitespace-pre">
                        <code>{field.before || '(empty)'}</code>
                      </pre>
                    ) : (
                      <div className="max-h-72 overflow-auto rounded border border-sand-line bg-cream p-2.5 text-xs leading-relaxed text-charcoal whitespace-pre-wrap break-words">
                        {field.before || '(empty)'}
                      </div>
                    )}
                  </div>
                  <div className="min-w-0">
                    <p className="mb-1 font-mono text-[10px] font-bold uppercase text-lavender-deep">
                      Proposed
                    </p>
                    {field.code ? (
                      <pre className="max-h-96 overflow-auto rounded border border-lavender/40 bg-charcoal-editor p-2.5 font-mono text-[11px] leading-relaxed text-[#f5f5f4] whitespace-pre">
                        <code>{field.after || '(empty)'}</code>
                      </pre>
                    ) : (
                      <div className="max-h-72 overflow-auto rounded border border-lavender/40 bg-cream p-2.5 text-xs leading-relaxed text-charcoal whitespace-pre-wrap break-words">
                        {field.after || '(empty)'}
                      </div>
                    )}
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}

      <div className="flex flex-wrap gap-2 pt-1">
        {isStale && onRefresh ? (
          <Button size="sm" variant="secondary" disabled={isBusy} onClick={() => void onRefresh()}>
            Refresh Proposal
          </Button>
        ) : null}
        {isStale && onRebase ? (
          <Button
            size="sm"
            disabled={isBusy || (hasConflicts && !allConflictsResolved)}
            onClick={() => void onRebase(conflicts.length > 0 ? resolutions : undefined)}
          >
            Rebase Proposal
          </Button>
        ) : null}
        {!isStale ? (
          <Button size="sm" disabled={isBusy} onClick={() => void onAccept()}>
            Accept Proposal
          </Button>
        ) : null}
        <Button size="sm" variant="ghost" disabled={isBusy} onClick={() => void onReject()}>
          Reject Proposal
        </Button>
      </div>
    </div>
  );
}
