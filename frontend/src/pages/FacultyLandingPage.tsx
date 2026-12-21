import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowUpRight, BookOpen, Code2, FileSpreadsheet, KeyRound, Sparkles } from 'lucide-react';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { VerificationBadge } from '../components/StatusBadge';
import { buttonClasses } from '../components/ui/Button';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { useAuth } from '../context/AuthContext';
import { workspaceService } from '../services/workspaceService';

export function FacultyLandingPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Faculty Workspace | University Assessment Platform';
  }, []);

  const { data, isLoading, error, refetch } = useQuery({
    queryKey: ['faculty', 'overview'],
    queryFn: () => workspaceService.getFacultyOverview(),
  });

  if (isLoading) {
    return <LoadingState label="Loading faculty workspace..." rows={4} />;
  }

  if (error) {
    return (
      <ErrorState
        title="Unable to verify faculty authorization"
        message={error instanceof Error ? error.message : 'Unable to verify faculty authorization.'}
        action={
          <button
            type="button"
            onClick={() => void refetch()}
            className={buttonClasses({ variant: 'outline', size: 'sm' })}
          >
            Retry
          </button>
        }
      />
    );
  }

  return (
    <div className="space-y-8">
      {/* Large Sand Hero: Real Phase 1 Overview Status + Concept D Illustrated Tiles */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">
              Welcome{user ? `, ${user.name}` : ''} · Teaching Portal
            </p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              Faculty Workspace
            </h1>
            <p className="mt-3 text-sm leading-relaxed text-charcoal-muted">{data?.message}</p>

            <div className="mt-4">
              <p className="inline-flex items-center rounded-control border border-sand-strong bg-cream px-2.5 py-1 font-mono text-xs text-charcoal">
                Verified Server Role: {data?.role} ({data?.phaseStatus})
              </p>
            </div>

            <div className="mt-5 flex flex-wrap gap-2.5">
              <Link to="/change-password" className={buttonClasses({ variant: 'primary' })}>
                <KeyRound className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Security Settings</span>
                <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
              <VerificationBadge label="Session Active" />
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01 · LIVE STATUS</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Session &amp; Role Verified
                </h2>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02 · AUTHORING</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Course Studio (Upcoming)
                </h2>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03 · EVALUATIONS</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug">
                  Coding Labs (Upcoming)
                </h2>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* Honest Module Availability & Confirmed Upcoming Authoring Roadmap */}
      <div className="grid gap-8 lg:grid-cols-12">
        <section aria-label="Module availability" className="space-y-4 lg:col-span-8">
          <div className="border-b border-sand-line pb-3">
            <h2 className="font-display text-xl font-bold text-charcoal">
              Course &amp; Assessment Modules
            </h2>
            <p className="mt-0.5 text-xs text-charcoal-muted">
              No synthetic course metrics are shown while backend course endpoints are pending.
            </p>
          </div>

          <div className="grid gap-4 md:grid-cols-2">
            <EmptyState
              icon={<BookOpen className="h-5 w-5" aria-hidden="true" />}
              title="Course & Chapter Authoring Not Yet Connected"
              description="Manual creation, Excel bulk import, and AI syllabus-draft workflows will activate once backend course APIs are enabled."
            />
            <EmptyState
              icon={<Code2 className="h-5 w-5" aria-hidden="true" />}
              title="Quiz & Java Assessment Review Unavailable"
              description="AI question verification queues, MCQ banks, and student Java 21 submission reviews are awaiting backend assessment endpoints."
            />
          </div>
        </section>

        <aside className="space-y-3 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <h2 className="font-display text-xl font-bold text-charcoal">Planned Authoring Flows</h2>
          <div className="bg-sand p-4 text-xs">
            <p className="inline-flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
              <BookOpen className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
              1. Manual Course Authoring
            </p>
            <p className="mt-1 text-charcoal-muted">Structured chapters, study guides, quizzes, and coding labs.</p>
          </div>
          <div className="bg-sand p-4 text-xs">
            <p className="inline-flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
              <FileSpreadsheet className="h-3.5 w-3.5 text-charcoal" aria-hidden="true" />
              2. Bulk Excel Import
            </p>
            <p className="mt-1 text-charcoal-muted">Downloadable templates, validation preview, and import history.</p>
          </div>
          <div className="bg-sand p-4 text-xs">
            <p className="inline-flex items-center gap-1.5 font-display text-sm font-bold text-charcoal">
              <Sparkles className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
              3. AI Syllabus Drafts (Review Required)
            </p>
            <p className="mt-1 text-charcoal-muted">
              Syllabus/PDF generation held unpublished until reviewed and approved by faculty.
            </p>
          </div>
        </aside>
      </div>
    </div>
  );
}