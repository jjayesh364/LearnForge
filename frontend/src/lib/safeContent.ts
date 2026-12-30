import { ApiClientError } from '../api/client';

export const MAX_CODING_SOURCE_BYTES = 65_536;

export function isSafeHttpUrl(rawUrl: string | null | undefined): boolean {
  if (!rawUrl || !rawUrl.trim()) {
    return false;
  }
  try {
    const parsed = new URL(rawUrl.trim());
    return parsed.protocol === 'http:' || parsed.protocol === 'https:';
  } catch {
    return false;
  }
}

export function getUtf8ByteLength(value: string): number {
  return new TextEncoder().encode(value).length;
}

export function generateUuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  if (typeof crypto !== 'undefined' && typeof crypto.getRandomValues === 'function') {
    const bytes = new Uint8Array(16);
    crypto.getRandomValues(bytes);
    bytes[6] = (bytes[6] & 0x0f) | 0x40;
    bytes[8] = (bytes[8] & 0x3f) | 0x80;
    const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
  }
  const rand = Math.random().toString(16).slice(2).padEnd(12, '0');
  return `00000000-0000-4000-8000-${rand.slice(0, 12)}`;
}

export function formatStudentApiError(error: unknown, fallbackMessage: string): string {
  if (error instanceof ApiClientError) {
    if (error.status === 401) {
      return 'Your session has expired. Please sign in again.';
    }
    if (error.status === 403) {
      return "You don't currently have permission to access this content.";
    }
    if (error.status === 409) {
      if (error.message && !/worker|execution|lease|idempoten/i.test(error.message)) {
        return error.message;
      }
      return 'You already have a submission being checked. Please wait a moment and try again.';
    }
    if (/worker|docker|sandbox/i.test(error.message || '')) {
      return 'Your submission could not be checked right now. Please try again shortly.';
    }
    if (error.fieldErrors) {
      const first = Object.values(error.fieldErrors)[0];
      if (first) return first;
    }
    return error.message || fallbackMessage;
  }
  if (error instanceof Error && error.message) {
    if (/worker|docker|sandbox/i.test(error.message)) {
      return 'Your submission could not be checked right now. Please try again shortly.';
    }
    return error.message;
  }
  return fallbackMessage;
}

export function formatStudentCodingStatus(status: string | null | undefined, passed?: boolean | null): string {
  if (passed || status === 'PASSED') return 'Passed';
  if (status === 'QUEUED') return 'Waiting to be checked';
  if (status === 'COMPILING' || status === 'RUNNING') return 'Checking your submission';
  if (status === 'CANCELLED') return 'Cancelled';
  if (status === 'WRONG_ANSWER') return 'Incorrect output';
  if (status === 'COMPILATION_ERROR') return 'Compilation error';
  if (status === 'TIME_LIMIT_EXCEEDED') return 'Time limit exceeded';
  if (status === 'RUNTIME_ERROR') return 'Runtime error';
  if (status === 'FAILED') return 'Submission unsuccessful';
  return 'Submitted';
}

export function formatFriendlyValidationSummary(summary: string | null | undefined): string {
  if (!summary) return '';
  if (/waited\s+\d+s?\s+in\s+queue\s+without\s+being\s+claimed/i.test(summary)) {
    return 'Code checking is taking longer than expected. Please retry in a moment.';
  }
  if (/execution\s+worker\s+unavailable|worker\s+lease\s+expired/i.test(summary)) {
    return 'Code checking is temporarily unavailable. Please try again shortly.';
  }
  return summary
    .replace(/isolated\s+Java\s+21\s+(?:Docker\s+)?(?:execution\s+)?worker/gi, 'automated Java 21 code checker')
    .replace(/Java\s+21\s+execution\s+worker/gi, 'automated Java 21 code checker')
    .replace(/Java\s+21\s+worker/gi, 'Java 21 code checker');
}

export function formatStudentUnlockMessage(unlocked: boolean, reasonCode?: string | null): string {
  if (unlocked) {
    return 'This chapter is now unlocked and ready for you to start.';
  }
  if (reasonCode === 'MISSING_CODING_PASS') {
    return 'Pass the coding assessment in the previous chapter to unlock this chapter.';
  }
  if (reasonCode === 'MISSING_QUIZ_PASS') {
    return 'Pass the quiz in the previous chapter to unlock this chapter.';
  }
  return 'Pass both the quiz and coding assessment in the previous chapter to unlock this chapter.';
}

export function formatDateTime(iso: string | null | undefined): string {
  if (!iso) return '—';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  return date.toLocaleString(undefined, {
    dateStyle: 'medium',
    timeStyle: 'short',
  });
}
