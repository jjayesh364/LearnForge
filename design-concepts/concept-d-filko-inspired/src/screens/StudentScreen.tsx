import { ArrowUpRight, Check, Code2, FileText, HelpCircle, Lock } from 'lucide-react';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { CS301_CHAPTERS, type ScreenKey } from '../data/conceptData';

export function StudentScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  return (
    <div className="space-y-8">
      {/* Filko-Inspired Large Sand Hero + 3 Illustrated Course Cards */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">Welcome back, Ananya!</p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              You’ve cleared 2 chapters in CS-301 this week
            </h1>
            <p className="mt-3 text-xs leading-relaxed text-charcoal-muted">
              Your Chapter 3 Quiz passed at 88%. Complete the Java 21 AVL Coding Lab next to unlock
              Chapter 4.
            </p>
            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="mt-6 inline-flex items-center gap-2 bg-charcoal px-5 py-3 text-xs font-semibold text-cream hover:bg-charcoal-ink"
            >
              <span>Resume Java Lab</span>
              <ArrowUpRight className="h-4 w-4" aria-hidden="true" />
            </button>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="flex flex-col justify-between bg-cream p-4 text-left transition-transform hover:-translate-y-0.5"
            >
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Data Structures &amp; Algorithms
                </h2>
                <p className="mt-0.5 font-mono text-[10px] text-charcoal-subtle">CS-301 · Ch. 3 Active</p>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </button>

            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="flex flex-col justify-between bg-mustard p-4 text-left transition-transform hover:-translate-y-0.5"
            >
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Database Systems
                </h2>
                <p className="mt-0.5 font-mono text-[10px] text-charcoal/80">CS-304 · Ch. 4 Quiz Due</p>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </button>

            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="flex flex-col justify-between bg-lavender p-4 text-left text-cream transition-transform hover:-translate-y-0.5"
            >
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug">
                  Object-Oriented Java 21
                </h2>
                <p className="mt-0.5 font-mono text-[10px] text-cream/80">CS-202 · 92% Cleared</p>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </button>
          </div>
        </div>
      </section>

      {/* Asymmetric Split: Chapter Progression Timeline (Left) + Upcoming & Results (Right) */}
      <div className="grid gap-8 lg:grid-cols-12">
        {/* Left: CS-301 Module Progress & Vertical Connected Stepper */}
        <section className="space-y-6 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-4 border-b border-sand-line pb-4">
            <div>
              <p className="text-xs font-medium text-charcoal-subtle">
                Course CS-301 · Dual-Gate Progression
              </p>
              <h2 className="mt-0.5 font-display text-2xl font-bold text-charcoal">
                Data Structures &amp; Algorithms
              </h2>
            </div>

            <div className="flex items-center gap-3">
              <div className="h-2.5 w-36 overflow-hidden rounded-full bg-sand">
                <div className="h-full rounded-full bg-lavender" style={{ width: '64%' }} />
              </div>
              <span className="font-mono text-xs font-bold text-charcoal tabular-nums">64%</span>
            </div>
          </div>

          <div className="relative space-y-5">
            {CS301_CHAPTERS.map((step, index) => {
              const isLast = index === CS301_CHAPTERS.length - 1;
              return (
                <div key={step.number} className="relative flex items-start gap-4">
                  {!isLast ? (
                    <span
                      aria-hidden="true"
                      className="absolute left-[21px] top-12 h-[calc(100%-16px)] w-px bg-sand-strong"
                    />
                  ) : null}

                  {/* Square Step Icon (Mustard Check for Done, Filled Charcoal for Active, Cream for Locked) */}
                  <button
                    type="button"
                    disabled={step.status === 'LOCKED'}
                    onClick={() => onNavigate('workspace')}
                    aria-label={`Open Chapter ${step.number}: ${step.title}`}
                    className={`relative z-10 flex h-11 w-11 shrink-0 items-center justify-center border transition-colors ${
                      step.status === 'ACTIVE'
                        ? 'border-charcoal bg-charcoal text-cream'
                        : step.status === 'DONE'
                          ? 'border-charcoal bg-cream text-charcoal hover:bg-sand'
                          : 'cursor-not-allowed border-sand-strong bg-sand/50 text-charcoal-subtle'
                    }`}
                  >
                    {step.status === 'DONE' ? (
                      <FileText className="h-4 w-4" />
                    ) : step.status === 'ACTIVE' ? (
                      <Code2 className="h-4 w-4" />
                    ) : (
                      <Lock className="h-4 w-4" />
                    )}

                    {step.status === 'DONE' ? (
                      <span
                        aria-hidden="true"
                        className="absolute -bottom-1 -right-1 flex h-4 w-4 items-center justify-center rounded-full border border-charcoal bg-mustard text-charcoal"
                      >
                        <Check className="h-2.5 w-2.5 stroke-[3]" />
                      </span>
                    ) : null}
                  </button>

                  {/* Two-Column Editorial Row Content */}
                  <div className="grid flex-1 gap-2 border-b border-sand-line/70 pb-4 sm:grid-cols-12 sm:items-center">
                    <div className="sm:col-span-6">
                      <button
                        type="button"
                        disabled={step.status === 'LOCKED'}
                        onClick={() => onNavigate('workspace')}
                        className="text-left font-display text-base font-bold text-charcoal hover:text-lavender-deep disabled:cursor-not-allowed disabled:text-charcoal-subtle"
                      >
                        Chapter {step.number} · {step.title}
                      </button>
                      <div className="mt-1 flex flex-wrap gap-2 font-mono text-[11px] text-charcoal-muted">
                        <span className="inline-flex items-center gap-1">
                          <HelpCircle className="h-3 w-3 text-lavender" aria-hidden="true" />
                          {step.quizStatus}
                        </span>
                        <span>·</span>
                        <span>{step.codingStatus}</span>
                      </div>
                    </div>

                    <p className="text-xs leading-relaxed text-charcoal-muted sm:col-span-6">
                      {step.subtitle}
                    </p>
                  </div>
                </div>
              );
            })}
          </div>
        </section>

        {/* Right Contextual Rail (Upcoming Deadlines & Achievements) */}
        <aside className="space-y-6 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <div className="flex items-center justify-between">
            <h2 className="font-display text-xl font-bold text-charcoal">Scheduled</h2>
            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="text-xs font-semibold text-charcoal-muted hover:text-charcoal hover:underline"
            >
              Open studio
            </button>
          </div>

          <div className="space-y-2.5">
            <p className="text-xs font-medium text-charcoal-subtle">Today</p>
            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                CS-301 Java Coding Test
              </p>
              <p className="mt-1 text-xs text-charcoal-muted">
                Required (≥ 70%) alongside Quiz (Passed 88%) to unlock Chapter 4.
              </p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-mustard" /> Next Action
              </span>
            </div>
          </div>

          <div className="space-y-2.5">
            <p className="text-xs font-medium text-charcoal-subtle">Upcoming &amp; Recent Results</p>
            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                CS-304 · Chapter 4 Quiz
              </p>
              <p className="mt-1 text-xs text-charcoal-muted">Due Dec 06 · 23:59 IST</p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-lavender" /> Assessment
              </span>
            </div>

            <div className="bg-sand p-4">
              <p className="font-display text-sm font-bold text-charcoal">
                CS-202 · Concurrency Lab
              </p>
              <p className="mt-1 font-mono text-xs text-olive">PASSED · 100/100 Verified</p>
              <span className="mt-3 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 text-[11px] font-semibold text-charcoal">
                <span className="h-2 w-2 rounded-full bg-olive" /> Achievement
              </span>
            </div>
          </div>
        </aside>
      </div>
    </div>
  );
}