import { useEffect, useMemo } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { Layers, ShieldCheck, Sparkles } from 'lucide-react';
import { CourseCurriculumStudio } from '../../components/studio/CourseCurriculumStudio';
import { buttonClasses } from '../../components/ui/Button';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { cn } from '../../lib/cn';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';

export function FacultyDraftStudioPage() {
  useEffect(() => {
    document.title = 'Draft Studio | LearnForge';
  }, []);

  const coursesQuery = useQuery({
    queryKey: ['faculty', 'courses'],
    queryFn: () => facultyControlPlaneService.listVisibleCourses(),
  });

  const editPermsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const activePerms = useMemo(
    () => (editPermsQuery.data ?? []).filter((p) => p.status === 'ACTIVE'),
    [editPermsQuery.data],
  );

  const permittedCourseIds = useMemo(
    () => new Set(activePerms.map((p) => p.courseId)),
    [activePerms],
  );

  const permittedCourses = useMemo(
    () => (coursesQuery.data ?? []).filter((c) => permittedCourseIds.has(c.id)),
    [coursesQuery.data, permittedCourseIds],
  );

  if (coursesQuery.isLoading || editPermsQuery.isLoading) {
    return <LoadingState label="Loading permitted Draft Studio workspaces..." rows={4} />;
  }

  if (coursesQuery.isError || editPermsQuery.isError) {
    return (
      <ErrorState
        message="Unable to load Draft Studio permissions or courses."
      />
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-sand-line bg-gradient-to-r from-[#F4EEFB] via-cream to-sand-soft p-5">
        <div>
          <div className="flex items-center gap-2">
            <StatusPill label="DRAFT Workspace" tone="mustard" />
            <span className="text-xs text-charcoal-muted">
              {permittedCourses.length} permitted course{permittedCourses.length === 1 ? '' : 's'}
            </span>
          </div>
          <h1 className="mt-1 font-display text-2xl font-extrabold text-charcoal-ink">
            Draft Studio
          </h1>
          <p className="mt-0.5 text-sm text-charcoal-muted">
            Edit chapters, lessons, learning materials, and assessments on Admin-authorized DRAFT course versions. Published versions remain immutable.
          </p>
        </div>
        <Link
          to="/faculty/ai-review"
          className={cn(buttonClasses({ variant: 'outline', size: 'sm' }), 'rounded-xl')}
        >
          <Sparkles className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
          <span>Open AI Proposal Review</span>
        </Link>
      </div>

      {permittedCourses.length === 0 ? (
        <EmptyState
          icon={<ShieldCheck className="h-6 w-6" aria-hidden="true" />}
          title="No active DRAFT edit permissions"
          description="Administrators can grant scoped, optionally expiring DRAFT edit access per course or course version."
          action={
            <Link
              to="/faculty/courses"
              className={buttonClasses({ variant: 'outline', size: 'sm' })}
            >
              <Layers className="h-4 w-4" aria-hidden="true" />
              <span>Browse Published Courses</span>
            </Link>
          }
        />
      ) : (
        <div className="space-y-5">
          {permittedCourses.map((course) => (
            <div
              key={course.id}
              className="rounded-2xl border border-sand-line bg-cream p-5 shadow-sm"
            >
              <CourseCurriculumStudio mode="FACULTY_DRAFT" course={course} />
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
