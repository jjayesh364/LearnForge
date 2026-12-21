import { useEffect, useRef, useState } from 'react';
import { Compass, LogOut, Menu, Sparkles, X } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

interface LearningShellProps {
  activeScreen: ScreenKey;
  onSelectScreen: (screen: ScreenKey) => void;
  children: React.ReactNode;
}

const PILL_NAV: Array<{ id: ScreenKey; label: string }> = [
  { id: 'student', label: 'My Learning' },
  { id: 'workspace', label: 'Course Studio' },
  { id: 'faculty', label: 'Faculty Studio' },
  { id: 'admin', label: 'Admin Hub' },
  { id: 'login', label: 'Sign In' },
];

export function LearningShell({
  activeScreen,
  onSelectScreen,
  children,
}: LearningShellProps) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const d = dialogRef.current;
    if (!d) return;
    if (drawerOpen && !d.open) d.showModal();
    if (!drawerOpen && d.open) d.close();
  }, [drawerOpen]);

  return (
    <div className="min-h-screen bg-alabaster text-graphite">
      {/* Top Frosted Pill Navigation Header */}
      <header className="sticky top-0 z-20 border-b border-stroke bg-surface/95 backdrop-blur-md">
        <div className="mx-auto flex h-16 max-w-[1360px] items-center justify-between gap-4 px-4 sm:px-6">
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => setDrawerOpen(true)}
              aria-label="Open learning menu"
              className="inline-flex h-9 w-9 items-center justify-center rounded-lg border border-stroke text-slateText hover:bg-wash lg:hidden"
            >
              <Menu className="h-4 w-4" aria-hidden="true" />
            </button>
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-iris-600 text-white">
              <Compass className="h-5 w-5" aria-hidden="true" />
            </div>
            <div>
              <p className="font-display text-base font-bold tracking-tight text-graphite leading-none">
                LearnForge Studio
              </p>
              <p className="mt-0.5 text-[11px] font-medium text-iris-600">
                Concept C · Next-Gen Learning (Demo)
              </p>
            </div>
          </div>

          {/* Center Pill Switcher (Desktop) */}
          <nav
            aria-label="Primary studio navigation"
            className="hidden items-center gap-1 rounded-full border border-stroke bg-wash p-1 lg:flex"
          >
            {PILL_NAV.map((item) => {
              const active = activeScreen === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => onSelectScreen(item.id)}
                  className={`rounded-full px-4 py-1.5 text-xs font-semibold transition-colors ${
                    active
                      ? 'bg-surface text-iris-700 shadow-sm'
                      : 'text-slateText hover:text-graphite'
                  }`}
                >
                  {item.label}
                </button>
              );
            })}
          </nav>

          <div className="flex items-center gap-2.5">
            <span className="hidden items-center gap-1 rounded-full border border-iris-100 bg-iris-50 px-3 py-1 text-[11px] font-semibold text-iris-700 sm:inline-flex">
              <Sparkles className="h-3 w-3" aria-hidden="true" />
              Design Preview
            </span>
            <button
              type="button"
              onClick={() => onSelectScreen('login')}
              aria-label="Sign out"
              className="inline-flex items-center gap-1.5 rounded-lg border border-stroke bg-surface px-3 py-1.5 text-xs font-semibold text-slateText hover:bg-wash"
            >
              <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
              <span className="hidden sm:inline">Sign out</span>
            </button>
          </div>
        </div>
      </header>

      <main className="mx-auto max-w-[1360px] px-4 py-6 sm:px-6">{children}</main>

      <dialog
        ref={dialogRef}
        aria-label="Mobile studio menu"
        onCancel={(e) => {
          e.preventDefault();
          setDrawerOpen(false);
        }}
        className="learn-drawer border-r border-stroke"
      >
        {drawerOpen ? (
          <div className="flex h-full flex-col justify-between p-5">
            <div>
              <div className="flex items-center justify-between border-b border-stroke pb-3">
                <span className="font-display text-sm font-bold text-graphite">LearnForge Studio</span>
                <button
                  type="button"
                  autoFocus
                  aria-label="Close learning menu"
                  onClick={() => setDrawerOpen(false)}
                  className="rounded-lg border border-stroke p-1.5 text-slateText hover:bg-wash"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
              <div className="mt-4 space-y-1.5">
                {PILL_NAV.map((item) => (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => {
                      onSelectScreen(item.id);
                      setDrawerOpen(false);
                    }}
                    className={`block w-full rounded-lg px-3.5 py-2.5 text-left text-sm font-semibold ${
                      activeScreen === item.id
                        ? 'bg-iris-50 text-iris-700'
                        : 'text-slateText hover:bg-wash'
                    }`}
                  >
                    {item.label}
                  </button>
                ))}
              </div>
            </div>
            <p className="border-t border-stroke pt-3 text-xs text-mutedText">
              Concept C · Interactive Prototype
            </p>
          </div>
        ) : null}
      </dialog>
    </div>
  );
}