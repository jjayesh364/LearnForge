import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { Sparkles } from 'lucide-react';
import { FacultyAiReviewWorkspace } from '../../components/studio/FacultyAiReviewWorkspace';
import { buttonClasses } from '../../components/ui/Button';
import { StatusPill } from '../../components/ui/StatusPill';
import { cn } from '../../lib/cn';

export function FacultyAiReviewPage() {
  useEffect(() => {
    document.title = 'AI Proposal Review | LearnForge';
  }, []);

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[#DFD2F2] bg-gradient-to-r from-[#EFE8FA] via-[#F7F2FC] to-cream p-5">
        <div>
          <div className="flex items-center gap-2">
            <StatusPill label="Two-Stage Review" tone="lavender" />
            <span className="text-xs text-charcoal-muted">
              Faculty Review → Admin Final Apply
            </span>
          </div>
          <h1 className="mt-1 flex items-center gap-2 font-display text-2xl font-extrabold text-charcoal-ink">
            <Sparkles className="h-5 w-5 text-lavender-deep" aria-hidden="true" />
            <span>AI Proposal Review</span>
          </h1>
          <p className="mt-0.5 text-sm text-charcoal-muted">
            Inspect AI-generated course proposals, compare original vs proposed content, accept, edit, or reject proposals, or request Admin regeneration.
          </p>
        </div>
        <Link
          to="/faculty/drafts"
          className={cn(buttonClasses({ variant: 'outline', size: 'sm' }), 'rounded-xl')}
        >
          Open Draft Studio
        </Link>
      </div>

      <FacultyAiReviewWorkspace />
    </div>
  );
}
