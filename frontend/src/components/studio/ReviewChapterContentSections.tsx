import { useEffect, useRef, useState } from 'react';
import {
  BookOpen,
  CheckCircle2,
  Code2,
  Edit3,
  Eye,
  EyeOff,
  FileText,
  Lock,
  Play,
  Plus,
  RefreshCw,
  Save,
  Trash2,
} from 'lucide-react';
import { AlertBanner } from '../AlertBanner';
import { ConfirmDialog } from '../ConfirmDialog';
import { CodingRepairProposalDiff } from './CodingRepairProposalDiff';
import { formatFriendlyValidationSummary } from '../../lib/safeContent';
import { SafeMarkdown } from '../student/SafeMarkdown';
import { formatCodingProse } from '../../utils/codingTextFormatter';
import { Button } from '../ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { StatusPill } from '../ui/StatusPill';
import { courseStudioService } from '../../services/courseStudioService';
import type {
  CodingValidationStatusResponse,
  QuestionResponse,
  ReviewStudioAssessmentDto,
  ReviewStudioChapterDto,
  ReviewStudioLessonDto,
  ReviewStudioMaterialDto,
  CodingRepairProposalDto,
  CodingAssessmentRevisionDto,
  SaveFullMcqQuestionRequest,
  SaveMaterialMetadataRequest,
  UpdateAssessmentReviewRequest,
  UpdateLessonReviewRequest,
} from '../../types/api';

function reviewTone(status: string) {
  if (status === 'APPROVED') return 'success' as const;
  if (status === 'REVIEWED') return 'lavender' as const;
  if (status === 'CHANGES_REQUIRED') return 'danger' as const;
  return 'mustard' as const;
}

function validationTone(status: string) {
  if (status === 'VALID' || status === 'NOT_REQUIRED') return 'success' as const;
  if (status === 'INVALID') return 'danger' as const;
  if (status === 'QUEUED') return 'lavender' as const;
  return 'mustard' as const;
}

function formatReviewLabel(status: string): string {
  switch (status) {
    case 'APPROVED':
      return 'Approved';
    case 'REVIEWED':
      return 'Reviewed';
    case 'CHANGES_REQUIRED':
      return 'Changes Required';
    default:
      return 'Pending Review';
  }
}

interface ReviewChapterContentSectionsProps {
  chapter: ReviewStudioChapterDto;
  isBusy: boolean;
  onSaveLesson: (lessonId: string, payload: UpdateLessonReviewRequest) => Promise<void>;
  onAddMaterial: (lessonId: string, payload: SaveMaterialMetadataRequest) => Promise<void>;
  onUpdateMaterial: (materialId: string, payload: SaveMaterialMetadataRequest) => Promise<void>;
  onDeleteMaterial: (materialId: string) => Promise<void>;
  onSaveAssessmentReview: (assessmentId: string, payload: UpdateAssessmentReviewRequest) => Promise<void>;
  onSaveMcqQuestion: (questionId: string, payload: SaveFullMcqQuestionRequest) => Promise<void>;
  onCreateMcqQuestion: (assessmentId: string, payload: SaveFullMcqQuestionRequest) => Promise<void>;
  onDeleteMcqQuestion: (questionId: string) => Promise<void>;
  onValidateCodingProblem: (problemId: string) => Promise<CodingValidationStatusResponse>;
  onRefreshCodingValidation?: (problemId: string) => Promise<void>;
  onRepairApplied?: () => Promise<void>;
}

const OPTION_LETTERS = ['A', 'B', 'C', 'D'] as const;

