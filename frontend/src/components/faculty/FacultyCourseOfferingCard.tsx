import { ArrowRight, BookOpen, Code2, ListChecks, Users } from 'lucide-react';
import { Link } from 'react-router-dom';
import { cn } from '../../lib/cn';
import type { OfferingResponse } from '../../types/api';

export interface FacultyCourseOfferingCardProps {
  offering: OfferingResponse;
  studentCount?: number | null;
  chapterCount?: number | null;
  assessmentCount?: number | null;
  onOpenOffering?: (offeringId: string) => void;
  controlPlaneTo: string;
  isSelected?: boolean;
}

function getOfferingStatusBadge(status: string): { label: string; classes: string } {
  const normalized = status.toUpperCase();
  if (normalized === 'ACTIVE') {
    return {
      label: 'Active',
      classes: 'bg-olive-tint text-olive border-olive-border',
    };
  }
  if (normalized === 'UPCOMING' || normalized === 'PLANNED' || normalized === 'DRAFT') {
    return {
      label: 'Upcoming',
      classes: 'bg-mustard-tint text-[#8C6200] border-[#E8CF88]',
    };
  }
  if (normalized === 'COMPLETED' || normalized === 'ARCHIVED') {
    return {
      label: 'Completed',
      classes: 'bg-lavender-tint text-lavender-deep border-lavender-border',
    };
  }
  return {
    label: status,
    classes: 'bg-sand text-charcoal-muted border-sand-strong',
  };
}

export function FacultyCourseOfferingCard({
  offering,
  studentCount,
  chapterCount,
  assessmentCount,
  onOpenOffering,
  controlPlaneTo,
  isSelected = false,
}: FacultyCourseOfferingCardProps) {
  const statusBadge = getOfferingStatusBadge(offering.status);

  return (
    <div
      className={cn(
        'group flex flex-col gap-4 rounded-2xl border bg-cream p-4 transition-all duration-200 hover:-translate-y-0.5 hover:shadow-sm lg:flex-row lg:items-center lg:justify-between',
        isSelected ? 'border-lavender bg-lavender-tint/20 shadow-sm' : 'border-sand-line',
      )}
    >
      {/* Left: Course icon + core details */}
      <div className="flex min-w-0 items-start gap-3.5 sm:items-center">
        <div
          aria-hidden="true"
          className="flex h-12 w-12 shrink-0 items-center justify-center rounded-xl border border-lavender-border bg-lavender-tint text-lavender-deep transition-transform duration-200 group-hover:scale-105"
        >
          <Code2 className="h-5 w-5" />
        </div>
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2 text-xs text-charcoal-muted">
            <span className="font-mono font-semibold text-charcoal">{offering.courseCode}</span>
            <span aria-hidden="true">·</span>
            <span>{offering.academicTerm}</span>
            <span
              className={cn(
                'inline-flex items-center rounded-full border px-2 py-0.5 text-[11px] font-semibold',
                statusBadge.classes,
              )}
            >
              {statusBadge.label}
            </span>
          </div>
          <h3 className="mt-0.5 truncate font-display text-base font-bold text-charcoal-ink">
            {offering.title}
          </h3>
          <p className="mt-0.5 truncate text-xs text-charcoal-muted">
            {offering.courseTitle} <span aria-hidden="true">·</span> Version {offering.currentVersionNumber}
          </p>
        </div>
      </div>

      {/* Right: Useful stats + primary Control Plane action */}
      <div className="flex flex-wrap items-center justify-between gap-3 border-t border-sand-line/70 pt-3 lg:border-t-0 lg:pt-0">
        <div className="flex flex-wrap items-center gap-4 text-xs font-medium text-charcoal-muted">
          <span className="inline-flex items-center gap-1.5">
            <Users className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
            <span>{studentCount !== undefined && studentCount !== null ? `${studentCount} Students` : 'Roster'}</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <ListChecks className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
            <span>{chapterCount !== undefined && chapterCount !== null ? `${chapterCount} Chapters` : 'Curriculum'}</span>
          </span>
          <span className="inline-flex items-center gap-1.5">
            <BookOpen className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
            <span>
              {assessmentCount !== undefined && assessmentCount !== null
                ? `${assessmentCount} Assessments`
                : 'Assessments'}
            </span>
          </span>
        </div>

        <div className="flex items-center gap-2">
          {onOpenOffering ? (
            <button
              type="button"
              onClick={() => onOpenOffering(offering.id)}
              className={cn(
                'rounded-xl border px-3 py-1.5 text-xs font-semibold transition-colors',
                isSelected
                  ? 'border-lavender bg-lavender text-cream'
                  : 'border-sand-strong bg-sand-soft text-charcoal hover:bg-sand',
              )}
            >
              {isSelected ? 'Selected' : 'Inspect'}
            </button>
          ) : null}
          <Link
            to={controlPlaneTo}
            className="inline-flex items-center gap-1.5 rounded-xl border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal transition-colors hover:border-lavender hover:bg-lavender-tint/40"
          >
            <span>Control Plane</span>
            <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
          </Link>
        </div>
      </div>
    </div>
  );
}
