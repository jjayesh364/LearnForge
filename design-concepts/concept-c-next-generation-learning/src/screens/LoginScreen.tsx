import { useState } from 'react';
import { AlertCircle, ArrowRight, CheckCircle2, Code2, Compass, Eye, EyeOff, HelpCircle } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

export function LoginScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  const [email, setEmail] = useState('ananya.sharma@university.edu');
  const [password, setPassword] = useState('LearnForgeStudio#26');
  const [showPass, setShowPass] = useState(false);
  const [remember, setRemember] = useState(true);
  const [forgotOpen, setForgotOpen] = useState(false);
  const [err, setErr] = useState<string | null>(null);

  const onSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!email.includes('@') || password.length < 8) {
      setErr('Please enter a valid university email and password (minimum 8 characters).');
      return;
    }
    setErr(null);
    const low = email.toLowerCase();
    if (low.includes('admin')) onNavigate('admin');
    else if (low.includes('iyer') || low.includes('faculty')) onNavigate('faculty');
    else onNavigate('student');
  };

  return (
    <div className="flex min-h-screen flex-col justify-center bg-alabaster px-4 py-10 sm:px-8">
      <div className="mx-auto grid w-full max-w-5xl overflow-hidden rounded-2xl border border-stroke bg-surface shadow-sm lg:grid-cols-12">
        {/* Left Interactive Sign-In Card */}
        <main className="p-7 sm:p-10 lg:col-span-6">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-iris-600 text-white">
              <Compass className="h-5 w-5" aria-hidden="true" />
            </div>
            <div>
              <p className="font-display text-base font-bold text-graphite leading-none">
                LearnForge Studio
              </p>
              <p className="mt-0.5 text-[11px] font-medium text-iris-600">
                University Assessment Platform · Concept C
              </p>
            </div>
          </div>

          <h1 className="mt-7 font-display text-2xl font-bold tracking-tight text-graphite">
            Continue your academic journey
          </h1>
          <p className="mt-1.5 text-sm text-slateText">
            Sign in with your university email to access interactive courses, quizzes, and Java labs.
          </p>

          {err ? (
            <div
              role="alert"
              className="mt-4 flex items-start gap-2 rounded-xl border border-red-200 bg-red-50 p-3 text-xs text-red-800"
            >
              <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
              <span>{err}</span>
            </div>
          ) : null}

          <form onSubmit={onSubmit} noValidate className="mt-6 space-y-4">
            <div>
              <label htmlFor="c-email" className="block text-xs font-semibold text-graphite">
                University Email
              </label>
              <input
                id="c-email"
                type="email"
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="mt-1.5 block w-full rounded-xl border border-strokeStrong bg-surface px-3.5 py-2.5 text-sm text-graphite focus:border-iris-600"
              />
            </div>

            <div>
              <div className="flex items-center justify-between">
                <label htmlFor="c-pass" className="block text-xs font-semibold text-graphite">
                  Password
                </label>
                <button
                  type="button"
                  onClick={() => setShowPass((v) => !v)}
                  className="inline-flex items-center gap-1 text-xs font-medium text-iris-600 hover:underline"
                >
                  {showPass ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                  {showPass ? 'Hide' : 'Show'}
                </button>
              </div>
              <input
                id="c-pass"
                type={showPass ? 'text' : 'password'}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                className="mt-1.5 block w-full rounded-xl border border-strokeStrong bg-surface px-3.5 py-2.5 text-sm text-graphite focus:border-iris-600"
              />
            </div>

            <div className="flex items-center justify-between text-xs">
              <label className="inline-flex items-center gap-2 text-slateText">
                <input
                  type="checkbox"
                  checked={remember}
                  onChange={(e) => setRemember(e.target.checked)}
                  className="h-4 w-4 rounded border-strokeStrong accent-iris-600"
                />
                Remember me
              </label>
              <button
                type="button"
                onClick={() => setForgotOpen((f) => !f)}
                className="font-semibold text-iris-600 hover:underline"
              >
                Forgot password?
              </button>
            </div>

            {forgotOpen ? (
              <div className="rounded-xl border border-iris-100 bg-iris-50 p-3 text-xs text-iris-700">
                Account recovery uses one-time cryptographic activation tokens issued by your
                department administrator.
              </div>
            ) : null}

            <div className="flex flex-wrap gap-2 pt-1">
              <button
                type="submit"
                className="inline-flex flex-1 items-center justify-center gap-2 rounded-xl bg-iris-600 px-4 py-2.5 text-sm font-semibold text-white hover:bg-iris-700"
              >
                Open Learning Portal
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </button>
              <button
                type="button"
                onClick={() =>
                  setErr(err ? null : 'Sign-in rejected: invalid email or unactivated account.')
                }
                className="rounded-xl border border-strokeStrong bg-wash px-3.5 py-2.5 text-xs font-semibold text-slateText hover:bg-stroke"
              >
                {err ? 'Clear' : 'Preview Error'}
              </button>
            </div>
          </form>

          <div className="mt-7 border-t border-stroke pt-4">
            <p className="text-[11px] font-semibold uppercase tracking-wider text-mutedText">
              Design Demo · Switch Any Screen
            </p>
            <div className="mt-2 grid grid-cols-2 gap-2 sm:grid-cols-4">
              {(
                [
                  ['student', 'Student'],
                  ['workspace', 'Studio'],
                  ['faculty', 'Faculty'],
                  ['admin', 'Admin'],
                ] as const
              ).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  onClick={() => onNavigate(key)}
                  className="rounded-xl border border-stroke bg-alabaster px-3 py-2 text-xs font-semibold text-graphite hover:border-iris-600 hover:bg-iris-50 hover:text-iris-700"
                >
                  {label}
                </button>
              ))}
            </div>
          </div>
        </main>

        {/* Right Architectural Guided Learning Preview */}
        <aside className="flex flex-col justify-between bg-iris-50 p-8 lg:col-span-6 lg:p-10">
          <div>
            <span className="inline-block rounded-full border border-iris-100 bg-surface px-3 py-1 text-[11px] font-semibold text-iris-700">
              Design Demonstration · Synthetic Showcase
            </span>
            <h2 className="mt-5 font-display text-2xl font-bold text-graphite">
              Structured mastery, one verified milestone at a time.
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-slateText">
              Each chapter blends focused study reading, conceptual verification quizzes, and real
              Java 21 sandbox coding labs before unlocking the next module.
            </p>
          </div>

          <div className="mt-8 space-y-3">
            {[
              {
                icon: <CheckCircle2 className="h-4 w-4 text-mint-600" />,
                title: '1. Focused Chapter Reading',
                desc: 'Clean distraction-free guide with complexity tables',
              },
              {
                icon: <HelpCircle className="h-4 w-4 text-iris-600" />,
                title: '2. Conceptual Quiz Gate',
                desc: 'Faculty-verified MCQ bank with instant feedback',
              },
              {
                icon: <Code2 className="h-4 w-4 text-iris-700" />,
                title: '3. Java 21 Coding Lab -> Unlock Next Chapter',
                desc: 'Isolated test-case grading unlocks sequential progression',
              },
            ].map((step) => (
              <div
                key={step.title}
                className="flex items-start gap-3 rounded-xl border border-iris-100 bg-surface p-3.5"
              >
                <div className="mt-0.5 shrink-0">{step.icon}</div>
                <div>
                  <p className="text-xs font-bold text-graphite">{step.title}</p>
                  <p className="text-xs text-slateText">{step.desc}</p>
                </div>
              </div>
            ))}
          </div>
        </aside>
      </div>
    </div>
  );
}