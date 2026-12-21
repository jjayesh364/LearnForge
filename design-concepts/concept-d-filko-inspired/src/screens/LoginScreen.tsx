import { useState } from 'react';
import { AlertCircle, ArrowUpRight, Compass, Eye, EyeOff } from 'lucide-react';
import type { ScreenKey } from '../data/conceptData';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
  SweepingGoldArc,
} from '../components/EditorialArtwork';

export function LoginScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  const [email, setEmail] = useState('a.sharma@student.university.edu');
  const [password, setPassword] = useState('AcademicEditorial#26');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [forgotOpen, setForgotOpen] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!email.includes('@') || password.length < 8) {
      setErrorMsg('Provide a valid university email address and an 8+ character password.');
      return;
    }
    setErrorMsg(null);
    const low = email.toLowerCase();
    if (low.includes('admin') || low.includes('registrar')) onNavigate('admin');
    else if (low.includes('iyer') || low.includes('faculty')) onNavigate('faculty');
    else onNavigate('student');
  };

  return (
    <div className="relative min-h-screen overflow-x-clip bg-cream text-charcoal">
      <SweepingGoldArc />

      {/* Editorial Top Header */}
      <header className="relative z-10 mx-auto flex max-w-[1280px] items-center justify-between px-5 py-6 sm:px-10">
        <div className="flex items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-sm bg-charcoal text-cream">
            <Compass className="h-5 w-5 text-mustard" aria-hidden="true" />
          </div>
          <div>
            <p className="font-display text-2xl font-bold tracking-tight text-charcoal leading-none">
              LearnForge
            </p>
            <p className="mt-0.5 font-mono text-[10px] uppercase tracking-widest text-charcoal-subtle">
              University Assessment Platform
            </p>
          </div>
        </div>

        <span className="bg-sand px-3 py-1.5 font-mono text-[11px] font-semibold text-charcoal">
          Concept D · Editorial Design Demo
        </span>
      </header>

      {/* Main Asymmetric Filko Editorial Composition */}
      <main className="relative z-10 mx-auto grid max-w-[1280px] gap-8 px-5 pb-12 pt-4 sm:px-10 lg:grid-cols-12 lg:items-stretch">
        {/* Left Sand Sign-In Folio */}
        <section className="flex flex-col justify-between bg-sand p-7 sm:p-10 lg:col-span-5">
          <div>
            <p className="text-xs font-medium text-charcoal-muted">Fall Semester 2026</p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              Sign in to your learning studio.
            </h1>

            {errorMsg ? (
              <div
                role="alert"
                className="mt-5 flex items-start gap-2.5 border border-terracotta-border bg-terracotta-tint p-3 text-xs text-terracotta"
              >
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{errorMsg}</span>
              </div>
            ) : null}

            <form onSubmit={handleSubmit} noValidate className="mt-7 space-y-4">
              <div>
                <label htmlFor="filko-email" className="block text-xs font-semibold text-charcoal">
                  Institutional Email
                </label>
                <input
                  id="filko-email"
                  type="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  className="mt-1.5 block w-full border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                />
              </div>

              <div>
                <div className="flex items-center justify-between">
                  <label htmlFor="filko-pass" className="block text-xs font-semibold text-charcoal">
                    Password
                  </label>
                  <button
                    type="button"
                    onClick={() => setShowPassword((s) => !s)}
                    className="inline-flex items-center gap-1 text-xs font-semibold text-lavender-deep hover:underline"
                  >
                    {showPassword ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                    {showPassword ? 'Hide' : 'Show'}
                  </button>
                </div>
                <input
                  id="filko-pass"
                  type={showPassword ? 'text' : 'password'}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  className="mt-1.5 block w-full border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                />
              </div>

              <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                <label className="inline-flex items-center gap-2 text-charcoal-muted">
                  <input
                    type="checkbox"
                    checked={rememberMe}
                    onChange={(e) => setRememberMe(e.target.checked)}
                    className="h-4 w-4 border-sand-strong accent-lavender"
                  />
                  Remember this terminal
                </label>
                <button
                  type="button"
                  onClick={() => setForgotOpen((f) => !f)}
                  className="font-semibold text-lavender-deep underline"
                >
                  Forgot password?
                </button>
              </div>

              {forgotOpen ? (
                <div className="border border-lavender-border bg-lavender-tint p-3 text-xs text-charcoal">
                  Password resets use single-use cryptographic tokens issued by your Department
                  Administrator.
                </div>
              ) : null}

              <div className="flex flex-wrap gap-2.5 pt-2">
                <button
                  type="submit"
                  className="inline-flex flex-1 items-center justify-center gap-2 bg-charcoal px-5 py-3 text-xs font-semibold text-cream hover:bg-charcoal-ink"
                >
                  <span>Enter Studio</span>
                  <ArrowUpRight className="h-4 w-4" aria-hidden="true" />
                </button>
                <button
                  type="button"
                  onClick={() =>
                    setErrorMsg(
                      errorMsg
                        ? null
                        : 'Validation check: unactivated account or invalid institutional credentials.',
                    )
                  }
                  className="border border-sand-strong bg-cream px-3.5 py-3 text-xs font-semibold text-charcoal hover:bg-sand-soft"
                >
                  {errorMsg ? 'Clear Error' : 'Test Error'}
                </button>
              </div>
            </form>
          </div>

          <div className="mt-8 border-t border-sand-strong/70 pt-4">
            <p className="font-mono text-[10px] uppercase tracking-wider text-charcoal-subtle">
              Explore Role Prototypes
            </p>
            <div className="mt-2.5 grid grid-cols-2 gap-2 sm:grid-cols-4">
              {(
                [
                  ['student', 'Student'],
                  ['workspace', 'Workspace'],
                  ['faculty', 'Faculty'],
                  ['admin', 'Admin'],
                ] as const
              ).map(([k, lbl]) => (
                <button
                  key={k}
                  type="button"
                  onClick={() => onNavigate(k)}
                  className="border border-sand-strong bg-cream px-2.5 py-2 text-xs font-semibold text-charcoal hover:bg-mustard"
                >
                  {lbl}
                </button>
              ))}
            </div>
          </div>
        </section>

        {/* Right Editorial Artwork Feature Panel */}
        <section className="flex flex-col justify-between bg-sand p-7 sm:p-9 lg:col-span-7">
          <div className="max-w-lg">
            <p className="font-mono text-[11px] uppercase tracking-wider text-lavender-deep">
              Mastery Through Verified Practice
            </p>
            <h2 className="mt-2 font-display text-3xl font-bold tracking-[-0.02em] leading-tight text-charcoal">
              Read deeply. Verify concepts. Execute Java 21 code.
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-charcoal-muted">
              Every chapter unlocks sequentially only after passing both conceptual quizzes and
              isolated coding lab test suites.
            </p>
          </div>

          {/* 3 Illustrated Editorial Cards matching Reference Colors */}
          <div className="mt-8 grid gap-4 sm:grid-cols-3">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">01</p>
                <h3 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Editorial Study Folios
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
                  Faculty-Signed Quizzes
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
                  Java 21 Coding Lab
                </h3>
              </div>
              <div className="mt-4">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </section>
      </main>
    </div>
  );
}