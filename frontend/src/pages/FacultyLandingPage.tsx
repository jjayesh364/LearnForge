import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BookOpen } from 'lucide-react';
import { AlertBanner } from '../components/AlertBanner';
import { workspaceService } from '../services/workspaceService';

export function FacultyLandingPage() {
  useEffect(() => {
    document.title = 'Faculty Workspace | University Assessment Platform';
  }, []);

  const { data, isLoading, error } = useQuery({
    queryKey: ['faculty', 'overview'],
    queryFn: () => workspaceService.getFacultyOverview(),
  });

  return (
    <div className="mx-auto max-w-3xl space-y-6">
      <div className="rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <div className="flex items-center gap-3">
          <BookOpen className="h-6 w-6 text-navy-900" aria-hidden="true" />
          <h1 className="text-2xl font-bold text-slate-900">Faculty Workspace</h1>
        </div>
        {isLoading ? (
          <p role="status" aria-live="polite" className="mt-4 text-sm text-slate-600">
            Loading faculty workspace...
          </p>
        ) : error ? (
          <div className="mt-4">
            <AlertBanner
              variant="error"
              message={error instanceof Error ? error.message : 'Unable to verify faculty authorization.'}
            />
          </div>
        ) : (
          <div className="mt-4 space-y-3 text-sm text-slate-700">
            <p>{data?.message}</p>
            <p className="inline-block rounded-md bg-slate-100 px-2.5 py-1 font-mono text-xs text-slate-700">
              Verified Server Role: {data?.role} ({data?.phaseStatus})
            </p>
          </div>
        )}
      </div>
    </div>
  );
}
