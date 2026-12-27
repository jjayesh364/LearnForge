import { useEffect, useMemo, useState } from 'react';
import { useQueries, useQuery } from '@tanstack/react-query';
import { GraduationCap } from 'lucide-react';
import { SearchBar } from '../../components/ui/PortalPrimitives';
import { StudentCourseCard } from '../../components/student/StudentCourseCard';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { cn } from '../../lib/cn';
import { formatStudentApiError } from '../../lib/safeContent';
import { studentLearningService } from '../../services/studentLearningService';
import type { StudentWorkspaceResponse } from '../../types/api';

export function StudentCoursesPage() {
  const [search, setSearch] = useState('');
  const [filter, setFilter] = useState<'ALL' | 'ACTIVE' | 'PAST'>('ALL');

  useEffect(() => {
    document.title = 'My Courses | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const workspaceQueries = useQueries({
    queries: offerings.map((o) => ({
      queryKey: ['student', 'workspace', o.offeringId],
      queryFn: () => studentLearningService.getWorkspace(o.offeringId),
      enabled: offerings.length > 0,
    })),
  });

  const workspaceMap = useMemo(() => {
    const map = new Map<string, StudentWorkspaceResponse>();
    offerings.forEach((o, idx) => {
      const ws = workspaceQueries[idx]?.data;
      if (ws) map.set(o.offeringId, ws);
    });
    return map;
  }, [offerings, workspaceQueries]);

  const filteredOfferings = useMemo(() => {
    const q = search.trim().toLowerCase();
    return offerings.filter((o) => {
      if (filter === 'ACTIVE' && !o.accessibleForLearning) return false;
      if (filter === 'PAST' && o.accessibleForLearning) return false;
      if (!q) return true;
      return (
        (o.courseCode ?? '').toLowerCase().includes(q) ||
        (o.courseTitle ?? '').toLowerCase().includes(q) ||
        o.offeringTitle.toLowerCase().includes(q) ||
        o.academicTerm.toLowerCase().includes(q)
      );
    });
  }, [offerings, filter, search]);

  if (offeringsQuery.isLoading) {
    return <LoadingState label="Loading your enrolled courses..." rows={4} />;
  }

  if (offeringsQuery.error) {
    return (
      <ErrorState
        message={formatStudentApiError(offeringsQuery.error, 'Unable to load your courses.')}
      />
    );
  }

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div>
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">My Courses</h1>
        <p className="mt-1 text-sm text-charcoal-muted">
          Browse your enrolled courses, track chapter completion, and resume learning.
        </p>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <SearchBar
          value={search}
          onChange={setSearch}
          placeholder="Search courses by code, title, or term..."
          ariaLabel="Search enrolled courses"
          className="flex-1"
        />
        <div className="flex items-center gap-1.5" role="group" aria-label="Filter courses">
          {(['ALL', 'ACTIVE', 'PAST'] as const).map((tab) => (
            <button
              key={tab}
              type="button"
              aria-pressed={filter === tab}
              onClick={() => setFilter(tab)}
              className={cn(
                'rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors',
                filter === tab
                  ? 'bg-lavender text-cream'
                  : 'border border-sand-line bg-cream text-charcoal-muted hover:text-charcoal',
              )}
            >
              {tab === 'ALL' ? 'All' : tab === 'ACTIVE' ? 'Active' : 'Past'}
            </button>
          ))}
        </div>
      </div>

      {filteredOfferings.length === 0 ? (
        <EmptyState
          icon={<GraduationCap className="h-6 w-6" aria-hidden="true" />}
          title="No matching courses"
          description={
            offerings.length === 0
              ? 'You are not enrolled in any course offerings yet.'
              : 'Try clearing your search or switching the status filter.'
          }
        />
      ) : (
        <div className="space-y-3">
          {filteredOfferings.map((offering) => (
            <StudentCourseCard
              key={offering.offeringId}
              offering={offering}
              workspace={workspaceMap.get(offering.offeringId)}
            />
          ))}
        </div>
      )}
    </div>
  );
}
