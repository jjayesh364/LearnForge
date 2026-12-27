import { ArrowRight, BookOpen, CalendarClock, Lock } from 'lucide-react';
import { Link } from 'react-router-dom';
import { ProgressBar } from '../ui/PortalPrimitives';
import { cn } from '../../lib/cn';
import { formatDateTime } from '../../lib/safeContent';
import type { StudentOfferingSummaryResponse, StudentWorkspaceResponse } from '../../types/api';

function getCourseStatusBadge(offering: StudentOfferingSummaryResponse): {
  label: string;
  classes: string;
} {
  if (offering.accessibleForLearning) {
    return {
      label: 'Active',
      classes: 'bg-olive-tint text-olive border-olive-border',
    };
  }
  if (offering.enrollmentStatus === 'DROPPED') {
    return {
      label: 'Withdrawn',
      classes: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (offering.enrollmentStatus === 'TRANSFERRED_OUT') {
    return {
      label: 'Transferred',
      classes: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (offering.offeringStatus === 'ARCHIVED') {
    return {
      label: 'Archived',
      classes: 'bg-sand text-charcoal-muted border-sand-strong',
    };
  }
  return {
    label: 'Completed',
    classes: 'bg-lavender-tint text-lavender-deep border-lavender-border',
  };
}

export function StudentCourseCard({
  offering,
  workspace,
}: {
  offering: StudentOfferingSummaryResponse;
  workspace?: StudentWorkspaceResponse;
}) {
  const status = getCourseStatusBadge(offering);
  const completedCount = workspace?.completedChapters ?? 0;
  const totalCount = workspace?.totalChapters ?? 0;
  const progressPct = totalCount > 0 ? Math.round((completedCount / totalCount) * 100) : 0;

  const unlockedChapters = workspace?.chapters.filter((c) => c.unlocked) ?? [];
  const currentChapter =
    unlockedChapters[unlockedChapters.length - 1] ?? workspace?.chapters[0] ?? null;

  const nextDeadline = useMemoDeadline(workspace);

  return (
    <div
      className={cn(
        'group flex flex-col gap-4 rounded-2xl border bg-cream p-4 transition-all duration-200 hover:-translate-y-0.5 hover:shadow-sm lg:flex-row lg:items-center lg:justify-between',
        offering.accessibleForLearning ? 'border-sand-line' : 'border-sand-line/80 bg-sand-soft/50',
      )}
    >
      <div className="flex min-w-0 items-start gap-3.5 sm:items-center">
        <div
          aria-hidden="true"
          className={cn(
            'flex h-12 w-12 shrink-0 items-center justify-center rounded-xl border transition-transform duration-200 group-hover:scale-105',
            offering.accessibleForLearning
              ? 'border-lavender-border bg-lavender-tint text-lavender-deep'
              : 'border-sand-strong bg-sand text-charcoal-muted',
          )}
        >
          {offering.accessibleForLearning ? (
            <BookOpen className="h-5 w-5" />
          ) : (
            <Lock className="h-5 w-5" />
          )}
        </div>

        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2 text-xs text-charcoal-muted">
            <span className="font-mono font-semibold text-charcoal">
              {offering.courseCode ?? 'COURSE'}
            </span>
            <span aria-hidden="true">·</span>
            <span>{offering.academicTerm}</span>
            <span
              className={cn(
                'inline-flex items-center rounded-full border px-2 py-0.5 text-[11px] font-semibold',
                status.classes,
              )}
            >
              {status.label}
            </span>
          </div>
          <h3 className="mt-0.5 truncate font-display text-base font-bold text-charcoal-ink">
            {offering.courseTitle ?? offering.offeringTitle}
          </h3>
          <p className="mt-0.5 truncate text-xs text-charcoal-muted">
            {offering.offeringTitle}
            {currentChapter ? (
              <>
                {' '}
                · Chapter {currentChapter.chapterOrder} · {currentChapter.title}
              </>
            ) : null}
          </p>
          {nextDeadline ? (
            <p className="mt-1 inline-flex items-center gap-1 text-[11px] font-medium text-charcoal-muted">
              <CalendarClock className="h-3 w-3 text-lavender-deep" aria-hidden="true" />
              <span>Next deadline: {formatDateTime(nextDeadline)}</span>
            </p>
          ) : null}
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-4 border-t border-sand-line/70 pt-3 lg:border-t-0 lg:pt-0">
        {workspace ? (
          <div className="min-w-[170px] flex-1 lg:flex-none">
            <div className="flex items-center justify-between text-xs">
              <span className="text-charcoal-muted">
                {completedCount} of {totalCount} chapters completed
              </span>
              <span className="ml-2 font-semibold text-charcoal">{progressPct}%</span>
            </div>
            <ProgressBar className="mt-1.5" value={progressPct} tone="lavender" />
          </div>
        ) : null}

        <Link
          to={`/student/offerings/${offering.offeringId}`}
          className={cn(
            'inline-flex items-center gap-1.5 rounded-xl px-3.5 py-2 text-xs font-semibold transition-colors',
            offering.accessibleForLearning
              ? 'bg-charcoal text-cream hover:bg-charcoal-ink'
              : 'border border-sand-strong bg-cream text-charcoal hover:bg-sand',
          )}
        >
          <span>{offering.accessibleForLearning ? 'Continue Learning' : 'View Past Results'}</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </Link>
      </div>
    </div>
  );
}

function useMemoDeadline(workspace?: StudentWorkspaceResponse): string | null {
  if (!workspace) return null;
  const upcoming = workspace.chapters
    .map((c) => c.deadline?.dueAt)
    .filter((d): d is string => Boolean(d))
    .sort((a, b) => new Date(a).getTime() - new Date(b).getTime());
  return upcoming[0] ?? null;
}
