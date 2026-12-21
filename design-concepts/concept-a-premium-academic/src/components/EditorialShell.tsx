import { useEffect, useRef, useState } from 'react';
import { BookOpen, Menu, Shield, X } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

interface EditorialShellProps {
  activeScreen: ScreenKey;
  onSelectScreen: (screen: ScreenKey) => void;
  children: React.ReactNode;
}

const NAV_ITEMS: Array<{ id: ScreenKey; label: string; context: string }> = [
  { id: 'login', label: 'Sign In Gate', context: 'Authentication' },
  { id: 'admin', label: 'Registrar Admin', context: 'Governance' },
  { id: 'faculty', label: 'Faculty Chair', context: 'Curriculum & AI QA' },
  { id: 'student', label: 'Student Folio', context: 'Academic Progress' },
  { id: 'workspace', label: 'Course Studio', context: 'CS-301 · Ch. III' },
];

export function EditorialShell({
  activeScreen,
  onSelectScreen,
  children,
}: EditorialShellProps) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (drawerOpen && !dialog.open) dialog.showModal();
    if (!drawerOpen && dialog.open) dialog.close();
  }, [drawerOpen]);

  const activeIdentity =
    activeScreen === 'admin'
      ? { name: 'Registrar Office', role: 'ADMIN' }
      : activeScreen === 'faculty'
        ? { name: 'Dr. Kavita Iyer', role: 'FACULTY' }
        : { name: 'Ananya Sharma', role: 'STUDENT' };

  return (
    <div className="min-h-screen bg-ivory text-charcoal">
      {/* Subtle concept demo disclosure bar */}
      <div className="border-b border-oxford-800 bg-oxford-900 px-4 py-1.5 text-[11px] text-oxford-50">
        <div className="mx-auto flex max-w-[1320px] flex-wrap items-center justify-between gap-2">
          <span className="font-mono uppercase tracking-[0.08em]">
            Concept A · Premium Academic Design Demonstration (Synthetic Data Only)
          </span>
          <span className="text-oxford-50/80">Fall Semester 2026 · Academic Honor Standard</span>
        </div>
      </div>

      {/* Editorial Masthead */}
      <header className="sticky top-0 z-20 border-b border-rule bg-paper/95 backdrop-blur-sm">
        <div className="mx-auto flex max-w-[1320px] items-center justify-between gap-4 px-4 py-3.5 sm:px-8">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setDrawerOpen(true)}
              aria-label="Open academic navigation"
              className="inline-flex h-9 w-9 items-center justify-center rounded-sm border border-rule text-oxford-900 hover:bg-parchment lg:hidden"
            >
              <Menu className="h-4 w-4" aria-hidden="true" />
            </button>
            <div className="flex h-9 w-9 items-center justify-center rounded-sm bg-oxford-900 text-ivory">
              <Shield className="h-4 w-4" aria-hidden="true" />
            </div>
            <div>
              <p className="font-serif text-lg font-bold tracking-tight text-oxford-900 leading-none">
                LearnForge
              </p>
              <p className="mt-0.5 text-[11px] font-medium uppercase tracking-[0.08em] text-ash">
                University Assessment Platform
              </p>
            </div>
          </div>

          <div className="flex items-center gap-4">
            <div className="hidden text-right sm:block">
              <p className="text-xs font-semibold text-charcoal">{activeIdentity.name}</p>
              <p className="font-mono text-[11px] uppercase tracking-wider text-crimson-700">
                {activeIdentity.role} · Fall 2026
              </p>
            </div>
            <button
              type="button"
              onClick={() => onSelectScreen('login')}
              className="rounded-sm border border-ruleDark bg-ivory px-3 py-1.5 text-xs font-semibold text-oxford-900 hover:bg-parchment"
            >
              Sign Out
            </button>
          </div>
        </div>

        {/* Horizontal Primary Ribbon (Desktop) */}
        <nav
          aria-label="Concept A screen navigation"
          className="hidden border-t border-rule/80 bg-ivory/80 lg:block"
        >
          <div className="mx-auto flex max-w-[1320px] items-center gap-1 px-8">
            {NAV_ITEMS.map((item) => {
              const isActive = activeScreen === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => onSelectScreen(item.id)}
                  className={`relative flex items-center gap-2 border-b-2 px-4 py-2.5 text-xs font-semibold transition-colors ${
                    isActive
                      ? 'border-oxford-900 bg-paper text-oxford-900'
                      : 'border-transparent text-graphite hover:bg-parchment/70 hover:text-oxford-900'
                  }`}
                >
                  <span>{item.label}</span>
                  <span className="font-mono text-[10px] font-normal text-ash">{item.context}</span>
                </button>
              );
            })}
          </div>
        </nav>
      </header>

      <main className="mx-auto max-w-[1320px] px-4 py-8 sm:px-8">{children}</main>

      <footer className="mt-12 border-t border-rule bg-parchment/60 px-4 py-5 text-xs text-ash sm:px-8">
        <div className="mx-auto flex max-w-[1320px] flex-wrap items-center justify-between gap-2">
          <span className="inline-flex items-center gap-1.5">
            <BookOpen className="h-3.5 w-3.5 text-oxford-900" aria-hidden="true" />
            LearnForge Academic Folio · Isolated Visual Concept A
          </span>
          <span className="font-mono">Self-hosted Source Serif 4 · Plus Jakarta Sans · IBM Plex Mono</span>
        </div>
      </footer>

      {/* Mobile Drawer */}
      <dialog
        ref={dialogRef}
        aria-label="Mobile navigation"
        onCancel={(e) => {
          e.preventDefault();
          setDrawerOpen(false);
        }}
        className="academic-drawer border-r border-rule"
      >
        {drawerOpen ? (
          <div className="flex h-full flex-col justify-between p-5">
            <div>
              <div className="flex items-center justify-between border-b border-rule pb-3">
                <span className="font-serif text-base font-bold text-oxford-900">LearnForge Folio</span>
                <button
                  type="button"
                  autoFocus
                  aria-label="Close academic navigation"
                  onClick={() => setDrawerOpen(false)}
                  className="rounded-sm border border-rule p-1.5 text-charcoal hover:bg-parchment"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
              <div className="mt-4 space-y-1">
                {NAV_ITEMS.map((item) => {
                  const isActive = activeScreen === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => {
                        onSelectScreen(item.id);
                        setDrawerOpen(false);
                      }}
                      className={`flex w-full items-center justify-between rounded-sm border-l-2 px-3 py-2.5 text-left text-sm ${
                        isActive
                          ? 'border-oxford-900 bg-paper font-semibold text-oxford-900'
                          : 'border-transparent text-graphite hover:bg-parchment'
                      }`}
                    >
                      <span>{item.label}</span>
                      <span className="font-mono text-[10px] text-ash">{item.context}</span>
                    </button>
                  );
                })}
              </div>
            </div>
            <p className="border-t border-rule pt-3 font-mono text-[11px] text-ash">
              Design Demonstration Mode
            </p>
          </div>
        ) : null}
      </dialog>
    </div>
  );
}