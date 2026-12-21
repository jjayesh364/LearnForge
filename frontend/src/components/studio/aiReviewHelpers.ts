import type { PillTone } from '../ui/StatusPill';
import type { AiProposalResponse, EditPermissionResponse } from '../../types/api';

export interface ParsedSourceReference {
  kind: 'PAGE' | 'SLIDE' | 'REF';
  label: string;
  raw: string;
}

export interface ChapterProposalData {
  title?: string;
  chapterOrder?: number;
  summary?: string;
  description?: string;
  learningObjectives?: string[];
  outline?: string[];
  topics?: string[];
}

export interface SuggestedMaterialData {
  materialType?: string;
  title?: string;
  contentUrl?: string | null;
  contentText?: string | null;
}

export interface LessonProposalData {
  title?: string;
  contentMarkdown?: string;
  learningObjectives?: string[];
  suggestedMaterials?: SuggestedMaterialData[];
}

export interface McqOptionData {
  optionText?: string;
  isCorrect?: boolean;
}

export interface McqProposalData {
  questionType?: string;
  promptMarkdown?: string;
  options?: McqOptionData[];
  partialCreditEnabled?: boolean;
  explanationMarkdown?: string;
  difficulty?: string;
  topicTag?: string;
  points?: number;
}

export interface CodingTestCaseData {
  inputData?: string;
  expectedOutput?: string;
  weight?: number;
}

export interface CodingProposalData {
  title?: string;
  promptMarkdown?: string;
  inputFormat?: string;
  outputFormat?: string;
  constraints?: string;
  starterCode?: string;
  passingScorePercent?: number;
  timeLimitMs?: number;
  memoryLimitMb?: number;
  publicTestCases?: CodingTestCaseData[];
  hiddenTestCases?: unknown[];
}

export const ADMIN_FINAL_PROPOSAL_STATUSES = new Set([
  'ACCEPTED',
  'EDITED_ACCEPTED',
  'REJECTED',
]);

export function isActiveEditPermission(
  permission: EditPermissionResponse,
  nowMs = Date.now(),
): boolean {
  if (permission.status !== 'ACTIVE' || permission.revokedAt) {
    return false;
  }
  if (!permission.expiresAt) {
    return true;
  }
  const expiresAtMs = new Date(permission.expiresAt).getTime();
  return Number.isFinite(expiresAtMs) && expiresAtMs > nowMs;
}

export function doesPermissionCoverVersion(
  permission: EditPermissionResponse,
  courseId: string,
  versionId: string,
  nowMs = Date.now(),
): boolean {
  if (!isActiveEditPermission(permission, nowMs) || permission.courseId !== courseId) {
    return false;
  }
  return !permission.courseVersionId || permission.courseVersionId === versionId;
}

export function formatSourceTypeLabel(sourceType: string): string {
  switch (sourceType) {
    case 'SYLLABUS_TEXT':
      return 'Pasted Syllabus Text';
    case 'PDF_UPLOAD':
      return 'PDF Document';
    case 'PPTX_UPLOAD':
      return 'PowerPoint Presentation (.pptx)';
    case 'PPT_UPLOAD':
      return 'Legacy PowerPoint (.ppt)';
    default:
      return sourceType;
  }
}

export function truncateSha256(hash: string | null | undefined): string | null {
  if (!hash) return null;
  const clean = hash.trim();
  if (clean.length <= 20) return clean;
  return `${clean.slice(0, 12)}…${clean.slice(-8)}`;
}

export function extractProvenanceReferences(
  traces: Array<string | null | undefined>,
): ParsedSourceReference[] {
  const seen = new Set<string>();
  const refs: ParsedSourceReference[] = [];

  for (const rawTrace of traces) {
    if (!rawTrace) continue;
    const tokens = rawTrace
      .split(/[;,\n]+/)
      .map((t) => t.trim())
      .filter(Boolean);

    for (const token of tokens) {
      const pageMatch = /^pages?:(.+)$/i.exec(token);
      if (pageMatch) {
        const val = pageMatch[1].trim();
        const key = `PAGE:${val}`;
        if (!seen.has(key)) {
          seen.add(key);
          refs.push({ kind: 'PAGE', label: `Page ${val}`, raw: token });
        }
        continue;
      }

      const slideMatch = /^slides?:(.+)$/i.exec(token);
      if (slideMatch) {
        const val = slideMatch[1].trim();
        const key = `SLIDE:${val}`;
        if (!seen.has(key)) {
          seen.add(key);
          refs.push({ kind: 'SLIDE', label: `Slide ${val}`, raw: token });
        }
        continue;
      }

      const refKey = `REF:${token}`;
      if (!seen.has(refKey)) {
        seen.add(refKey);
        refs.push({ kind: 'REF', label: token, raw: token });
      }
    }
  }

  return refs;
}

export function getReviewStatusMeta(status: string): { label: string; tone: PillTone } {
  switch (status) {
    case 'ACCEPTED':
      return { label: 'ACCEPTED (Admin)', tone: 'success' };
    case 'EDITED_ACCEPTED':
      return { label: 'EDITED_ACCEPTED (Admin)', tone: 'success' };
    case 'REJECTED':
      return { label: 'REJECTED (Admin)', tone: 'danger' };
    case 'FACULTY_ACCEPTED':
      return { label: 'FACULTY_ACCEPTED', tone: 'lavender' };
    case 'FACULTY_EDITED':
      return { label: 'FACULTY_EDITED', tone: 'lavender' };
    case 'FACULTY_REJECTED':
      return { label: 'FACULTY_REJECTED', tone: 'mustard' };
    case 'PENDING':
    default:
      return { label: status || 'PENDING', tone: 'mustard' };
  }
}

export function getGenerationStatusTone(status: string): PillTone {
  switch (status) {
    case 'COMPLETED':
      return 'success';
    case 'PARTIALLY_REVIEWED':
      return 'lavender';
    case 'FAILED':
      return 'danger';
    default:
      return 'mustard';
  }
}

export function countProposalProgress(proposals: AiProposalResponse[]) {
  let facultyPending = 0;
  let facultyCompleted = 0;
  let adminResolved = 0;

  for (const proposal of proposals) {
    if (proposal.reviewStatus === 'PENDING') {
      facultyPending += 1;
    } else {
      facultyCompleted += 1;
    }
    if (ADMIN_FINAL_PROPOSAL_STATUSES.has(proposal.reviewStatus)) {
      adminResolved += 1;
    }
  }

  return {
    total: proposals.length,
    facultyPending,
    facultyCompleted,
    adminResolved,
  };
}

export function tryParseJsonObject<T extends object>(
  raw: string | null | undefined,
): { ok: true; data: T } | { ok: false; error: string } {
  if (!raw || !raw.trim()) {
    return { ok: false, error: 'Payload is empty.' };
  }
  try {
    const parsed: unknown = JSON.parse(raw);
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return { ok: false, error: 'Proposal JSON must be an object.' };
    }
    return { ok: true, data: parsed as T };
  } catch (err) {
    return {
      ok: false,
      error: err instanceof Error ? err.message : 'Invalid JSON syntax.',
    };
  }
}

export function formatProposalTypeLabel(type: string): string {
  switch (type) {
    case 'CHAPTER_OUTLINE':
      return 'Chapter Outline';
    case 'LESSON_OUTLINE':
      return 'Lesson Outline';
    case 'MCQ_QUESTION':
      return 'MCQ Assessment Question';
    case 'CODING_PROBLEM':
      return 'Java 21 Coding Problem';
    default:
      return type;
  }
}
