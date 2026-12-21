import { useState } from 'react';
import { AlertCircle, Eye, EyeOff, Lock, ShieldCheck } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

export function LoginScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  const [email, setEmail] = useState('registrar@university.edu');
  const [password, setPassword] = useState('EnterpriseVault#99');
  const [showPassword, setShowPassword] = useState(false);
  const [rememberMe, setRememberMe] = useState(false);
  const [forgotOpen, setForgotOpen] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    if (!email.includes('@') || password.length < 8) {
      setErrorMsg('Validation failed: Provide a verified institutional email and 8+ character password.');
      return;
    }
    setErrorMsg(null);
    const low = email.toLowerCase();
    if (low.includes('iyer') || low.includes('faculty')) onNavigate('faculty');
    else if (low.includes('sharma') || low.includes('student')) onNavigate('student');
    else onNavigate('admin');
  };

  return (
    <div className="enterprise-grid-bg flex min-h-screen flex-col justify-between bg-mist px-4 py-6 sm:px-8">
      <header className="mx-auto flex w-full max-w-5xl items-center justify-between">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded bg-enterprise-700 text-white">
            <Lock className="h-4 w-4" aria-hidden="true" />
          </div>
          <div>
            <p className="text-sm font-bold text-ink leading-none">LearnForge Enterprise</p>
            <p className="mt-0.5 font-mono text-[10px] text-inkMuted">
              UNIVERSITY ASSESSMENT PLATFORM
            </p>
          </div>
        </div>
        <span className="rounded border border-steel bg-surface px-2.5 py-1 font-mono text-[10px] font-semibold text-enterprise-700">
          CONCEPT B · DESIGN DEMO
        </span>
      </header>

      <main className="mx-auto my-8 w-full max-w-[440px]">
        <div className="rounded-md border border-steel bg-surface shadow-sm">
          <div className="border-b border-steel bg-tint/50 px-6 py-4">
            <div className="flex items-center justify-between">
              <h1 className="text-base font-bold text-ink">Institutional SSO Sign In</h1>
              <span className="inline-flex items-center gap-1 rounded border border-tealOps-200 bg-tealOps-50 px-2 py-0.5 font-mono text-[10px] font-semibold text-tealOps-700">
                <ShieldCheck className="h-3 w-3" aria-hidden="true" />
                TLS + CSRF
              </span>
            </div>
            <p className="mt-1 text-xs text-inkSub">
              Authenticate to access Administration, Faculty QA, or Student Course Workbenches.
            </p>
          </div>

          <div className="p-6">
            {errorMsg ? (
              <div
                role="alert"
                className="mb-4 flex items-start gap-2 rounded border border-red-200 bg-red-50 p-3 text-xs text-red-800"
              >
                <AlertCircle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                <span>{errorMsg}</span>
              </div>
            ) : null}

            <form onSubmit={handleSubmit} noValidate className="space-y-4">
              <div>
                <label htmlFor="ent-email" className="block text-xs font-semibold text-ink">
                  Email Address
                </label>
                <input
                  id="ent-email"
                  type="email"
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  className="mt-1 block w-full rounded border border-steelStrong bg-surface px-3 py-2 text-sm text-ink focus:border-enterprise-600"
                />
              </div>

              <div>
                <div className="flex items-center justify-between">
                  <label htmlFor="ent-pass" className="block text-xs font-semibold text-ink">
                    Password
                  </label>
                  <button
                    type="button"
                    onClick={() => setShowPassword((p) => !p)}
                    className="inline-flex items-center gap-1 text-[11px] font-semibold text-enterprise-700 hover:underline"
                  >
                    {showPassword ? <EyeOff className="h-3.5 w-3.5" /> : <Eye className="h-3.5 w-3.5" />}
                    {showPassword ? 'Hide' : 'Show'}
                  </button>
                </div>
                <input
                  id="ent-pass"
                  type={showPassword ? 'text' : 'password'}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  className="mt-1 block w-full rounded border border-steelStrong bg-surface px-3 py-2 text-sm text-ink focus:border-enterprise-600"
                />
              </div>

              <div className="flex items-center justify-between text-xs">
                <label className="inline-flex items-center gap-2 text-inkSub">
                  <input
                    type="checkbox"
                    checked={rememberMe}
                    onChange={(e) => setRememberMe(e.target.checked)}
                    className="h-3.5 w-3.5 rounded border-steelStrong accent-enterprise-700"
                  />
                  Keep terminal trusted (8h)
                </label>
                <button
                  type="button"
                  onClick={() => setForgotOpen((f) => !f)}
                  className="font-semibold text-enterprise-700 hover:underline"
                >
                  Forgot password?
                </button>
              </div>

              {forgotOpen ? (
                <div className="rounded border border-steel bg-mist p-3 text-xs text-inkSub">
                  Contact your Platform Administrator for a single-use cryptographic reset token.
                </div>
              ) : null}

              <div className="flex gap-2 pt-1">
                <button
                  type="submit"
                  className="flex-1 rounded bg-enterprise-700 px-4 py-2 text-xs font-semibold text-white hover:bg-enterprise-800"
                >
                  Authenticate Session
                </button>
                <button
                  type="button"
                  onClick={() =>
                    setErrorMsg(
                      errorMsg
                        ? null
                        : 'RATE_LIMIT_OR_INVALID: Verify institutional credentials and retry.',
                    )
                  }
                  className="rounded border border-steelStrong bg-surface px-3 py-2 text-xs font-medium text-inkSub hover:bg-tint"
                >
                  {errorMsg ? 'Reset Error' : 'Test Error'}
                </button>
              </div>
            </form>

            <div className="mt-5 border-t border-steel pt-4">
              <p className="font-mono text-[10px] font-semibold uppercase tracking-wider text-inkMuted">
                Demo Quick Role Switcher
              </p>
              <div className="mt-2 grid grid-cols-4 gap-1.5">
                {(
                  [
                    ['admin', 'Admin'],
                    ['faculty', 'Faculty'],
                    ['student', 'Student'],
                    ['workspace', 'IDE Lab'],
                  ] as const
                ).map(([k, lbl]) => (
                  <button
                    key={k}
                    type="button"
                    onClick={() => onNavigate(k)}
                    className="rounded border border-steel bg-mist px-2 py-1.5 text-[11px] font-semibold text-ink hover:border-enterprise-600 hover:bg-enterprise-50 hover:text-enterprise-700"
                  >
                    {lbl}
                  </button>
                ))}
              </div>
            </div>
          </div>
        </div>
      </main>

      <footer className="mx-auto flex w-full max-w-5xl items-center justify-between font-mono text-[10px] text-inkMuted">
        <span>CONCEPT B · IBM PLEX SANS + MONO</span>
        <span>SESSION POLICY: HTTPONLY + SAMESITE LAX</span>
      </footer>
    </div>
  );
}