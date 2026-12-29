import { Moon, Sun } from 'lucide-react';
import { Outlet } from 'react-router-dom';
import { useTheme } from '../context/ThemeContext';

export function AuthLayout() {
  const { theme, toggleTheme } = useTheme();

  return (
    <div className="min-h-screen bg-[var(--bg)] px-4 py-6 text-[var(--ink)] sm:px-8">
      <div className="mx-auto flex max-w-[1160px] items-center justify-between pb-6">
        <div className="flex items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded-[10px] bg-[var(--purple)] font-display text-lg font-bold text-white">
            L
          </div>
          <div>
            <p className="font-display text-xl font-bold tracking-tight text-[var(--ink)] leading-none">
              LearnForge
            </p>
            <p className="mt-0.5 text-[10px] font-medium uppercase tracking-[0.12em] text-[var(--muted)]">
              University Assessment Platform
            </p>
          </div>
        </div>
        <div className="flex items-center gap-3">
          <span className="hidden rounded-full bg-[var(--lav)] px-3 py-1 text-[11px] font-semibold text-[var(--lav-ink)] sm:inline-flex">
            Session &amp; CSRF Protected Access
          </span>
          <button
            type="button"
            onClick={toggleTheme}
            aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
            className="inline-flex h-9 w-9 items-center justify-center rounded-[8px] border border-[var(--line)] bg-[var(--paper)] text-[var(--muted)] hover:bg-[var(--soft)] hover:text-[var(--ink)]"
          >
            {theme === 'dark' ? <Sun className="h-4 w-4" aria-hidden="true" /> : <Moon className="h-4 w-4" aria-hidden="true" />}
          </button>
        </div>
      </div>

      <div className="mx-auto grid max-w-[1160px] overflow-hidden rounded-[14px] border border-[var(--line)] bg-[var(--paper)] shadow-[var(--shell-shadow)] lg:grid-cols-12">
        <main className="flex flex-col justify-center p-7 sm:p-10 lg:col-span-5">
          <Outlet />
        </main>

        <aside className="flex flex-col justify-between border-t border-[var(--line)] bg-[var(--soft)] p-7 sm:p-9 lg:col-span-7 lg:border-l lg:border-t-0">
          <div className="max-w-lg">
            <span className="inline-flex rounded-full bg-[var(--lav)] px-3 py-1 text-[10px] font-semibold text-[var(--lav-ink)]">
              Institutional Academic Portal
            </span>
            <h2 className="mt-3 font-display text-3xl font-semibold tracking-[-0.02em] leading-tight text-[var(--ink)]">
              Read deeply. Verify concepts. Execute Java 21 code.
            </h2>
            <p className="mt-2 text-xs leading-relaxed text-[var(--muted)]">
              A unified platform connecting structured curriculum guides, faculty-reviewed
              assessments, and isolated sandbox execution.
            </p>
          </div>

          <div className="mt-8 grid gap-3.5 sm:grid-cols-3">
            <article className="flex flex-col justify-between rounded-[12px] border border-[var(--line)] bg-[var(--paper)] p-4">
              <div>
                <span className="inline-flex h-7 w-7 items-center justify-center rounded-[8px] bg-[var(--lav)] text-xs font-bold text-[var(--lav-ink)]">
                  01
                </span>
                <h3 className="mt-3 font-display text-base font-bold leading-snug text-[var(--ink)]">
                  Structured Study
                </h3>
                <p className="mt-1 text-[11px] text-[var(--muted)]">
                  Guided chapters, study materials, and progress tracking.
                </p>
              </div>
            </article>

            <article className="flex flex-col justify-between rounded-[12px] border border-[var(--line)] bg-[var(--paper)] p-4">
              <div>
                <span className="inline-flex h-7 w-7 items-center justify-center rounded-[8px] bg-[var(--mint)] text-xs font-bold text-[var(--mint-ink)]">
                  02
                </span>
                <h3 className="mt-3 font-display text-base font-bold leading-snug text-[var(--ink)]">
                  Faculty Governance
                </h3>
                <p className="mt-1 text-[11px] text-[var(--muted)]">
                  Versioned curricula, marking queues, and analytics.
                </p>
              </div>
            </article>

            <article className="flex flex-col justify-between rounded-[12px] border border-[var(--line)] bg-[var(--paper)] p-4">
              <div>
                <span className="inline-flex h-7 w-7 items-center justify-center rounded-[8px] bg-[var(--sand)] text-xs font-bold text-[var(--sand-ink)]">
                  03
                </span>
                <h3 className="mt-3 font-display text-base font-bold leading-snug text-[var(--ink)]">
                  Java 21 Sandbox
                </h3>
                <p className="mt-1 text-[11px] text-[var(--muted)]">
                  Isolated execution workers with public &amp; hidden tests.
                </p>
              </div>
            </article>
          </div>
        </aside>
      </div>
    </div>
  );
}