function LessonReviewCard({
  lesson,
  isBusy,
  onSaveLesson,
  onAddMaterial,
  onUpdateMaterial,
  onDeleteMaterial,
}: {
  lesson: ReviewStudioLessonDto;
  isBusy: boolean;
  onSaveLesson: (lessonId: string, payload: UpdateLessonReviewRequest) => Promise<void>;
  onAddMaterial: (lessonId: string, payload: SaveMaterialMetadataRequest) => Promise<void>;
  onUpdateMaterial: (materialId: string, payload: SaveMaterialMetadataRequest) => Promise<void>;
  onDeleteMaterial: (materialId: string) => Promise<void>;
}) {
  const [expanded, setExpanded] = useState(lesson.lessonOrder === 1);
  const [editing, setEditing] = useState(false);
  const [title, setTitle] = useState(lesson.title);
  const [markdown, setMarkdown] = useState(lesson.contentMarkdown);
  const [objectivesText, setObjectivesText] = useState((lesson.learningObjectives ?? []).join('\n'));
  const [notes, setNotes] = useState(lesson.reviewNotes ?? '');

  // Material add/edit state
  const [addingMaterial, setAddingMaterial] = useState(false);
  const [editingMaterialId, setEditingMaterialId] = useState<string | null>(null);
  const [matType, setMatType] = useState('DOCUMENT');
  const [matTitle, setMatTitle] = useState('');
  const [matUrl, setMatUrl] = useState('');
  const [matText, setMatText] = useState('');
  const [matSourceFile, setMatSourceFile] = useState('');
  const [matSourceRef, setMatSourceRef] = useState('');
  const [matVerification, setMatVerification] = useState<'VERIFIED' | 'UNVERIFIED' | 'NEEDS_REVIEW'>('VERIFIED');
  const [previewMaterial, setPreviewMaterial] = useState<ReviewStudioMaterialDto | null>(null);

  useEffect(() => {
    setTitle(lesson.title);
    setMarkdown(lesson.contentMarkdown);
    setObjectivesText((lesson.learningObjectives ?? []).join('\n'));
    setNotes(lesson.reviewNotes ?? '');
  }, [lesson.id, lesson.updatedAt]);

  const parsedObjectives = objectivesText
    .split('\n')
    .map((s) => s.trim())
    .filter(Boolean);

  const openEditMaterial = (m: ReviewStudioMaterialDto) => {
    setEditingMaterialId(m.id);
    setAddingMaterial(false);
    setMatType(m.materialType);
    setMatTitle(m.title);
    setMatUrl(m.contentUrl ?? '');
    setMatText(m.contentText ?? '');
    setMatSourceFile(m.sourceFilename ?? '');
    setMatSourceRef(m.sourceReference ?? '');
    setMatVerification(m.verificationStatus);
  };

  const resetMaterialForm = () => {
    setAddingMaterial(false);
    setEditingMaterialId(null);
    setMatType('DOCUMENT');
    setMatTitle('');
    setMatUrl('');
    setMatText('');
    setMatSourceFile('');
    setMatSourceRef('');
    setMatVerification('VERIFIED');
  };

  return (
    <div className="rounded-card border border-sand-line bg-cream p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <button
          type="button"
          onClick={() => setExpanded((prev) => !prev)}
          className="flex items-center gap-2 text-left"
        >
          <BookOpen className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
          <span className="font-mono text-xs font-bold text-charcoal-muted">L{lesson.lessonOrder}</span>
          <h4 className="font-display text-base font-bold text-charcoal">{lesson.title}</h4>
        </button>
        <div className="flex flex-wrap items-center gap-2">
          <StatusPill label={formatReviewLabel(lesson.reviewStatus)} tone={reviewTone(lesson.reviewStatus)} />
          <Button size="sm" variant="ghost" onClick={() => setExpanded((prev) => !prev)}>
            {expanded ? 'Collapse' : 'Expand'}
          </Button>
          <Button
            size="sm"
            variant="outline"
            onClick={() => {
              setExpanded(true);
              setEditing((prev) => !prev);
            }}
          >
            {editing ? <Eye className="h-3.5 w-3.5" aria-hidden="true" /> : <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />}
            {editing ? 'Preview' : 'Edit Lesson'}
          </Button>
          {lesson.reviewStatus !== 'APPROVED' ? (
            <Button
              size="sm"
              disabled={isBusy}
              onClick={() =>
                void onSaveLesson(lesson.id, {
                  title,
                  contentMarkdown: markdown,
                  learningObjectives: parsedObjectives,
                  reviewStatus: 'APPROVED',
                  reviewNotes: notes.trim() || undefined,
                })
              }
            >
              <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
              Approve Lesson
            </Button>
          ) : null}
        </div>
      </div>

      {expanded ? (
        <div className="mt-4 space-y-4 border-t border-sand-line pt-4">
          {editing ? (
            <div className="space-y-3 rounded-card border border-sand-strong bg-sand-soft p-3.5">
              <div>
                <label htmlFor={`lesson-title-${lesson.id}`} className="block text-xs font-semibold text-charcoal">
                  Lesson Title
                </label>
                <input
                  id={`lesson-title-${lesson.id}`}
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                />
              </div>
              <div>
                <label htmlFor={`lesson-obj-${lesson.id}`} className="block text-xs font-semibold text-charcoal">
                  Learning Objectives (one per line)
                </label>
                <textarea
                  id={`lesson-obj-${lesson.id}`}
                  rows={2}
                  value={objectivesText}
                  onChange={(e) => setObjectivesText(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs text-charcoal"
                />
              </div>
              <div>
                <label htmlFor={`lesson-md-${lesson.id}`} className="block text-xs font-semibold text-charcoal">
                  Lesson Content (Markdown &amp; Java 21 Code Examples)
                </label>
                <textarea
                  id={`lesson-md-${lesson.id}`}
                  rows={8}
                  value={markdown}
                  onChange={(e) => setMarkdown(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 font-mono text-xs text-charcoal"
                />
              </div>
              <div>
                <label htmlFor={`lesson-notes-${lesson.id}`} className="block text-xs font-semibold text-charcoal">
                  Reviewer Notes (Optional)
                </label>
                <input
                  id={`lesson-notes-${lesson.id}`}
                  value={notes}
                  onChange={(e) => setNotes(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs text-charcoal"
                />
              </div>
              <div className="flex flex-wrap gap-2">
                <Button
                  size="sm"
                  disabled={isBusy}
                  onClick={async () => {
                    await onSaveLesson(lesson.id, {
                      title,
                      contentMarkdown: markdown,
                      learningObjectives: parsedObjectives,
                      reviewStatus: 'APPROVED',
                      reviewNotes: notes.trim() || undefined,
                    });
                    setEditing(false);
                  }}
                >
                  <Save className="h-3.5 w-3.5" aria-hidden="true" />
                  Save &amp; Approve Lesson
                </Button>
                <Button
                  size="sm"
                  variant="secondary"
                  disabled={isBusy}
                  onClick={async () => {
                    await onSaveLesson(lesson.id, {
                      title,
                      contentMarkdown: markdown,
                      learningObjectives: parsedObjectives,
                      reviewStatus: lesson.reviewStatus,
                      reviewNotes: notes.trim() || undefined,
                    });
                    setEditing(false);
                  }}
                >
                  Save Changes
                </Button>
              </div>
            </div>
          ) : (
            <div className="space-y-3">
              {lesson.learningObjectives.length > 0 ? (
                <div>
                  <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
                    Learning Objectives
                  </p>
                  <ul className="mt-1 list-disc space-y-0.5 pl-5 text-xs text-charcoal">
                    {lesson.learningObjectives.map((obj, idx) => (
                      <li key={idx}>{obj}</li>
                    ))}
                  </ul>
                </div>
              ) : null}
              <SafeMarkdown content={lesson.contentMarkdown} />
            </div>
          )}

          {/* Section 2 (within lesson): Learning Materials */}
          <div className="space-y-2.5 rounded-card border border-sand-line bg-sand-soft p-3.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="font-mono text-[11px] font-bold uppercase tracking-wider text-charcoal-muted">
                Section 2 · Learning Materials ({lesson.materials.length})
              </p>
              <Button
                size="sm"
                variant="outline"
                onClick={() => {
                  resetMaterialForm();
                  setAddingMaterial(true);
                }}
              >
                <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                Add Material Reference
              </Button>
            </div>

            {lesson.materials.length === 0 ? (
              <p className="text-xs text-charcoal-muted">No learning materials linked to this lesson yet.</p>
            ) : (
              <div className="space-y-2">
                {lesson.materials.map((m) => (
                  <div
                    key={m.id}
                    className="flex flex-wrap items-start justify-between gap-2 rounded-control border border-sand-line bg-cream px-3 py-2 text-xs"
                  >
                    <div className="space-y-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <FileText className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                        <span className="font-semibold text-charcoal">{m.title}</span>
                        <StatusPill label={m.materialType} tone="charcoal" />
                        <StatusPill
                          label={m.verificationStatus}
                          tone={
                            m.verificationStatus === 'VERIFIED'
                              ? 'success'
                              : m.verificationStatus === 'NEEDS_REVIEW'
                                ? 'mustard'
                                : 'neutral'
                          }
                        />
                      </div>
                      <p className="font-mono text-[11px] text-charcoal-muted">
                        {m.sourceFilename ? `File: ${m.sourceFilename}` : ''}
                        {m.sourceReference ? ` · ${m.sourceReference}` : ''}
                        {m.contentUrl ? ` · URL: ${m.contentUrl}` : ''}
                      </p>
                    </div>
                    <div className="flex items-center gap-1.5">
                      <Button
                        size="sm"
                        variant="ghost"
                        onClick={() => setPreviewMaterial(previewMaterial?.id === m.id ? null : m)}
                      >
                        <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                        Preview
                      </Button>
                      <Button size="sm" variant="ghost" onClick={() => openEditMaterial(m)}>
                        Edit
                      </Button>
                      <Button
                        size="sm"
                        variant="ghost"
                        disabled={isBusy}
                        onClick={() => void onDeleteMaterial(m.id)}
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        Remove
                      </Button>
                    </div>
                  </div>
                ))}
              </div>
            )}

            {previewMaterial ? (
              <div className="rounded-control border border-lavender/30 bg-cream p-3 text-xs">
                <p className="font-semibold text-charcoal">{previewMaterial.title}</p>
                {previewMaterial.contentUrl ? (
                  <p className="mt-1 font-mono text-lavender-deep">{previewMaterial.contentUrl}</p>
                ) : null}
                {previewMaterial.contentText ? (
                  <p className="mt-1 text-charcoal">{previewMaterial.contentText}</p>
                ) : null}
              </div>
            ) : null}

            {addingMaterial || editingMaterialId ? (
              <div className="space-y-2.5 rounded-control border border-sand-strong bg-cream p-3">
                <p className="text-xs font-bold text-charcoal">
                  {editingMaterialId ? 'Edit Learning Material Metadata' : 'Add Learning Material Reference'}
                </p>
                <div className="grid gap-2.5 sm:grid-cols-3">
                  <div>
                    <label htmlFor={`mat-title-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Material Title
                    </label>
                    <input
                      id={`mat-title-${lesson.id}`}
                      value={matTitle}
                      onChange={(e) => setMatTitle(e.target.value)}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    />
                  </div>
                  <div>
                    <label htmlFor={`mat-type-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Source Type
                    </label>
                    <select
                      id={`mat-type-${lesson.id}`}
                      value={matType}
                      onChange={(e) => setMatType(e.target.value)}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    >
                      <option value="DOCUMENT">DOCUMENT</option>
                      <option value="SLIDES">SLIDES</option>
                      <option value="REFERENCE_LINK">REFERENCE_LINK</option>
                      <option value="CODE_SAMPLE">CODE_SAMPLE</option>
                      <option value="VIDEO_LINK">VIDEO_LINK</option>
                    </select>
                  </div>
                  <div>
                    <label htmlFor={`mat-ver-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Verification Status
                    </label>
                    <select
                      id={`mat-ver-${lesson.id}`}
                      value={matVerification}
                      onChange={(e) =>
                        setMatVerification(e.target.value as 'VERIFIED' | 'UNVERIFIED' | 'NEEDS_REVIEW')
                      }
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    >
                      <option value="VERIFIED">VERIFIED</option>
                      <option value="NEEDS_REVIEW">NEEDS_REVIEW</option>
                      <option value="UNVERIFIED">UNVERIFIED</option>
                    </select>
                  </div>
                </div>
                <div className="grid gap-2.5 sm:grid-cols-3">
                  <div>
                    <label htmlFor={`mat-file-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Uploaded Filename (Optional)
                    </label>
                    <input
                      id={`mat-file-${lesson.id}`}
                      value={matSourceFile}
                      onChange={(e) => setMatSourceFile(e.target.value)}
                      placeholder="e.g. Lecture1.pptx"
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    />
                  </div>
                  <div>
                    <label htmlFor={`mat-ref-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Page / Slide Reference
                    </label>
                    <input
                      id={`mat-ref-${lesson.id}`}
                      value={matSourceRef}
                      onChange={(e) => setMatSourceRef(e.target.value)}
                      placeholder="e.g. Slide 4"
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    />
                  </div>
                  <div>
                    <label htmlFor={`mat-url-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                      Source URL (Optional)
                    </label>
                    <input
                      id={`mat-url-${lesson.id}`}
                      value={matUrl}
                      onChange={(e) => setMatUrl(e.target.value)}
                      placeholder="https://docs.oracle.com/..."
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                    />
                  </div>
                </div>
                <div>
                  <label htmlFor={`mat-text-${lesson.id}`} className="block text-[11px] font-semibold text-charcoal">
                    Reference Summary / Notes
                  </label>
                  <textarea
                    id={`mat-text-${lesson.id}`}
                    rows={2}
                    value={matText}
                    onChange={(e) => setMatText(e.target.value)}
                    className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1 text-xs"
                  />
                </div>
                <div className="flex gap-2">
                  <Button
                    size="sm"
                    disabled={isBusy}
                    onClick={async () => {
                      const payload: SaveMaterialMetadataRequest = {
                        materialType: matType,
                        title: matTitle,
                        contentUrl: matUrl.trim() || null,
                        contentText: matText.trim() || null,
                        sourceFilename: matSourceFile.trim() || null,
                        sourceReference: matSourceRef.trim() || null,
                        verificationStatus: matVerification,
                      };
                      if (editingMaterialId) {
                        await onUpdateMaterial(editingMaterialId, payload);
                      } else {
                        await onAddMaterial(lesson.id, payload);
                      }
                      resetMaterialForm();
                    }}
                  >
                    Save Material
                  </Button>
                  <Button size="sm" variant="ghost" onClick={resetMaterialForm}>
                    Cancel
                  </Button>
                </div>
              </div>
            ) : null}
          </div>
        </div>
      ) : null}
    </div>
  );
}

function McqQuestionCard({
  question,
  index,
  isBusy,
  onSave,
  onDelete,
}: {
  question: QuestionResponse;
  index: number;
  isBusy: boolean;
  onSave: (questionId: string, payload: SaveFullMcqQuestionRequest) => Promise<void>;
  onDelete: (questionId: string) => Promise<void>;
}) {
  const [editing, setEditing] = useState(false);
  const [prompt, setPrompt] = useState(question.promptMarkdown);
  const [explanation, setExplanation] = useState(
    (question.explanationMarkdown ?? '').replace(/^\[(EASY|MEDIUM|HARD)\]\s*/i, ''),
  );
  const [difficulty, setDifficulty] = useState(() => {
    const m = (question.explanationMarkdown ?? '').match(/^\[(EASY|MEDIUM|HARD)\]/i);
    return m ? m[1].toUpperCase() : 'MEDIUM';
  });
  const [options, setOptions] = useState<string[]>(() =>
    OPTION_LETTERS.map((_, idx) => question.options[idx]?.optionText ?? ''),
  );
  const [correctIndex, setCorrectIndex] = useState<number>(() => {
    const idx = question.options.findIndex((o) => o.isCorrect);
    return idx >= 0 && idx < 4 ? idx : 0;
  });

  useEffect(() => {
    setPrompt(question.promptMarkdown);
    setExplanation((question.explanationMarkdown ?? '').replace(/^\[(EASY|MEDIUM|HARD)\]\s*/i, ''));
    const m = (question.explanationMarkdown ?? '').match(/^\[(EASY|MEDIUM|HARD)\]/i);
    setDifficulty(m ? m[1].toUpperCase() : 'MEDIUM');
    setOptions(OPTION_LETTERS.map((_, idx) => question.options[idx]?.optionText ?? ''));
    const idx = question.options.findIndex((o) => o.isCorrect);
    setCorrectIndex(idx >= 0 && idx < 4 ? idx : 0);
  }, [question.id, question.updatedAt]);

  return (
    <div className="rounded-card border border-sand-line bg-cream p-3.5 text-sm">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <p className="font-semibold text-charcoal">
          <span className="mr-2 font-mono text-xs text-lavender-deep">Q{index + 1}.</span>
          {question.promptMarkdown}
        </p>
        <div className="flex items-center gap-1.5">
          <StatusPill label={difficulty} tone="charcoal" />
          <Button size="sm" variant="ghost" onClick={() => setEditing((prev) => !prev)}>
            {editing ? 'Cancel' : 'Edit'}
          </Button>
          <Button size="sm" variant="ghost" disabled={isBusy} onClick={() => void onDelete(question.id)}>
            <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
          </Button>
        </div>
      </div>

      {editing ? (
        <div className="mt-3 space-y-3 rounded-control border border-sand-strong bg-sand-soft p-3">
          <div>
            <label htmlFor={`q-prompt-${question.id}`} className="block text-xs font-semibold text-charcoal">
              Question Text
            </label>
            <textarea
              id={`q-prompt-${question.id}`}
              rows={2}
              value={prompt}
              onChange={(e) => setPrompt(e.target.value)}
              className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
            />
          </div>
          <div className="grid gap-2 sm:grid-cols-2">
            {OPTION_LETTERS.map((letter, idx) => (
              <div key={letter} className="rounded-control border border-sand-line bg-cream p-2">
                <div className="flex items-center justify-between gap-2">
                  <label htmlFor={`q-${question.id}-opt-${letter}`} className="text-[11px] font-bold text-charcoal">
                    Option {letter}
                  </label>
                  <label className="flex items-center gap-1 text-[11px] font-semibold text-semantic-success">
                    <input
                      type="radio"
                      name={`correct-${question.id}`}
                      checked={correctIndex === idx}
                      onChange={() => setCorrectIndex(idx)}
                    />
                    Correct
                  </label>
                </div>
                <input
                  id={`q-${question.id}-opt-${letter}`}
                  value={options[idx] ?? ''}
                  onChange={(e) =>
                    setOptions((prev) => prev.map((v, oIdx) => (oIdx === idx ? e.target.value : v)))
                  }
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2 py-1 text-xs"
                />
              </div>
            ))}
          </div>
          <div className="grid gap-2 sm:grid-cols-3">
            <div className="sm:col-span-2">
              <label htmlFor={`q-exp-${question.id}`} className="block text-xs font-semibold text-charcoal">
                Explanation of Correct Answer
              </label>
              <input
                id={`q-exp-${question.id}`}
                value={explanation}
                onChange={(e) => setExplanation(e.target.value)}
                className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
              />
            </div>
            <div>
              <label htmlFor={`q-diff-${question.id}`} className="block text-xs font-semibold text-charcoal">
                Difficulty
              </label>
              <select
                id={`q-diff-${question.id}`}
                value={difficulty}
                onChange={(e) => setDifficulty(e.target.value)}
                className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
              >
                <option value="EASY">EASY</option>
                <option value="MEDIUM">MEDIUM</option>
                <option value="HARD">HARD</option>
              </select>
            </div>
          </div>
          <Button
            size="sm"
            disabled={isBusy}
            onClick={async () => {
              await onSave(question.id, {
                promptMarkdown: prompt,
                explanationMarkdown: explanation,
                difficulty,
                points: question.points || 10,
                isActive: true,
                options: OPTION_LETTERS.map((_, idx) => ({
                  optionText: options[idx] ?? '',
                  isCorrect: idx === correctIndex,
                })),
              });
              setEditing(false);
            }}
          >
            <Save className="h-3.5 w-3.5" aria-hidden="true" />
            Save Question
          </Button>
        </div>
      ) : (
        <div className="mt-2.5 space-y-1.5">
          <ul className="grid gap-1.5 sm:grid-cols-2">
            {question.options.map((opt, oIdx) => (
              <li
                key={opt.id}
                className={`rounded-control border px-2.5 py-1.5 text-xs ${
                  opt.isCorrect
                    ? 'border-semantic-success/40 bg-semantic-success/10 font-semibold text-charcoal'
                    : 'border-sand-line bg-sand-soft text-charcoal'
                }`}
              >
                <span className="mr-1.5 font-mono font-bold">{OPTION_LETTERS[oIdx] ?? oIdx + 1}.</span>
                {opt.optionText}
                {opt.isCorrect ? ' (Correct)' : ''}
              </li>
            ))}
          </ul>
          {question.explanationMarkdown ? (
            <p className="text-xs text-charcoal-muted">
              <strong className="text-charcoal">Explanation:</strong> {question.explanationMarkdown}
            </p>
          ) : null}
        </div>
      )}
    </div>
  );
}

export function ReviewChapterContentSections({
  chapter,
  isBusy,
  onSaveLesson,
  onAddMaterial,
  onUpdateMaterial,
  onDeleteMaterial,
  onSaveAssessmentReview,
  onSaveMcqQuestion,
  onCreateMcqQuestion,
  onDeleteMcqQuestion,
  onValidateCodingProblem,
  onRefreshCodingValidation,
  onRepairApplied,
}: ReviewChapterContentSectionsProps) {
  const quiz: ReviewStudioAssessmentDto | undefined = chapter.assessments.find(
    (a) => a.assessmentType === 'QUIZ' && a.isActive,
  );
  const codingAssessment: ReviewStudioAssessmentDto | undefined = chapter.assessments.find(
    (a) => a.assessmentType === 'CODING' && a.isActive,
  );

  // Quiz student preview & add question form
  const [quizStudentPreview, setQuizStudentPreview] = useState(false);
  const [previewSelectedById, setPreviewSelectedById] = useState<Record<string, string>>({});
  const [addingQuestion, setAddingQuestion] = useState(false);
  const [newQPrompt, setNewQPrompt] = useState('');
  const [newQExplanation, setNewQExplanation] = useState('');
  const [newQDifficulty, setNewQDifficulty] = useState('MEDIUM');
  const [newQOptions, setNewQOptions] = useState(['', '', '', '']);
  const [newQCorrectIdx, setNewQCorrectIdx] = useState(0);

  // Coding assessment review/edit & hidden test inspection
  const cp = codingAssessment?.codingProblem ?? null;
  const [revealHiddenCases, setRevealHiddenCases] = useState(false);
  const [editingCoding, setEditingCoding] = useState(false);
  const [codingPreviewMode, setCodingPreviewMode] = useState(false);
  const [cpTitle, setCpTitle] = useState(cp?.title ?? '');
  const [cpPrompt, setCpPrompt] = useState(cp?.promptMarkdown ?? '');
  const [cpInputFmt, setCpInputFmt] = useState(cp?.inputFormat ?? '');
  const [cpOutputFmt, setCpOutputFmt] = useState(cp?.outputFormat ?? '');
  const [cpConstraints, setCpConstraints] = useState(cp?.constraintsText ?? '');
  const [cpDifficulty, setCpDifficulty] = useState(cp?.difficulty ?? 'MEDIUM');
  const [cpStarter, setCpStarter] = useState(cp?.starterCode ?? '');
  const [cpRefSolution, setCpRefSolution] = useState(cp?.referenceSolutionCode ?? '');
  const [cpPassing, setCpPassing] = useState(cp?.passingScorePercent ?? 70);
  const [cpTimeLimitMs, setCpTimeLimitMs] = useState(cp?.timeLimitMs ?? 2000);
  const [cpMemoryLimitMb, setCpMemoryLimitMb] = useState(cp?.memoryLimitMb ?? 256);
  const [cpPublicCases, setCpPublicCases] = useState(cp?.publicTestCases ?? []);
  const [cpHiddenCases, setCpHiddenCases] = useState(cp?.hiddenTestCases ?? []);
  const [repairProposal, setRepairProposal] = useState<CodingRepairProposalDto | null>(null);
  const [repairNotice, setRepairNotice] = useState<string | null>(null);
  const [repairError, setRepairError] = useState<string | null>(null);
  const [repairBusy, setRepairBusy] = useState(false);
  const [revisionHistoryOpen, setRevisionHistoryOpen] = useState(false);
  const [revisions, setRevisions] = useState<CodingAssessmentRevisionDto[]>([]);
  const [selectedRevision, setSelectedRevision] = useState<CodingAssessmentRevisionDto | null>(null);
  const [restoreRevision, setRestoreRevision] = useState<CodingAssessmentRevisionDto | null>(null);
  const lastProposalSyncKeyRef = useRef<string | null>(null);

  useEffect(() => {
    setRevealHiddenCases(false);
    setEditingCoding(false);
    setCodingPreviewMode(false);
    setQuizStudentPreview(false);
    setAddingQuestion(false);
    setRepairProposal(null);
    setRepairNotice(null);
    setRepairError(null);
    setRevisionHistoryOpen(false);
    setRevisions([]);
    setSelectedRevision(null);
    setRestoreRevision(null);
    lastProposalSyncKeyRef.current = null;
  }, [chapter.id]);

  useEffect(() => {
    if (!cp || editingCoding) return;
    setCpTitle(cp.title);
    setCpPrompt(cp.promptMarkdown);
    setCpInputFmt(cp.inputFormat ?? '');
    setCpOutputFmt(cp.outputFormat ?? '');
    setCpConstraints(cp.constraintsText ?? '');
    setCpDifficulty(cp.difficulty ?? 'MEDIUM');
    setCpStarter(cp.starterCode ?? '');
    setCpRefSolution(cp.referenceSolutionCode ?? '');
    setCpPassing(cp.passingScorePercent);
    setCpTimeLimitMs(cp.timeLimitMs);
    setCpMemoryLimitMb(cp.memoryLimitMb);
    setCpPublicCases(cp.publicTestCases);
    setCpHiddenCases(cp.hiddenTestCases);
  }, [cp?.id, cp?.updatedAt, editingCoding]);

  useEffect(() => {
    const problemId = cp?.id;
    if (!problemId || !courseStudioService.getPendingCodingRepairProposal) {
      return;
    }
    // Skip duplicate fetches for identical problem/validation/timestamp state
    const syncKey = `${problemId}|${cp?.validationStatus ?? ''}|${cp?.updatedAt ?? ''}|${cp?.lastValidatedAt ?? ''}`;
    if (lastProposalSyncKeyRef.current === syncKey) {
      return;
    }
    lastProposalSyncKeyRef.current = syncKey;

    let active = true;
    void courseStudioService
      .getPendingCodingRepairProposal(problemId)
      .then((pending) => {
        if (!active) return;
        setRepairProposal(pending ?? null);
      })
      .catch(() => {
        // Allow retry on next state update/poll without wiping current UI state
        if (active) {
          lastProposalSyncKeyRef.current = null;
        }
      });
    return () => {
      active = false;
    };
  }, [cp?.id, cp?.validationStatus, cp?.updatedAt, cp?.lastValidatedAt]);

  return (
    <div className="space-y-6">
      {/* SECTION 1 — LESSONS (with nested Section 2 — Learning Materials) */}
      <Card>
        <CardHeader>
          <CardTitle>Section 1 &amp; 2 — Lessons &amp; Learning Materials ({chapter.lessons.length})</CardTitle>
          <CardDescription>
            Review lesson explanations, Java 21 examples, and linked university document/slide references.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-3">
          {chapter.lessons.length === 0 ? (
            <AlertBanner variant="error" message="This chapter has no lessons yet. Request regeneration or add lessons." />
          ) : (
            chapter.lessons.map((lesson) => (
              <LessonReviewCard
                key={lesson.id}
                lesson={lesson}
                isBusy={isBusy}
                onSaveLesson={onSaveLesson}
                onAddMaterial={onAddMaterial}
                onUpdateMaterial={onUpdateMaterial}
                onDeleteMaterial={onDeleteMaterial}
              />
            ))
          )}
        </CardContent>
      </Card>

      {/* SECTION 3 — MCQ QUIZ REVIEW */}
      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <CardTitle>
                Section 3 — MCQ Quiz Review ({quiz ? quiz.questions.filter((q) => q.isActive).length : 0} Questions)
              </CardTitle>
              <CardDescription>
                Verify each 4-option single-choice question, correct answer key, and explanation.
              </CardDescription>
            </div>
            {quiz ? (
              <div className="flex flex-wrap items-center gap-2">
                <StatusPill label={formatReviewLabel(quiz.reviewStatus)} tone={reviewTone(quiz.reviewStatus)} />
                <Button size="sm" variant="outline" onClick={() => setQuizStudentPreview((p) => !p)}>
                  <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                  {quizStudentPreview ? 'Back to Review Edit' : 'Preview Quiz'}
                </Button>
                <Button size="sm" variant="outline" onClick={() => setAddingQuestion((p) => !p)}>
                  <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                  Add Question
                </Button>
                {quiz.reviewStatus !== 'APPROVED' ? (
                  <Button
                    size="sm"
                    disabled={isBusy}
                    onClick={() =>
                      void onSaveAssessmentReview(quiz.id, {
                        title: quiz.title,
                        instructionsMarkdown: quiz.instructionsMarkdown ?? undefined,
                        passingScorePercent: quiz.passingScorePercent,
                        reviewStatus: 'APPROVED',
                      })
                    }
                  >
                    <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                    Approve Quiz
                  </Button>
                ) : null}
              </div>
            ) : null}
          </div>
        </CardHeader>
        <CardContent className="space-y-3">
          {!quiz ? (
            <AlertBanner variant="error" message="No active MCQ quiz found in this chapter." />
          ) : quizStudentPreview ? (
            <div className="space-y-3 rounded-card border border-sand-line bg-sand-soft p-4">
              <p className="font-mono text-xs font-bold uppercase text-lavender-deep">
                Student Quiz Experience Preview · Passing Score {quiz.passingScorePercent}%
              </p>
              {quiz.questions
                .filter((q) => q.isActive)
                .map((q, idx) => (
                  <div key={q.id} className="rounded-card border border-sand-line bg-cream p-3.5">
                    <p className="text-sm font-semibold text-charcoal">
                      {idx + 1}. {q.promptMarkdown}
                    </p>
                    <div className="mt-2 space-y-1.5">
                      {q.options.map((o, oIdx) => (
                        <label key={o.id} className="flex cursor-pointer items-center gap-2 text-xs text-charcoal">
                          <input
                            type="radio"
                            name={`preview-q-${q.id}`}
                            checked={previewSelectedById[q.id] === o.id}
                            onChange={() =>
                              setPreviewSelectedById((prev) => ({ ...prev, [q.id]: o.id }))
                            }
                          />
                          <span>
                            <strong>{OPTION_LETTERS[oIdx] ?? oIdx + 1}.</strong> {o.optionText}
                          </span>
                        </label>
                      ))}
                    </div>
                  </div>
                ))}
            </div>
          ) : (
            <>
              {addingQuestion ? (
                <div className="space-y-3 rounded-card border border-sand-strong bg-sand-soft p-4">
                  <p className="text-xs font-bold text-charcoal">Add Replacement 4-Option MCQ Question</p>
                  <div>
                    <label htmlFor={`new-q-prompt-${quiz.id}`} className="block text-xs font-semibold text-charcoal">
                      Question Prompt
                    </label>
                    <textarea
                      id={`new-q-prompt-${quiz.id}`}
                      rows={2}
                      value={newQPrompt}
                      onChange={(e) => setNewQPrompt(e.target.value)}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                    />
                  </div>
                  <div className="grid gap-2 sm:grid-cols-2">
                    {OPTION_LETTERS.map((letter, idx) => (
                      <div key={letter} className="rounded-control border border-sand-line bg-cream p-2">
                        <div className="flex items-center justify-between">
                          <label htmlFor={`new-q-opt-${letter}`} className="text-[11px] font-bold text-charcoal">
                            Option {letter}
                          </label>
                          <label className="flex items-center gap-1 text-[11px] font-semibold text-semantic-success">
                            <input
                              type="radio"
                              name="new-q-correct"
                              checked={newQCorrectIdx === idx}
                              onChange={() => setNewQCorrectIdx(idx)}
                            />
                            Correct
                          </label>
                        </div>
                        <input
                          id={`new-q-opt-${letter}`}
                          value={newQOptions[idx] ?? ''}
                          onChange={(e) =>
                            setNewQOptions((prev) => prev.map((v, oIdx) => (oIdx === idx ? e.target.value : v)))
                          }
                          className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2 py-1 text-xs"
                        />
                      </div>
                    ))}
                  </div>
                  <div className="grid gap-2 sm:grid-cols-3">
                    <div className="sm:col-span-2">
                      <label htmlFor={`new-q-exp-${quiz.id}`} className="block text-xs font-semibold text-charcoal">
                        Explanation
                      </label>
                      <input
                        id={`new-q-exp-${quiz.id}`}
                        value={newQExplanation}
                        onChange={(e) => setNewQExplanation(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                      />
                    </div>
                    <div>
                      <label htmlFor={`new-q-diff-${quiz.id}`} className="block text-xs font-semibold text-charcoal">
                        Difficulty
                      </label>
                      <select
                        id={`new-q-diff-${quiz.id}`}
                        value={newQDifficulty}
                        onChange={(e) => setNewQDifficulty(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                      >
                        <option value="EASY">EASY</option>
                        <option value="MEDIUM">MEDIUM</option>
                        <option value="HARD">HARD</option>
                      </select>
                    </div>
                  </div>
                  <div className="flex gap-2">
                    <Button
                      size="sm"
                      disabled={isBusy || repairBusy || repairProposal !== null}
                      onClick={async () => {
                        await onCreateMcqQuestion(quiz.id, {
                          promptMarkdown: newQPrompt,
                          explanationMarkdown: newQExplanation,
                          difficulty: newQDifficulty,
                          points: 10,
                          isActive: true,
                          options: OPTION_LETTERS.map((_, idx) => ({
                            optionText: newQOptions[idx] ?? '',
                            isCorrect: idx === newQCorrectIdx,
                          })),
                        });
                        setNewQPrompt('');
                        setNewQExplanation('');
                        setNewQOptions(['', '', '', '']);
                        setAddingQuestion(false);
                      }}
                    >
                      Save Replacement Question
                    </Button>
                    <Button size="sm" variant="ghost" onClick={() => setAddingQuestion(false)}>
                      Cancel
                    </Button>
                  </div>
                </div>
              ) : null}

              {quiz.questions
                .filter((q) => q.isActive)
                .map((q, idx) => (
                  <McqQuestionCard
                    key={q.id}
                    question={q}
                    index={idx}
                    isBusy={isBusy}
                    onSave={onSaveMcqQuestion}
                    onDelete={onDeleteMcqQuestion}
                  />
                ))}
            </>
          )}
        </CardContent>
      </Card>

      {/* SECTION 4 — JAVA 21 CODING ASSESSMENT REVIEW */}
      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-2">
            <div>
              <CardTitle>Section 4 — Java 21 Coding Assessment Review</CardTitle>
              <CardDescription>
                Inspect problem specifications, starter code, public/hidden test cases, and verify compilation and test
                cases via secure code checking.
              </CardDescription>
            </div>
            {codingAssessment && cp ? (
              <div className="flex flex-wrap items-center gap-2">
                <StatusPill
                  label={
                    cp.validationStatus === 'QUEUED' &&
                    (cp.latestSubmissionStatus === 'COMPILING' || cp.latestSubmissionStatus === 'RUNNING')
                      ? 'Code Check: RUNNING'
                      : `Code Check: ${cp.validationStatus}`
                  }
                  tone={
                    cp.validationStatus === 'QUEUED' &&
                    (cp.latestSubmissionStatus === 'COMPILING' || cp.latestSubmissionStatus === 'RUNNING')
                      ? 'lavender'
                      : validationTone(cp.validationStatus)
                  }
                />
                <StatusPill
                  label={formatReviewLabel(codingAssessment.reviewStatus)}
                  tone={reviewTone(codingAssessment.reviewStatus)}
                />
              </div>
            ) : null}
          </div>
        </CardHeader>
        <CardContent className="space-y-4">
          {!codingAssessment || !cp ? (
            <AlertBanner variant="error" message="No active Java 21 coding assessment found in this chapter." />
          ) : (
            <>
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-card border border-sand-line bg-sand-soft p-3">
                <div className="flex flex-wrap items-center gap-2">
                  <Code2 className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                  <span className="font-display text-base font-bold text-charcoal">{cp.title}</span>
                  <StatusPill label={cp.difficulty} tone="charcoal" />
                  <span className="font-mono text-xs text-charcoal-muted">
                    {cp.timeLimitMs} ms · {cp.memoryLimitMb} MB · Pass {cp.passingScorePercent}%
                  </span>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Button size="sm" variant="outline" onClick={() => setEditingCoding((p) => !p)}>
                    <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />
                    {editingCoding ? 'View Read-Only' : 'Edit Manually'}
                  </Button>
                  <Button size="sm" variant="outline" onClick={() => setCodingPreviewMode((p) => !p)}>
                    <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                    {codingPreviewMode ? 'Exit Student Preview' : 'Preview Problem'}
                  </Button>
                  <Button size="sm" variant="outline" onClick={async () => {
                    setRepairBusy(true); setRepairError(null);
                    try { setRevisions(await courseStudioService.listCodingRepairRevisions(cp.id)); setRevisionHistoryOpen((v) => !v); }
                    catch (e) { setRepairError(e instanceof Error ? e.message : 'Unable to load revision history.'); }
                    finally { setRepairBusy(false); }
                  }}>
                    <FileText className="h-3.5 w-3.5" aria-hidden="true" /> Revision History
                  </Button>
                  <Button
                    size="sm"
                    variant="secondary"
                    disabled={isBusy || (cp.validationStatus === 'QUEUED' && !cp.workerUnavailable)}
                    onClick={() => void onValidateCodingProblem(cp.id)}
                  >
                    <Play className="h-3.5 w-3.5" aria-hidden="true" />
                    {cp.validationStatus === 'QUEUED' && !cp.workerUnavailable
                      ? cp.latestSubmissionStatus === 'COMPILING' || cp.latestSubmissionStatus === 'RUNNING'
                        ? 'Checking Code...'
                        : 'Queued for Check...'
                      : cp.validationStatus === 'INVALID' || cp.workerUnavailable
                        ? 'Retry Code Check'
                        : 'Check Java 21 Code'}
                  </Button>
                  {onRefreshCodingValidation && (cp.validationStatus === 'QUEUED' || cp.workerUnavailable) ? (
                    <Button
                      size="sm"
                      variant="ghost"
                      disabled={isBusy}
                      onClick={() => void onRefreshCodingValidation(cp.id)}
                    >
                      <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                      Refresh Status
                    </Button>
                  ) : null}
                  {codingAssessment.reviewStatus !== 'APPROVED' ? (
                    <Button
                      size="sm"
                      disabled={
                        isBusy ||
                        (cp.validationStatus !== 'VALID' && cp.validationStatus !== 'NOT_REQUIRED')
                      }
                      onClick={() =>
                        void onSaveAssessmentReview(codingAssessment.id, {
                          title: cp.title,
                          instructionsMarkdown: cp.promptMarkdown,
                          passingScorePercent: cp.passingScorePercent,
                          reviewStatus: 'APPROVED',
                        })
                      }
                    >
                      <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                      Approve Coding Lab
                    </Button>
                  ) : null}
                </div>
              </div>

              <div className="rounded-card border border-lavender/40 bg-lavender/10 p-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <p className="text-xs font-bold text-charcoal">AI Assessment Repair Studio</p>
                    <p className="mt-1 text-xs text-charcoal-muted">
                      Automatically analyses problem statement, starter code, reference solution, public/hidden tests,
                      difficulty, and constraints to create a reviewable proposal without modifying the active lab.
                    </p>
                  </div>
                  <Button
                    size="sm"
                    variant="lavender"
                    disabled={repairBusy || isBusy || repairProposal !== null}
                    onClick={async () => {
                      setRepairBusy(true);
                      setRepairError(null);
                      setRepairNotice(null);
                      try {
                        const created = await courseStudioService.generateCodingRepairProposal(
                          cp.id,
                          'ENTIRE_ASSESSMENT',
                        );
                        setRepairProposal(created);
                        setRepairNotice('Repair proposal generated. Review the Current vs Proposed changes below before accepting.');
                      } catch (e) {
                        setRepairError(e instanceof Error ? e.message : 'Unable to generate repair proposal.');
                      } finally {
                        setRepairBusy(false);
                      }
                    }}
                  >
                    {repairBusy ? 'Analysing Assessment...' : 'Fix with AI'}
                  </Button>
                </div>
                {repairProposal ? (
                  <p className="mt-2 text-[11px] font-medium text-charcoal-muted">
                    A pending repair proposal is awaiting review. Accept or reject it before generating another.
                  </p>
                ) : null}
                {repairNotice ? (
                  <div className="mt-2">
                    <AlertBanner variant="success" message={repairNotice} />
                  </div>
                ) : null}
                {repairError ? (
                  <div className="mt-2">
                    <AlertBanner variant="error" message={repairError} />
                  </div>
                ) : null}
                {repairProposal ? (
                  <CodingRepairProposalDiff
                    current={cp}
                    proposal={repairProposal}
                    previewMode={codingPreviewMode}
                    isBusy={repairBusy}
                    onAccept={async () => {
                      setRepairBusy(true);
                      setRepairError(null);
                      setRepairNotice(null);
                      try {
                        await courseStudioService.acceptCodingRepairProposal(repairProposal.id, cp.updatedAt);
                        setRepairProposal(null);
                        setRepairNotice('Repair proposal accepted. Saved as a new UNVALIDATED revision.');
                        await onRepairApplied?.();
                      } catch (e) {
                        setRepairError(e instanceof Error ? e.message : 'Unable to accept proposal.');
                      } finally {
                        setRepairBusy(false);
                      }
                    }}
                    onRefresh={async () => {
                      setRepairBusy(true);
                      setRepairError(null);
                      setRepairNotice(null);
                      try {
                        const refreshed = await courseStudioService.refreshCodingRepairProposal(repairProposal.id);
                        setRepairProposal(refreshed);
                      } catch (e) {
                        setRepairError(e instanceof Error ? e.message : 'Unable to refresh proposal.');
                      } finally {
                        setRepairBusy(false);
                      }
                    }}
                    onRebase={async (resolutions) => {
                      setRepairBusy(true);
                      setRepairError(null);
                      setRepairNotice(null);
                      try {
                        const rebased = await courseStudioService.rebaseCodingRepairProposal(
                          repairProposal.id,
                          cp.updatedAt,
                          resolutions,
                        );
                        setRepairProposal(rebased);
                        setRepairNotice('Proposal rebased against the latest assessment revision. Review and accept when ready.');
                      } catch (e) {
                        setRepairError(e instanceof Error ? e.message : 'Unable to rebase proposal.');
                      } finally {
                        setRepairBusy(false);
                      }
                    }}
                    onReject={async () => {
                      setRepairBusy(true);
                      setRepairError(null);
                      setRepairNotice(null);
                      try {
                        await courseStudioService.rejectCodingRepairProposal(repairProposal.id);
                        setRepairProposal(null);
                        setRepairNotice('Pending repair proposal rejected.');
                      } catch (e) {
                        setRepairError(e instanceof Error ? e.message : 'Unable to reject proposal.');
                      } finally {
                        setRepairBusy(false);
                      }
                    }}
                  />
                ) : null}
              </div>
              {revisionHistoryOpen ? <div className="rounded-card border border-sand-line bg-sand-soft p-3 text-xs">
                <p className="font-bold text-charcoal">Revision History</p>
                {revisions.length === 0 ? <p className="mt-1 text-charcoal-muted">No repair revisions have been accepted yet.</p> : <div className="mt-2 space-y-2">{revisions.map((revision) => <div key={revision.id} className="rounded-control border border-sand-line bg-cream p-2"><div className="flex flex-wrap items-center justify-between gap-2"><span className="font-semibold">Revision {revision.revisionNumber} · {revision.source}</span><span>{new Date(revision.createdAt).toLocaleString()}</span></div><p className="mt-1 text-charcoal-muted">Actor: {revision.actorUserId} · Changed: {revision.changedFields.join(', ') || 'metadata'} · Validation: {revision.validationStatus} · Approval: {revision.approvalStatus}</p><div className="mt-2 flex gap-2"><Button size="sm" variant="ghost" onClick={() => setSelectedRevision(selectedRevision?.id === revision.id ? null : revision)}>View</Button><Button size="sm" variant="outline" disabled={repairBusy} onClick={() => setRestoreRevision(revision)}>Restore as New Revision</Button></div>{selectedRevision?.id === revision.id ? <pre className="mt-2 max-h-48 overflow-auto rounded bg-charcoal p-2 text-[10px] text-cream">{JSON.stringify(revision.assessment, null, 2)}</pre> : null}</div>)}</div>}
              </div> : null}

              {cp.validationStage || cp.validationStatus !== 'UNVALIDATED' ? (
                <div className="flex flex-wrap items-center gap-2 rounded-control border border-sand-line bg-cream px-3 py-2 text-[11px]">
                  <span className="font-mono font-bold uppercase text-charcoal-muted">Stages:</span>
                  <StatusPill
                    label="1. Starter Compilation"
                    tone={
                      cp.validationStatus === 'VALID' || cp.validationStage === 'REFERENCE_SOLUTION'
                        ? 'success'
                        : cp.validationStage === 'STARTER_COMPILE' && cp.validationStatus === 'INVALID'
                          ? 'danger'
                          : cp.validationStage === 'STARTER_COMPILE'
                            ? 'lavender'
                            : 'neutral'
                    }
                  />
                  <StatusPill
                    label="2. Reference Solution & Tests"
                    tone={
                      cp.validationStatus === 'VALID'
                        ? 'success'
                        : cp.validationStage === 'REFERENCE_SOLUTION' && cp.validationStatus === 'INVALID'
                          ? 'danger'
                          : cp.validationStage === 'REFERENCE_SOLUTION'
                            ? 'lavender'
                            : 'neutral'
                    }
                  />
                </div>
              ) : null}

              {cp.lastValidationSummary ? (
                <AlertBanner
                  variant={
                    cp.validationStatus === 'VALID'
                      ? 'success'
                      : cp.validationStatus === 'INVALID'
                        ? 'error'
                        : 'info'
                  }
                  title={
                    cp.workerUnavailable
                      ? 'Code checking is temporarily unavailable'
                      : cp.validationStatus === 'QUEUED' &&
                          (cp.latestSubmissionStatus === 'COMPILING' || cp.latestSubmissionStatus === 'RUNNING')
                        ? `Code Check Status: RUNNING (${cp.latestSubmissionStatus})`
                        : `Code Check Status: ${cp.validationStatus}`
                  }
                  message={formatFriendlyValidationSummary(cp.lastValidationSummary)}
                />
              ) : null}

              {cp.latestValidationResults.length > 0 ? (
                <div className="rounded-card border border-sand-line bg-cream p-3 text-xs">
                  <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">
                    Latest Code Check Case Results
                  </p>
                  <div className="mt-2 grid gap-1.5 sm:grid-cols-2">
                    {cp.latestValidationResults.map((res) => (
                      <div
                        key={res.caseOrder}
                        className="flex items-center justify-between rounded-control border border-sand-line bg-sand-soft px-2.5 py-1.5"
                      >
                        <span className="font-mono">
                          Case #{res.caseOrder} ({res.isPublic ? 'Public' : 'Hidden'})
                        </span>
                        <StatusPill
                          label={res.outcome}
                          tone={res.outcome === 'PASSED' ? 'success' : 'danger'}
                        />
                      </div>
                    ))}
                  </div>
                </div>
              ) : null}

              {editingCoding ? (
                <div className="space-y-4 rounded-card border border-sand-strong bg-sand-soft p-4">
                  <div className="grid gap-3 sm:grid-cols-4">
                    <div className="sm:col-span-2">
                      <label htmlFor={`cp-title-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Problem Title
                      </label>
                      <input
                        id={`cp-title-${cp.id}`}
                        value={cpTitle}
                        onChange={(e) => setCpTitle(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                    <div>
                      <label htmlFor={`cp-diff-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Difficulty
                      </label>
                      <select
                        id={`cp-diff-${cp.id}`}
                        value={cpDifficulty}
                        onChange={(e) => setCpDifficulty(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="EASY">EASY</option>
                        <option value="MEDIUM">MEDIUM</option>
                        <option value="HARD">HARD</option>
                      </select>
                    </div>
                    <div>
                      <label htmlFor={`cp-pass-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Passing Score (%)
                      </label>
                      <input
                        id={`cp-pass-${cp.id}`}
                        type="number"
                        min={1}
                        max={100}
                        value={cpPassing}
                        onChange={(e) => setCpPassing(Number(e.target.value) || 70)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                  </div>
                  <div className="grid gap-3 sm:grid-cols-2">
                    <div>
                      <label htmlFor={`cp-time-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Time Limit (ms, 500–2000)
                      </label>
                      <input
                        id={`cp-time-${cp.id}`}
                        type="number"
                        min={500}
                        max={2000}
                        value={cpTimeLimitMs}
                        onChange={(e) => setCpTimeLimitMs(Number(e.target.value))}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                    <div>
                      <label htmlFor={`cp-mem-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Memory Limit (MB, 128–512)
                      </label>
                      <input
                        id={`cp-mem-${cp.id}`}
                        type="number"
                        min={128}
                        max={512}
                        value={cpMemoryLimitMb}
                        onChange={(e) => setCpMemoryLimitMb(Number(e.target.value))}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                  </div>
                  <div>
                    <label htmlFor={`cp-prompt-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                      Problem Statement
                    </label>
                    <textarea
                      id={`cp-prompt-${cp.id}`}
                      rows={6}
                      value={cpPrompt}
                      onChange={(e) => setCpPrompt(e.target.value)}
                      className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-xs leading-relaxed"
                    />
                  </div>
                  <div className="grid gap-3 sm:grid-cols-3">
                    <div>
                      <label htmlFor={`cp-in-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Input Format
                      </label>
                      <textarea
                        id={`cp-in-${cp.id}`}
                        rows={2}
                        value={cpInputFmt}
                        onChange={(e) => setCpInputFmt(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                      />
                    </div>
                    <div>
                      <label htmlFor={`cp-out-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Output Format
                      </label>
                      <textarea
                        id={`cp-out-${cp.id}`}
                        rows={2}
                        value={cpOutputFmt}
                        onChange={(e) => setCpOutputFmt(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                      />
                    </div>
                    <div>
                      <label htmlFor={`cp-con-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Constraints
                      </label>
                      <textarea
                        id={`cp-con-${cp.id}`}
                        rows={2}
                        value={cpConstraints}
                        onChange={(e) => setCpConstraints(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-xs"
                      />
                    </div>
                  </div>
                  <div className="grid gap-4 lg:grid-cols-2">
                    <div className="min-w-0">
                      <label htmlFor={`cp-starter-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Java 21 Starter Code (Main.java)
                      </label>
                      <textarea
                        id={`cp-starter-${cp.id}`}
                        rows={14}
                        value={cpStarter}
                        onChange={(e) => setCpStarter(e.target.value)}
                        className="mt-1 min-h-[280px] w-full rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs leading-relaxed text-[#f5f5f4] caret-[#f5f5f4]"
                      />
                    </div>
                    <div className="min-w-0">
                      <label htmlFor={`cp-ref-${cp.id}`} className="block text-xs font-semibold text-charcoal">
                        Admin Reference Solution (Used Only for Automated Checking)
                      </label>
                      <textarea
                        id={`cp-ref-${cp.id}`}
                        rows={14}
                        value={cpRefSolution}
                        onChange={(e) => setCpRefSolution(e.target.value)}
                        className="mt-1 min-h-[280px] w-full rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs leading-relaxed text-[#f5f5f4] caret-[#f5f5f4]"
                      />
                    </div>
                  </div>

                  {/* Public & Hidden test case editors */}
                  <div className="grid gap-4 lg:grid-cols-2">
                    <div className="space-y-2">
                      <div className="flex items-center justify-between">
                        <p className="text-xs font-bold text-charcoal">Public Test Cases ({cpPublicCases.length})</p>
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() =>
                            setCpPublicCases((prev) => [
                              ...prev,
                              {
                                id: `new-pub-${Date.now()}`,
                                problemId: cp.id,
                                caseOrder: prev.length + 1,
                                isPublic: true,
                                inputData: '',
                                expectedOutput: '',
                                weight: 25,
                                createdAt: new Date().toISOString(),
                              },
                            ])
                          }
                        >
                          <Plus className="h-3 w-3" aria-hidden="true" />
                          Add Public
                        </Button>
                      </div>
                      {cpPublicCases.map((tc, idx) => (
                        <div key={tc.id} className="space-y-1.5 rounded-control border border-sand-line bg-cream p-2.5 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="font-bold text-charcoal">Public Case #{idx + 1}</span>
                            <div className="flex items-center gap-2">
                              <label htmlFor={`pub-wt-${tc.id}`} className="text-[11px] font-semibold">
                                Weight
                              </label>
                              <input
                                id={`pub-wt-${tc.id}`}
                                type="number"
                               min={1}
                                max={1000}
                                value={tc.weight}
                                onChange={(e) =>
                                  setCpPublicCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, weight: Number(e.target.value) } : c)),
                                  )
                                }
                                className="w-20 rounded-control border border-sand-strong bg-cream px-2 py-0.5 font-mono text-[11px]"
                              />
                              <Button
                                size="sm"
                                variant="ghost"
                                disabled={cpPublicCases.length <= 1}
                                aria-label={`Remove Public Case #${idx + 1}`}
                                onClick={() =>
                                  setCpPublicCases((prev) => prev.filter((_, i) => i !== idx))
                                }
                              >
                                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                              </Button>
                            </div>
                          </div>
                          <div className="grid gap-2 sm:grid-cols-2">
                            <div>
                              <label htmlFor={`pub-in-${tc.id}`} className="block text-[11px] font-semibold">
                                Input #{idx + 1}
                              </label>
                              <textarea
                                id={`pub-in-${tc.id}`}
                                rows={2}
                                value={tc.inputData}
                                onChange={(e) =>
                                  setCpPublicCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, inputData: e.target.value } : c)),
                                  )
                                }
                                className="mt-0.5 w-full rounded-control border border-sand-strong bg-cream p-1.5 font-mono text-[11px]"
                              />
                            </div>
                            <div>
                              <label htmlFor={`pub-out-${tc.id}`} className="block text-[11px] font-semibold">
                                Expected Output #{idx + 1}
                              </label>
                              <textarea
                                id={`pub-out-${tc.id}`}
                                rows={2}
                                value={tc.expectedOutput}
                                onChange={(e) =>
                                  setCpPublicCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, expectedOutput: e.target.value } : c)),
                                  )
                                }
                                className="mt-0.5 w-full rounded-control border border-sand-strong bg-cream p-1.5 font-mono text-[11px]"
                              />
                            </div>
                          </div>
                        </div>
                      ))}
                    </div>

                    <div className="space-y-2">
                      <div className="flex items-center justify-between">
                        <p className="text-xs font-bold text-charcoal">Hidden Test Cases ({cpHiddenCases.length})</p>
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() =>
                            setCpHiddenCases((prev) => [
                              ...prev,
                              {
                                id: `new-hid-${Date.now()}`,
                                problemId: cp.id,
                                caseOrder: prev.length + 1,
                                isPublic: false,
                                inputData: '',
                                expectedOutput: '',
                                weight: 25,
                                createdAt: new Date().toISOString(),
                              },
                            ])
                          }
                        >
                          <Plus className="h-3 w-3" aria-hidden="true" />
                          Add Hidden
                        </Button>
                      </div>
                      {cpHiddenCases.map((tc, idx) => (
                        <div key={tc.id} className="space-y-1.5 rounded-control border border-sand-line bg-cream p-2.5 text-xs">
                          <div className="flex items-center justify-between gap-2">
                            <span className="font-bold text-charcoal">Hidden Case #{idx + 1}</span>
                            <div className="flex items-center gap-2">
                              <label htmlFor={`hid-wt-${tc.id}`} className="text-[11px] font-semibold">
                                Weight
                              </label>
                              <input
                                id={`hid-wt-${tc.id}`}
                                type="number"
                                min={1}
                                max={1000}
                                value={tc.weight}
                                onChange={(e) =>
                                  setCpHiddenCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, weight: Number(e.target.value) } : c)),
                                  )
                                }
                                className="w-20 rounded-control border border-sand-strong bg-cream px-2 py-0.5 font-mono text-[11px]"
                              />
                              <Button
                                size="sm"
                                variant="ghost"
                                disabled={cpHiddenCases.length <= 1}
                                aria-label={`Remove Hidden Case #${idx + 1}`}
                                onClick={() =>
                                  setCpHiddenCases((prev) => prev.filter((_, i) => i !== idx))
                                }
                              >
                                <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                              </Button>
                            </div>
                          </div>
                          <div className="grid gap-2 sm:grid-cols-2">
                            <div>
                              <label htmlFor={`hid-in-${tc.id}`} className="block text-[11px] font-semibold">
                                Hidden Input #{idx + 1}
                              </label>
                              <textarea
                                id={`hid-in-${tc.id}`}
                                rows={2}
                                value={tc.inputData}
                                onChange={(e) =>
                                  setCpHiddenCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, inputData: e.target.value } : c)),
                                  )
                                }
                                className="mt-0.5 w-full rounded-control border border-sand-strong bg-cream p-1.5 font-mono text-[11px]"
                              />
                            </div>
                            <div>
                              <label htmlFor={`hid-out-${tc.id}`} className="block text-[11px] font-semibold">
                                Hidden Expected Output #{idx + 1}
                              </label>
                              <textarea
                                id={`hid-out-${tc.id}`}
                                rows={2}
                                value={tc.expectedOutput}
                                onChange={(e) =>
                                  setCpHiddenCases((prev) =>
                                    prev.map((c, i) => (i === idx ? { ...c, expectedOutput: e.target.value } : c)),
                                  )
                                }
                                className="mt-0.5 w-full rounded-control border border-sand-strong bg-cream p-1.5 font-mono text-[11px]"
                              />
                            </div>
                          </div>
                        </div>
                      ))}
                    </div>
                  </div>

                  <div className="flex flex-wrap gap-2">
                    <Button
                      size="sm"
                      disabled={isBusy || repairBusy || repairProposal !== null}
                      onClick={async () => {
                        setRepairError(null);
                        if (!Number.isFinite(cpTimeLimitMs) || cpTimeLimitMs < 500 || cpTimeLimitMs > 2000) {
                          setRepairError('Time limit must be between 500 and 2000 ms.');
                          return;
                        }
                        if (!Number.isFinite(cpMemoryLimitMb) || cpMemoryLimitMb < 128 || cpMemoryLimitMb > 512) {
                          setRepairError('Memory limit must be between 128 and 512 MB.');
                          return;
                        }
                        if (cpPublicCases.length === 0 || cpHiddenCases.length === 0) {
                          setRepairError('At least one public and one hidden test case are required.');
                          return;
                        }
                        if ([...cpPublicCases, ...cpHiddenCases].some((c) => !Number.isFinite(c.weight) || c.weight < 1 || c.weight > 1000)) {
                          setRepairError('Each test case weight must be between 1 and 1000.');
                          return;
                        }
                        setRepairBusy(true);
                        try {
                          const proposal = await courseStudioService.createManualCodingRepairProposal(cp.id, 'ENTIRE_ASSESSMENT', {
                          title: cpTitle,
                          promptMarkdown: cpPrompt,
                          inputFormat: cpInputFmt,
                          outputFormat: cpOutputFmt,
                          constraintsText: cpConstraints,
                          difficulty: cpDifficulty,
                          starterCode: cpStarter,
                          referenceSolutionCode: cpRefSolution,
                          passingScorePercent: cpPassing,
                          timeLimitMs: cpTimeLimitMs,
                          memoryLimitMb: cpMemoryLimitMb,
                          publicTestCases: cpPublicCases.map((c) => ({
                            isPublic: true,
                            inputData: c.inputData,
                            expectedOutput: c.expectedOutput,
                            weight: c.weight,
                          })),
                          hiddenTestCases: cpHiddenCases.map((c) => ({
                            isPublic: false,
                            inputData: c.inputData,
                            expectedOutput: c.expectedOutput,
                            weight: c.weight,
                          })),
                          });
                          setRepairProposal(proposal);
                          setEditingCoding(false);
                        } catch (e) {
                          setRepairError(e instanceof Error ? e.message : 'Unable to create manual repair proposal.');
                        } finally {
                          setRepairBusy(false);
                        }
                      }}
                    >
                      <Save className="h-3.5 w-3.5" aria-hidden="true" />
                      Create Manual Proposal
                    </Button>
                  </div>
                </div>
              ) : (
                <div className="space-y-4">
                  <div className="space-y-2 text-sm text-charcoal">
                    <SafeMarkdown content={cp.promptMarkdown} />
                    {cp.inputFormat || cp.outputFormat || cp.constraintsText ? (
                      <div className="grid gap-3 pt-1 sm:grid-cols-3">
                        <div className="min-w-0 rounded-control border border-sand-line bg-sand-soft p-3 text-xs">
                          <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">Input Format</p>
                          <p className="mt-1 whitespace-pre-line break-words [overflow-wrap:anywhere] leading-relaxed text-charcoal">
                            {formatCodingProse(cp.inputFormat) || 'Standard input'}
                          </p>
                        </div>
                        <div className="min-w-0 rounded-control border border-sand-line bg-sand-soft p-3 text-xs">
                          <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">Output Format</p>
                          <p className="mt-1 whitespace-pre-line break-words [overflow-wrap:anywhere] leading-relaxed text-charcoal">
                            {formatCodingProse(cp.outputFormat) || 'Standard output'}
                          </p>
                        </div>
                        <div className="min-w-0 rounded-control border border-sand-line bg-sand-soft p-3 text-xs">
                          <p className="font-mono text-[11px] font-bold uppercase text-charcoal-muted">Constraints</p>
                          <p className="mt-1 whitespace-pre-line break-words [overflow-wrap:anywhere] leading-relaxed text-charcoal">
                            {formatCodingProse(cp.constraintsText) || 'Java 21 Main.java'}
                          </p>
                        </div>
                      </div>
                    ) : null}
                  </div>

                  <div>
                    <p className="mb-1 font-mono text-[11px] font-bold uppercase text-charcoal-muted">
                      Starter Code (Main.java)
                    </p>
                    <pre className="overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-[#f5f5f4]">
                      <code>{cp.starterCode}</code>
                    </pre>
                  </div>

                  <div>
                    <p className="mb-1.5 font-mono text-[11px] font-bold uppercase text-charcoal-muted">
                      Public Sample Test Cases ({cp.publicTestCases.length})
                    </p>
                    <div className="grid gap-2 sm:grid-cols-2">
                      {cp.publicTestCases.map((tc, idx) => (
                        <div key={tc.id} className="rounded-control border border-sand-line bg-sand-soft p-2.5 font-mono text-xs">
                          <p className="font-bold text-charcoal">Public Case #{idx + 1}</p>
                          <p className="mt-1 text-charcoal-muted">Input: {tc.inputData.trim()}</p>
                          <p className="text-charcoal">Expected: {tc.expectedOutput.trim()}</p>
                        </div>
                      ))}
                    </div>
                  </div>

                  {!codingPreviewMode ? (
                    <div className="rounded-card border border-lavender/30 bg-lavender/5 p-3">
                      <div className="flex flex-wrap items-center justify-between gap-2">
                        <div className="flex items-center gap-2 text-xs font-semibold text-charcoal">
                          <Lock className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                          <span>
                            Admin-Only Hidden Test Suite ({cp.hiddenTestCases.length} hidden cases &amp; reference solution)
                          </span>
                        </div>
                        <Button
                          size="sm"
                          variant="outline"
                          onClick={() => setRevealHiddenCases((prev) => !prev)}
                        >
                          {revealHiddenCases ? (
                            <EyeOff className="h-3.5 w-3.5" aria-hidden="true" />
                          ) : (
                            <Eye className="h-3.5 w-3.5" aria-hidden="true" />
                          )}
                          {revealHiddenCases ? 'Hide Confidential Cases' : 'Inspect Hidden Test Cases'}
                        </Button>
                      </div>

                      {revealHiddenCases ? (
                        <div className="mt-3 space-y-3 border-t border-lavender/20 pt-3">
                          <div className="grid gap-2 sm:grid-cols-2">
                            {cp.hiddenTestCases.map((tc, idx) => (
                              <div key={tc.id} className="rounded-control border border-sand-line bg-cream p-2.5 font-mono text-xs">
                                <p className="font-bold text-lavender-deep">Hidden Case #{idx + 1}</p>
                                <p className="mt-1 text-charcoal-muted">Input: {tc.inputData.trim()}</p>
                                <p className="text-charcoal">Expected: {tc.expectedOutput.trim()}</p>
                              </div>
                            ))}
                          </div>
                          <div>
                            <p className="mb-1 font-mono text-[11px] font-bold uppercase text-charcoal-muted">
                              Admin Reference Solution (Never exposed to Faculty or Students)
                            </p>
                            <pre className="overflow-x-auto rounded-control border border-charcoal bg-charcoal-editor p-3 font-mono text-xs text-[#f5f5f4]">
                              <code>{cp.referenceSolutionCode || 'No reference solution saved yet.'}</code>
                            </pre>
                          </div>
                        </div>
                      ) : null}
                    </div>
                  ) : null}
                </div>
              )}
            </>
          )}
        </CardContent>
      </Card>
      <ConfirmDialog open={restoreRevision !== null} title="Restore this revision?" description="The selected snapshot will be applied as a new revision and must pass Java 21 worker validation again. Existing history will be preserved." confirmLabel="Restore Revision" isSubmitting={repairBusy} onCancel={() => setRestoreRevision(null)} onConfirm={async () => { if (!restoreRevision || !cp) return; setRepairBusy(true); setRepairError(null); try { await courseStudioService.restoreCodingRepairRevision(restoreRevision.id, cp.updatedAt); setRestoreRevision(null); await onRepairApplied?.(); } catch (e) { setRepairError(e instanceof Error ? e.message : 'Unable to restore revision.'); } finally { setRepairBusy(false); } }} />
    </div>
  );
}
