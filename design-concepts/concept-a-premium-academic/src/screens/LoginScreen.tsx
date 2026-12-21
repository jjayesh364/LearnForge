import { useState } from 'react';
import { AlertCircle, ArrowRight, BookOpen, Eye, EyeOff, Lock, ShieldCheck } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

export function LoginScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  const [email, setEmail] = useState('a.sharma@student.university.edu');
  const [password, setPassword] = useState('ScholarGate#2026');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(true);
  const [showForgotHelp, setShowForgotHelp] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!email.trim().includes('@') || password.length < 8) {
      setErrorMessage('Enter a valid institutional email address and at least 8 password characters.');
      return;
    }
    setErrorMessage(null);
    const normalized = email.toLowerCase();
    if (normalized.includes('admin') || normalized.includes('registrar')) {
      onNavigate('admin');
    } else if (normalized.includes('iyer') || normalized.includes('faculty')) {
      onNavigate('faculty');
    } else {
      onNavigate('student');
    }
  };

  return (
    <div className="min-h-screen bg-ivory lg:grid lg:grid-cols-12">
      {/* Left Oxford Monograph Spread */}
      <aside className="flex flex-col justify-between bg-oxford-900 px-8 py-10 text-ivory lg:col-span-6 lg:px-14 lg:py-14">
        <div>
          <div className="inline-flex items-center gap-2 border border-oxford-800 bg-oxford-950/60 px-3 py-1 font-mono text-[11px] uppercase tracking-[0.08em] text-oxford-50">
            <BookOpen className="h-3.5 w-3.5" aria-hidden="true" />
            Concept A · Premium Academic Portal
          </div>
          <h1 className="mt-8 font-serif text-3xl font-bold leading-tight tracking-tight sm:text-4xl">
            University Assessment Platform
          </h1>
          <p className="mt-4 max-w-md text-sm leading-relaxed text-oxford-50/85">
            A unified scholarly environment uniting structured monographs, faculty-verified formative
            assessments, and isolated Java 21 laboratory evaluation.
          </p>
        </div>

        <div className="mt-12 space-y-6 border-t border-oxford-800 pt-8">
          <div className="grid gap-6 sm:grid-cols-2">
            <div>
              <p className="font-mono text-[11px] uppercase tracking-wider text-oxford-50/70">
                Academic Term
              </p>
              <p className="mt-1 font-serif text-lg font-semibold">Fall Semester 2026</p>
            </div>
            <div>
              <p className="font-mono text-[11px] uppercase tracking-wider text-oxford-50/70">
                Security Posture
              </p>
              <p className="mt-1 inline-flex items-center gap-1.5 text-sm font-medium">
                <ShieldCheck className="h-4 w-4 text-sage-200" aria-hidden="true" />
                Session + CSRF Verified
              </p>
            </div>
          </div>

          <blockquote className="border-l-2 border-crimson-700 pl-4 font-serif text-sm italic text-oxford-50/80">
            “Mastery requires both conceptual fluency and verified execution.”
          </blockquote>
        </div>
      </aside>

      {/* Right Ivory Form Folio */}
      <main className="flex flex-col justify-center px-6 py-12 sm:px-12 lg:col-span-6 lg:px-16">
        <div className="mx-auto w-full max-w-md">
          <div className="flex items-center justify-between border-b border-rule pb-4">
            <div>
              <p className="font-mono text-[11px] uppercase tracking-[0.08em] text-crimson-700">
                Institutional Sign In
              </p>
              <h2 className="mt-1 font-serif text-2xl font-bold text-oxford-900">
                Access Your Academic Desk
              </h2>
            </div>
            <Lock className="h-5 w-5 text-oxford-900" aria-hidden="true" />
          </div>

          {errorMessage ? (
            <div
              role="alert"
              className="mt-5 flex items-start gap-2.5 rounded-sm border border-crimson-200 bg-crimson-50 p-3.5 text-xs text-crimson-800"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{errorMessage}</span>
            </div>
          ) : null}

          <form onSubmit={handleSubmit} noValidate className="mt-6 space-y-5">
            <div>
              <label htmlFor="concept-a-email" className="block text-xs font-semibold uppercase tracking-wider text-graphite">
                Institutional Email
              </label>
              <input
                id="concept-a-email"
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="mt-1.5 block w-full rounded-sm border border-ruleDark bg-paper px-3.5 py-2.5 text-sm text-charcoal focus:border-oxford-900"
              />
            </div>

            <div>
              <div className="flex items-center justify-between">
                <label htmlFor="concept-a-password" className="block text-xs font-semibold uppercase tracking-wider text-graphite">
                  Password
                </label>
                <button
                  type="button"
                  onClick={() => setShowPassword((prev) => !prev)}
                  className="inline-flex items-center gap-1 text-xs font-medium text-oxford-900 hover:underline"
                >
                  {showPassword ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                  {showPassword ? 'Hide' : 'Show'}
                </button>
              </div>
              <input
                id="concept-a-password"
                type={showPassword ? 'text' : 'password'}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="mt-1.5 block w-full rounded-sm border border-ruleDark bg-paper px-3.5 py-2.5 text-sm text-charcoal focus:border-oxford-900"
              />
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
              <label className="inline-flex items-center gap-2 text-graphite">
                <input
                  type="checkbox"
                  checked={rememberMe}
                  onChange={(e) => setRememberMe(e.target.checked)}
                  className="h-4 w-4 rounded-sm border-ruleDark accent-oxford-900"
                />
                Remember institutional device
              </label>
              <button
                type="button"
                onClick={() => setShowForgotHelp((prev) => !prev)}
                className="font-semibold text-crimson-700 underline hover:text-crimson-800"
              >
                Forgot password?
              </button>
            </div>

            {showForgotHelp ? (
              <div className="rounded-sm border border-rule bg-parchment/70 p-3 text-xs text-graphite">
                Institutional password resets require a single-use cryptographic token issued by your
                Department Registrar or Platform Administrator.
              </div>
            ) : null}

            <div className="flex flex-wrap gap-2.5 pt-1">
              <button
                type="submit"
                className="inline-flex flex-1 items-center justify-center gap-2 rounded-sm bg-oxford-900 px-4 py-2.5 text-sm font-semibold text-ivory hover:bg-oxford-800"
              >
                Enter University Portal
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </button>
              <button
                type="button"
                onClick={() =>
                  setErrorMessage(
                    errorMessage
                      ? null
                      : 'Authentication denied: account requires activation token or valid credentials.',
                  )
                }
                className="rounded-sm border border-ruleDark bg-paper px-3 py-2.5 text-xs font-medium text-graphite hover:bg-parchment"
              >
                {errorMessage ? 'Clear Error' : 'Preview Error'}
              </button>
            </div>
          </form>

          {/* Concept Demo Quick Role Jump */}
          <div className="mt-8 border-t border-rule pt-5">
            <p className="font-mono text-[11px] uppercase tracking-wider text-ash">
              Design Demo · Preview Any Role Screen
            </p>
            <div className="mt-2.5 grid grid-cols-2 gap-2 sm:grid-cols-4">
              {(
                [
                  ['admin', 'Admin'],
                  ['faculty', 'Faculty'],
                  ['student', 'Student'],
                  ['workspace', 'Workspace'],
                ] as const
              ).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => onNavigate(key)}
                  className="rounded-sm border border-rule bg-paper px-2.5 py-2 text-xs font-semibold text-oxford-900 hover:border-oxford-900 hover:bg-oxford-50"
                >
                  {label}
                </button>
              ))}
            </div>
          </div>
        </div>
      </main>
    </div>
  );
}