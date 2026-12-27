import {
  Activity,
  ArrowRight,
  CalendarClock,
  CheckCircle2,
  Clock,
  Code2,
  FileCheck2,
  Sparkles,
  Users,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import { cn } from '../../lib/cn';

export interface FacultyDeadlineSummaryItem {
  id: string;
  offeringId: string;
  courseCode: string;
  chapterTitle: string;
  dueAt: string;
  blockAfterDeadline: boolean;
}

export interface FacultyActivityItem {
  id: string;
  description: string;
  courseLabel?: string;
  timestamp: string;
  kind: 'quiz' | 'coding' | 'enrollment' | 'offering';
}

function getDeadlineTiming(dueAtIso: string): {
  label: string;
  toneClasses: string;
} {
  const due = new Date(dueAtIso);
  if (Number.isNaN(due.getTime())) {
    return {
      label: 'Scheduled',
      toneClasses: 'bg-lavender-tint text-lavender-deep border-lavender-border',
    };
  }
  const diffMs = due.getTime() - Date.now();
  const diffHours = Math.round(diffMs / (1000 * 60 * 60));
  const diffDays = Math.ceil(diffMs / (1000 * 60 * 60 * 24));

  if (diffMs < 0) {
    return {
      label: 'Overdue',
      toneClasses: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (diffHours <= 24) {
    return {
      label: diffHours <= 1 ? 'Due in <1 hr' : 'Due Tomorrow',
      toneClasses: 'bg-terracotta-tint text-terracotta border-terracotta-border',
    };
  }
  if (diffDays <= 3) {
    return {
      label: `Due in ${diffDays} days`,
      toneClasses: 'bg-mustard-tint text-[#8C6200] border-[#E8CF88]',
    };
  }
  return {
    label: `Due in ${diffDays} days`,
    toneClasses: 'bg-lavender-tint text-lavender-deep border-lavender-border',
  };
}

function formatRelativeTime(iso: string): string {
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

export function FacultyTermCard({ academicTerm }: { academicTerm?: string | null }) {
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
          {academicTerm ? `Active Term · ${academicTerm}` : 'Academic Workspace'}
        </p>
      </div>
    </div>
  );
}

export function UpcomingDeadlinesPanel({
  deadlines,
  isLoading,
  viewAllTo,
}: {
  deadlines: FacultyDeadlineSummaryItem[];
  isLoading: boolean;
  viewAllTo: string;
}) {
  return (
    <section
      aria-label="Upcoming Deadlines"
      className="rounded-2xl border border-sand-line bg-cream p-4 shadow-sm"
    >
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-2">
          <Clock className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
          <h2 className="font-display text-base font-bold text-charcoal-ink">Upcoming Deadlines</h2>
        </div>
        <Link
          to={viewAllTo}
          className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
        >
          <span>View All</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </Link>
      </div>

      {isLoading ? (
        <div className="mt-3 space-y-2.5">
          {[1, 2, 3].map((idx) => (
            <div key={idx} className="h-14 animate-pulse rounded-xl bg-sand-soft" />
          ))}
        </div>
      ) : deadlines.length === 0 ? (
        <div className="mt-3 rounded-xl border border-dashed border-sand-strong bg-sand-soft/50 p-4 text-center">
          <p className="text-xs font-semibold text-charcoal">No chapter deadlines set</p>
          <p className="mt-0.5 text-xs text-charcoal-muted">
            Configure chapter due dates in Course Control Plane.
          </p>
        </div>
      ) : (
        <ul className="mt-3 space-y-2.5">
          {deadlines.slice(0, 4).map((item) => {
            const timing = getDeadlineTiming(item.dueAt);
            return (
              <li key={item.id}>
                <Link
                  to={`/faculty/courses?offeringId=${encodeURIComponent(item.offeringId)}&tab=deadlines`}
                  className="flex items-center justify-between gap-2.5 rounded-xl border border-sand-line/80 bg-sand-soft/45 p-2.5 transition-colors hover:border-lavender-border hover:bg-lavender-tint/25"
                >
                  <div className="flex min-w-0 items-center gap-2.5">
                    <span
                      aria-hidden="true"
                      className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-lavender-tint text-lavender-deep"
                    >
                      <Code2 className="h-4 w-4" />
                    </span>
                    <div className="min-w-0">
                      <p className="truncate text-xs font-semibold text-charcoal">
                        {item.chapterTitle}
                      </p>
                      <p className="truncate text-[11px] text-charcoal-muted">
                        {item.courseCode} · {new Date(item.dueAt).toLocaleDateString()}
                      </p>
                    </div>
                  </div>
                  <span
                    className={cn(
                      'shrink-0 rounded-full border px-2 py-0.5 text-[11px] font-semibold',
                      timing.toneClasses,
                    )}
                  >
                    {timing.label}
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

export function RecentActivityPanel({
  activities,
  isLoading,
  viewAllTo,
}: {
  activities: FacultyActivityItem[];
  isLoading: boolean;
  viewAllTo: string;
}) {
  const iconFor = (kind: FacultyActivityItem['kind']) => {
    if (kind === 'quiz') return <FileCheck2 className="h-3.5 w-3.5 text-mustard-deep" />;
    if (kind === 'coding') return <Code2 className="h-3.5 w-3.5 text-lavender-deep" />;
    if (kind === 'enrollment') return <Users className="h-3.5 w-3.5 text-olive" />;
    return <Sparkles className="h-3.5 w-3.5 text-lavender" />;
  };

  const dotFor = (kind: FacultyActivityItem['kind']) => {
    if (kind === 'quiz') return 'bg-mustard';
    if (kind === 'coding') return 'bg-lavender-deep';
    if (kind === 'enrollment') return 'bg-olive';
    return 'bg-lavender';
  };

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
          to={viewAllTo}
          className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
        >
          <span>View All</span>
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </Link>
      </div>

      {isLoading ? (
        <div className="mt-3 space-y-2.5">
          {[1, 2, 3].map((idx) => (
            <div key={idx} className="h-11 animate-pulse rounded-xl bg-sand-soft" />
          ))}
        </div>
      ) : activities.length === 0 ? (
        <div className="mt-3 rounded-xl border border-dashed border-sand-strong bg-sand-soft/50 p-4 text-center">
          <CheckCircle2 className="mx-auto h-5 w-5 text-charcoal-subtle" aria-hidden="true" />
          <p className="mt-1.5 text-xs font-semibold text-charcoal">No recent activity yet</p>
          <p className="mt-0.5 text-xs text-charcoal-muted">
            Enrollments, submissions, and offering updates appear here as students engage.
          </p>
        </div>
      ) : (
        <ol className="relative mt-3 space-y-3 before:absolute before:bottom-2 before:left-[9px] before:top-2 before:w-px before:bg-sand-line">
          {activities.slice(0, 5).map((item) => (
            <li key={item.id} className="relative flex items-start gap-3 pl-1">
              <span
                aria-hidden="true"
                className={cn(
                  'relative z-10 mt-1 flex h-4 w-4 shrink-0 items-center justify-center rounded-full ring-4 ring-cream',
                  dotFor(item.kind),
                )}
              >
                <span className="sr-only">{item.kind}</span>
              </span>
              <div className="min-w-0 flex-1">
                <div className="flex items-center gap-1.5">
                  <span aria-hidden="true">{iconFor(item.kind)}</span>
                  <p className="truncate text-xs font-semibold text-charcoal">{item.description}</p>
                </div>
                <p className="mt-0.5 text-[11px] text-charcoal-muted">
                  {item.courseLabel ? `${item.courseLabel} · ` : ''}
                  {formatRelativeTime(item.timestamp)}
                </p>
              </div>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}
