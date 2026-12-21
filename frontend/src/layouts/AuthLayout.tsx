import { Compass } from 'lucide-react';
import { Outlet } from 'react-router-dom';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
  SweepingGoldArc,
} from '../components/EditorialArtwork';

export function AuthLayout() {
  return (
    <div className="relative min-h-screen overflow-x-clip bg-cream text-charcoal">
      <SweepingGoldArc />

      <header className="relative z-10 mx-auto flex max-w-[1240px] items-center justify-between px-5 py-6 sm:px-10">
        <div className="flex items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-control bg-charcoal text-mustard">
            <Compass className="h-5 w-5" aria-hidden="true" />
          </div>
          <div>
            <p className="font-display text-2xl font-bold tracking-tight text-charcoal leading-none">
              LearnForge
            </p>
            <p className="mt-0.5 font-mono text-[10px] uppercase tracking-[0.12em] text-charcoal-subtle">
              University Assessment Platform
            </p>
          </div>
        </div>
        <span className="hidden bg-sand px-3 py-1.5 font-mono text-[11px] font-semibold text-charcoal sm:inline-block">
          Session &amp; CSRF Protected Access
        </span>
      </header>

      <div className="relative z-10 mx-auto grid max-w-[1240px] gap-8 px-5 pb-12 pt-2 sm:px-10 lg:grid-cols-12 lg:items-stretch">
        <main className="flex flex-col justify-center bg-sand p-7 sm:p-10 lg:col-span-5">
          <Outlet />
        </main>

        <aside className="flex flex-col justify-between bg-sand p-7 sm:p-9 lg:col-span-7">
          <div className="max-w-lg">
            <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.08em] text-lavender-deep">
              Institutional Academic Portal
            </p>
            <h2 className="mt-2 font-display text-3xl font-bold tracking-[-0.02em] leading-tight text-charcoal">
              Read deeply. Verify concepts. Execute Java 21 code.
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-charcoal-muted">
              A unified platform connecting structured curriculum guides, faculty-reviewed
              assessments, and isolated sandbox execution.
            </p>
          </div>

          <div className="mt-8 grid gap-4 sm:grid-cols-3">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01</p>
                <h3 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Structured Study
                </h3>
              </div>
              <div className="mt-4">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">02</p>
                <h3 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Faculty Governance
                </h3>
              </div>
              <div className="mt-4">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">03</p>
                <h3 className="mt-1 font-display text-base font-bold leading-snug">
                  Java 21 Sandbox
                </h3>
              </div>
              <div className="mt-4">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </aside>
      </div>
    </div>
  );
}