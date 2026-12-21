import { useEffect, useRef, useState } from 'react';
import {
  ArrowUpRight,
  BookOpen,
  Code2,
  Compass,
  GraduationCap,
  KeyRound,
  LayoutDashboard,
  Menu,
  Search,
  Sparkles,
  Users,
  X,
} from 'lucide-react';
import type { ScreenKey } from '../data/conceptData';
import { SweepingGoldArc } from './EditorialArtwork';

interface FilkoShellProps {
  activeScreen: ScreenKey;
  onSelectScreen: (screen: ScreenKey) => void;
  children: React.ReactNode;
}

const SIDEBAR_NAV: Array<{ id: ScreenKey; label: string; icon: JSX.Element }> = [
  { id: 'student', label: 'Dashboard', icon: <LayoutDashboard className="h-4 w-4" /> },
  { id: 'workspace', label: 'Course Studio', icon: <Code2 className="h-4 w-4" /> },
  { id: 'faculty', label: 'Faculty Studio', icon: <BookOpen className="h-4 w-4" /> },
  { id: 'admin', label: 'Admin Registry', icon: <Users className="h-4 w-4" /> },
  { id: 'login', label: 'Sign In Gate', icon: <KeyRound className="h-4 w-4" /> },
];

export function FilkoShell({
  activeScreen,
  onSelectScreen,
  children,
}: FilkoShellProps) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [searchText, setSearchText] = useState('');
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (drawerOpen && !dialog.open) dialog.showModal();
    if (!drawerOpen && dialog.open) dialog.close();
  }, [drawerOpen]);

  const roleMeta =
    activeScreen === 'admin'
      ? {
          initials: 'RG',
          name: 'Registrar Admin',
          pillA: '1,420 Scholars',
          pillB: '4 / 4 Workers Ready',
          ctaBadge: <Users className="h-4 w-4 text-charcoal" />,
          ctaTitle: 'Review 1 Integrity Lock',
          ctaActionLabel: 'Inspect Locks',
          ctaTarget: 'admin' as ScreenKey,
        }
      : activeScreen === 'faculty'
        ? {
            initials: 'KI',
            name: 'Dr. Kavita Iyer',
            pillA: '3 Active Courses',
            pillB: '2 AI Reviews Pending',
            ctaBadge: <Sparkles className="h-4 w-4 text-charcoal" />,
            ctaTitle: 'Sign Off AI Question Drafts',
            ctaActionLabel: 'Open Review Desk',
            ctaTarget: 'faculty' as ScreenKey,
          }
        : {
            initials: 'AS',
            name: 'Ananya Sharma',
            pillA: '2 / 5 Chapters Done',
            pillB: 'Fall 2026',
            ctaBadge: <GraduationCap className="h-4 w-4 text-charcoal" />,
            ctaTitle: 'Dual-Gate Progression Active',
            ctaActionLabel: 'Resume CS-301',
            ctaTarget: 'workspace' as ScreenKey,
          };

  return (
    <div className="flex min-h-screen bg-cream text-charcoal">
      {/* Slim Persistent Left Navigation */}
      <aside
        aria-label="Editorial navigation"
        className="hidden lg:flex lg:w-[216px] lg:shrink-0 lg:flex-col lg:justify-between lg:border-r lg:border-sand-line lg:bg-cream lg:px-5 lg:py-6"
      >
        <div>
          <button
            type="button"
            onClick={() => onSelectScreen('student')}
            className="flex items-center gap-2.5 text-left"
          >
            <div className="flex h-8 w-8 items-center justify-center rounded-sm bg-charcoal text-cream">
              <Compass className="h-4 w-4 text-mustard" aria-hidden="true" />
            </div>
            <div>
              <span className="block font-display text-2xl font-bold tracking-tight text-charcoal leading-none">
                LearnForge
              </span>
              <span className="mt-0.5 block font-mono text-[9px] uppercase tracking-widest text-charcoal-subtle">
                Editorial Edition · Demo
              </span>
            </div>
          </button>

          <nav aria-label="Workspace screens" className="mt-9 space-y-1.5">
            {SIDEBAR_NAV.map((item) => {
              const active = activeScreen === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => onSelectScreen(item.id)}
                  className={`flex w-full items-center gap-3 rounded-sm px-2.5 py-2 text-left text-sm transition-colors ${
                    active
                      ? 'font-semibold text-charcoal'
                      : 'font-medium text-charcoal-muted hover:bg-sand/60 hover:text-charcoal'
                  }`}
                >
                  <span
                    className={`flex h-6 w-6 items-center justify-center rounded-sm ${
                      active ? 'bg-lavender text-cream' : 'text-charcoal-subtle'
                    }`}
                    aria-hidden="true"
                  >
                    {item.icon}
                  </span>
                  <span>{item.label}</span>
                </button>
              );
            })}
          </nav>
        </div>

        {/* Bottom-Left Mustard Signature Feature Card */}
        <div className="relative mt-8 pt-4">
          <div className="mx-auto -mb-4 relative z-10 flex h-9 w-9 items-center justify-center rounded-full border-2 border-charcoal bg-cream">
            {roleMeta.ctaBadge}
          </div>
          <div className="bg-mustard px-4 pb-4 pt-6 text-center">
            <p className="font-display text-sm font-bold leading-snug text-charcoal">
              {roleMeta.ctaTitle}
            </p>
            <button
              type="button"
              onClick={() => onSelectScreen(roleMeta.ctaTarget)}
              className="mt-3 inline-flex w-full items-center justify-center gap-1.5 bg-cream px-3 py-2 text-xs font-semibold text-charcoal hover:bg-sand-soft"
            >
              <span>{roleMeta.ctaActionLabel}</span>
              <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
            </button>
          </div>
        </div>
      </aside>

      {/* Main Editorial Area */}
      <div className="relative flex min-w-0 flex-1 flex-col overflow-x-clip">
        <SweepingGoldArc />

        {/* Top Utility / Search Header */}
        <header className="relative z-10 flex h-16 items-center justify-between gap-4 border-b border-sand-line/80 px-4 sm:px-8">
          <div className="flex min-w-0 flex-1 items-center gap-3">
            <button
              type="button"
              onClick={() => setDrawerOpen(true)}
              aria-label="Open editorial menu"
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-sm border border-sand-strong bg-cream text-charcoal hover:bg-sand lg:hidden"
            >
              <Menu className="h-4 w-4" aria-hidden="true" />
            </button>

            <div className="relative flex max-w-md flex-1 items-center">
              <Search className="h-4 w-4 shrink-0 text-charcoal-subtle" aria-hidden="true" />
              <input
                type="search"
                value={searchText}
                onChange={(e) => setSearchText(e.target.value)}
                placeholder="Search for a course, chapter, assessment, or scholar..."
                aria-label="Search platform"
                className="w-full bg-transparent px-3 py-1.5 text-sm text-charcoal placeholder:text-charcoal-subtle focus:outline-none"
              />
            </div>
          </div>

          <div className="flex shrink-0 items-center gap-2.5">
            <span className="hidden items-center gap-1.5 bg-sand px-3 py-1.5 text-xs font-semibold text-charcoal sm:inline-flex">
              <span className="h-2 w-2 rounded-full bg-terracotta" aria-hidden="true" />
              {roleMeta.pillA}
            </span>
            <span className="hidden items-center gap-1.5 bg-sand px-3 py-1.5 text-xs font-semibold text-charcoal md:inline-flex">
              <span className="h-2 w-2 rounded-full bg-lavender" aria-hidden="true" />
              {roleMeta.pillB}
            </span>
            <button
              type="button"
              onClick={() => onSelectScreen('login')}
              title={`${roleMeta.name} — Click to sign out`}
              className="flex h-9 w-9 items-center justify-center rounded-sm bg-charcoal font-display text-xs font-bold text-cream hover:bg-charcoal-ink"
            >
              {roleMeta.initials}
            </button>
          </div>
        </header>

        <main className="relative z-10 flex-1 px-4 py-6 sm:px-8">{children}</main>
      </div>

      {/* Mobile Navigation Drawer */}
      <dialog
        ref={dialogRef}
        aria-label="Editorial mobile navigation"
        onCancel={(e) => {
          e.preventDefault();
          setDrawerOpen(false);
        }}
        className="filko-drawer border-r border-sand-line"
      >
        {drawerOpen ? (
          <div className="flex h-full flex-col justify-between p-5">
            <div>
              <div className="flex items-center justify-between border-b border-sand-line pb-3">
                <span className="font-display text-xl font-bold text-charcoal">LearnForge</span>
                <button
                  type="button"
                  autoFocus
                  aria-label="Close editorial menu"
                  onClick={() => setDrawerOpen(false)}
                  className="rounded-sm border border-sand-strong p-1.5 text-charcoal hover:bg-sand"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
              <div className="mt-5 space-y-1.5">
                {SIDEBAR_NAV.map((item) => {
                  const active = activeScreen === item.id;
                  return (
                    <button
                      key={item.id}
                      type="button"
                      onClick={() => {
                        onSelectScreen(item.id);
                        setDrawerOpen(false);
                      }}
                      className={`flex w-full items-center gap-3 rounded-sm px-3 py-2.5 text-left text-sm ${
                        active ? 'bg-sand font-semibold text-charcoal' : 'text-charcoal-muted hover:bg-sand-soft'
                      }`}
                    >
                      <span
                        className={`flex h-6 w-6 items-center justify-center rounded-sm ${
                          active ? 'bg-lavender text-cream' : 'text-charcoal-subtle'
                        }`}
                      >
                        {item.icon}
                      </span>
                      {item.label}
                    </button>
                  );
                })}
              </div>
            </div>
            <div className="bg-mustard p-4 text-center">
              <p className="font-display text-xs font-bold text-charcoal">
                Concept D · Design Demonstration
              </p>
            </div>
          </div>
        ) : null}
      </dialog>
    </div>
  );
}