import {
  Activity,
  ArrowRight,
  CalendarClock,
  CheckCircle2,
  Clock,
  Code2,
  FileCheck2,
  Sparkles,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { cn } from '../../lib/cn';

export interface StudentUpcomingAssessmentItem {
  id: string;
  offeringId: string;
  title: string;
  courseLabel: string;
  chapterLabel: string;
  assessmentType: 'QUIZ' | 'CODING';
  dueAt: string;
  completed: boolean;
}

export interface StudentActivityItem {
  id: string;
  description: string;
  courseLabel: string;
  timestamp: string;
  kind: 'quiz' | 'coding' | 'unlock';
}

function getDeadlineBadge(dueAt: string, completed: boolean): {
  label: string;
  classes: string;
} {
  if (completed) {
    return {
      label: 'Completed',
      classes: 'bg-olive-tint text-olive border-olive-border',
    };
  }
  const due = new Date(dueAt);
  if (Number.isNaN(due.getTime())) {
    return {
      label: 'Upcoming',
      classes: 'bg-lavender-tint text-lavender-deep border-lavender-border',
    };
  }
  const diffMs = due.getTime() - Date.now();
  const diffHours = Math.round(diffMs / (1000 * 60 * 60));
  const diffDays = Math.ceil(diffMs / (1000 * 60 * 60 * 24));

  if (diffMs < 0) {
    return {
      label: 'Overdue',
      classes: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (diffHours <= 24) {
    return {
      label: 'Due Tomorrow',
      classes: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (diffDays <= 3) {
    return {
      label: `Due in ${diffDays} days`,
      classes: 'bg-mustard-tint text-[#8C6200] border-[#E8CF88]',
    };
  }
  return {
    label: `Due in ${diffDays} days`,
    classes: 'bg-lavender-tint text-lavender-deep border-lavender-border',
  };
}

function formatRelative(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return iso;
  const diffSec = Math.max(0, Math.floor((Date.now() - date.getTime()) / 1000));
  if (diffSec < 60) return 'Just now';
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin} min${diffMin === 1 ? '' : 's'} ago`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr} hour${diffHr === 1 ? '' : 's'} ago`;
  const diffDays = Math.floor(diffHr / 24);
  if (diffDays < 7) return `${diffDays} day${diffDays === 1 ? '' : 's'} ago`;
  return date.toLocaleDateString();
}

export function StudentTermCard({ academicTerm }: { academicTerm?: string | null }) {
  const formattedDate = new Date().toLocaleDateString(undefined, {
    weekday: 'short',
    day: 'numeric',
    month: 'short',
    year: 'numeric',
  });

  return (
    <div className="flex items-center gap-3 rounded-2xl border border-[#DFD2F2] bg-gradient-to-r from-[#F4EEFB] to-[#FAF6FE] p-3.5">
      <div
        aria-hidden="true"
        className="flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-cream text-lavender-deep shadow-sm"
      >
        <CalendarClock className="h-5 w-5" />
      </div>
      <div className="min-w-0">
        <p className="font-display text-sm font-bold text-charcoal-ink">{formattedDate}</p>
        <p className="truncate text-xs text-charcoal-muted">
          {academicTerm ? `Enrolled Term · ${academicTerm}` : 'Student Learning Hub'}
        </p>
      </div>
    </div>
  );
}

export function StudentUpcomingAssessmentsPanel({
  items,
  isLoading,
}: {
  items: StudentUpcomingAssessmentItem[];
  isLoading: boolean;
}) {
  return (
    <section
      aria-label="Upcoming Assessments"
      className="rounded-2xl border border-sand-line bg-cream p-4 shadow-sm"
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Clock className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
          <h2 className="font-display text-base font-bold text-charcoal-ink">
            Upcoming Assessments
          </h2>
        </div>
        <Link
          to="/student/assessments"
          className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
        >
          <span>View All</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </Link>
      </div>

      {isLoading ? (
        <div className="mt-3 space-y-2.5">
          {[1, 2, 3].map((i) => (
            <div key={i} className="h-14 animate-pulse rounded-xl bg-sand-soft" />
          ))}
        </div>
      ) : items.length === 0 ? (
        <div className="mt-3 rounded-xl border border-dashed border-sand-strong bg-sand-soft/50 p-4 text-center">
          <p className="text-xs font-semibold text-charcoal">No upcoming deadlines</p>
          <p className="mt-0.5 text-xs text-charcoal-muted">
            Assessments with chapter due dates appear here automatically.
          </p>
        </div>
      ) : (
        <ul className="mt-3 space-y-2.5">
          {items.slice(0, 4).map((item) => {
            const badge = getDeadlineBadge(item.dueAt, item.completed);
            return (
              <li key={item.id}>
                <Link
                  to={`/student/offerings/${item.offeringId}`}
                  className="flex items-center justify-between gap-2.5 rounded-xl border border-sand-line/80 bg-sand-soft/45 p-2.5 transition-colors hover:border-lavender-border hover:bg-lavender-tint/25"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <span
                      aria-hidden="true"
                      className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-lavender-tint text-lavender-deep"
                    >
                      {item.assessmentType === 'CODING' ? (
                        <Code2 className="h-4 w-4" />
                      ) : (
                        <FileCheck2 className="h-4 w-4" />
                      )}
                    </span>
                    <div className="min-w-0">
                      <p className="truncate text-xs font-semibold text-charcoal">{item.title}</p>
                      <p className="truncate text-[11px] text-charcoal-muted">
                        {item.courseLabel} · {item.chapterLabel}
                      </p>
                    </div>
                  </div>
                  <span
                    className={cn(
                      'shrink-0 rounded-full border px-2 py-0.5 text-[11px] font-semibold',
                      badge.classes,
                    )}
                  >
                    {badge.label}
                  </span>
                </Link>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}

export function StudentRecentActivityPanel({
  items,
  isLoading,
}: {
  items: StudentActivityItem[];
  isLoading: boolean;
}) {
  return (
    <section
      aria-label="Recent Activity"
      className="rounded-2xl border border-sand-line bg-cream p-4 shadow-sm"
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Activity className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
          <h2 className="font-display text-base font-bold text-charcoal-ink">Recent Activity</h2>
        </div>
        <Link
          to="/student/results"
          className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
        >
          <span>View All</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </Link>
      </div>

      {isLoading ? (
        <div className="mt-3 space-y-2.5">
          {[1, 2, 3].map((i) => (
            <div key={i} className="h-11 animate-pulse rounded-xl bg-sand-soft" />
          ))}
        </div>
      ) : items.length === 0 ? (
        <div className="mt-3 rounded-xl border border-dashed border-sand-strong bg-sand-soft/50 p-4 text-center">
          <CheckCircle2 className="mx-auto h-5 w-5 text-charcoal-subtle" aria-hidden="true" />
          <p className="mt-1.5 text-xs font-semibold text-charcoal">No recent activity yet</p>
          <p className="mt-0.5 text-xs text-charcoal-muted">
            Your quiz attempts, coding submissions, and chapter unlocks appear here.
          </p>
        </div>
      ) : (
        <ol className="relative mt-3 space-y-3 before:absolute before:bottom-2 before:left-[9px] before:top-2 before:w-px before:bg-sand-line">
          {items.slice(0, 5).map((item) => (
            <li key={item.id} className="relative flex items-start gap-3 pl-1">
              <span
                aria-hidden="true"
                className={cn(
                  'relative z-10 mt-1 flex h-4 w-4 shrink-0 items-center justify-center rounded-full ring-4 ring-cream',
                  item.kind === 'quiz'
                    ? 'bg-mustard'
                    : item.kind === 'coding'
                      ? 'bg-olive'
                      : 'bg-lavender',
                )}
              />
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <Sparkles className="h-3 w-3 shrink-0 text-lavender-deep" aria-hidden="true" />
                  <p className="truncate text-xs font-semibold text-charcoal">{item.description}</p>
                </div>
                <p className="mt-0.5 text-[11px] text-charcoal-muted">
                  {item.courseLabel} · {formatRelative(item.timestamp)}
                </p>
              </div>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}
