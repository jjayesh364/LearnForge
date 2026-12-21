import { useEffect, useRef, useState } from 'react';
import {
  BookOpen,
  Code2,
  GraduationCap,
  KeyRound,
  LayoutGrid,
  LogOut,
  Menu,
  Search,
  Shield,
  Users,
  X,
} from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

interface EnterpriseShellProps {
  activeScreen: ScreenKey;
  onSelectScreen: (screen: ScreenKey) => void;
  children: React.ReactNode;
}

const RAIL_MODULES: Array<{ id: ScreenKey; label: string; badge: string; icon: JSX.Element }> = [
  { id: 'admin', label: 'Admin Console', badge: 'OPS', icon: <LayoutGrid className="h-4 w-4" /> },
  { id: 'faculty', label: 'Faculty QA', badge: 'FAC', icon: <BookOpen className="h-4 w-4" /> },
  { id: 'student', label: 'Student Hub', badge: 'STU', icon: <GraduationCap className="h-4 w-4" /> },
  { id: 'workspace', label: 'IDE Workbench', badge: 'LAB', icon: <Code2 className="h-4 w-4" /> },
  { id: 'login', label: 'SSO Gate', badge: 'AUTH', icon: <KeyRound className="h-4 w-4" /> },
];

export function EnterpriseShell({
  activeScreen,
  onSelectScreen,
  children,
}: EnterpriseShellProps) {
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [jumpQuery, setJumpQuery] = useState('');
  const dialogRef = useRef<HTMLDialogElement>(null);

  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    if (drawerOpen && !dialog.open) dialog.showModal();
    if (!drawerOpen && dialog.open) dialog.close();
  }, [drawerOpen]);

  const contextItems =
    activeScreen === 'admin'
      ? ['Directory & Locks', 'Course Governance', 'Execution Queue Health', 'Audit Telemetry']
      : activeScreen === 'faculty'
        ? ['My Courses (3)', 'AI Draft Moderation', 'Cohort Analytics', 'Submission Inspector']
        : activeScreen === 'student'
          ? ['Active Course Matrix', 'Pending Dual Gates', 'Score Trendlines', 'Assessment History']
          : ['Chapter Tree (1-5)', 'Learning Guide', 'MCQ Evaluation', 'Java 21 Sandbox'];

  return (
    <div className="flex min-h-screen bg-mist text-ink">
      {/* Narrow 56px Enterprise Rail (Desktop) */}
      <aside
        aria-label="Global module rail"
        className="hidden lg:flex lg:w-14 lg:shrink-0 lg:flex-col lg:items-center lg:justify-between lg:bg-rail lg:py-3"
      >
        <div className="flex flex-col items-center gap-3">
          <div className="flex h-9 w-9 items-center justify-center rounded bg-enterprise-600 text-white">
            <Shield className="h-4 w-4" aria-hidden="true" />
          </div>
          <div className="my-1 h-px w-7 bg-slate-700" />
          {RAIL_MODULES.map((m) => {
            const active = activeScreen === m.id;
            return (
              <button
                key={m.id}
                type="button"
                title={m.label}
                aria-label={m.label}
                onClick={() => onSelectScreen(m.id)}
                className={`flex h-9 w-9 items-center justify-center rounded transition-colors ${
                  active
                    ? 'bg-enterprise-600 text-white ring-2 ring-enterprise-200/40'
                    : 'text-slate-400 hover:bg-slate-800 hover:text-white'
                }`}
              >
                {m.icon}
              </button>
            );
          })}
        </div>

        <button
          type="button"
          title="Sign Out"
          aria-label="Sign Out"
          onClick={() => onSelectScreen('login')}
          className="flex h-9 w-9 items-center justify-center rounded text-slate-400 hover:bg-slate-800 hover:text-white"
        >
          <LogOut className="h-4 w-4" aria-hidden="true" />
        </button>
      </aside>

      {/* Secondary Light Contextual Sidebar (Desktop xl+) */}
      <aside
        aria-label="Workspace navigation"
        className="hidden xl:flex xl:w-52 xl:shrink-0 xl:flex-col xl:border-r xl:border-steel xl:bg-surface"
      >
        <div className="flex h-12 items-center justify-between border-b border-steel px-4">
          <span className="text-xs font-bold uppercase tracking-wider text-ink">LearnForge OS</span>
          <span className="rounded bg-enterprise-50 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-enterprise-700">
            v2.4
          </span>
        </div>

        <div className="flex-1 space-y-5 p-3">
          <div>
            <p className="px-2 font-mono text-[10px] font-semibold uppercase tracking-wider text-inkMuted">
              Active Modules
            </p>
            <div className="mt-1.5 space-y-0.5">
              {RAIL_MODULES.map((m) => {
                const active = activeScreen === m.id;
                return (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => onSelectScreen(m.id)}
                    className={`flex w-full items-center justify-between rounded px-2.5 py-1.5 text-xs ${
                      active
                        ? 'bg-enterprise-50 font-semibold text-enterprise-700'
                        : 'font-medium text-inkSub hover:bg-tint hover:text-ink'
                    }`}
                  >
                    <span className="flex items-center gap-2">
                      {m.icon}
                      {m.label}
                    </span>
                    <span className="font-mono text-[10px] text-inkMuted">{m.badge}</span>
                  </button>
                );
              })}
            </div>
          </div>

          <div className="border-t border-steel pt-3">
            <p className="px-2 font-mono text-[10px] font-semibold uppercase tracking-wider text-inkMuted">
              Current View Outline
            </p>
            <ul className="mt-1.5 space-y-1 px-2">
              {contextItems.map((item) => (
                <li key={item} className="truncate py-1 text-[11px] text-inkSub">
                  • {item}
                </li>
              ))}
            </ul>
          </div>
        </div>

        <div className="border-t border-steel bg-tint/50 p-3 text-[11px] text-inkMuted">
          <p className="font-semibold text-ink">Concept B · Enterprise</p>
          <p className="mt-0.5">Isolated UI Demonstration</p>
        </div>
      </aside>

      {/* Main Content Area */}
      <div className="flex min-w-0 flex-1 flex-col">
        {/* Crisp 48px Enterprise Utility Header */}
        <header className="sticky top-0 z-20 flex h-12 items-center justify-between gap-3 border-b border-steel bg-surface px-4">
          <div className="flex min-w-0 items-center gap-2.5">
            <button
              type="button"
              onClick={() => setDrawerOpen(true)}
              aria-label="Open enterprise menu"
              className="inline-flex h-8 w-8 items-center justify-center rounded border border-steel text-inkSub hover:bg-tint lg:hidden"
            >
              <Menu className="h-4 w-4" aria-hidden="true" />
            </button>
            <span className="hidden rounded border border-enterprise-200 bg-enterprise-50 px-2 py-0.5 font-mono text-[10px] font-semibold text-enterprise-700 sm:inline">
              DESIGN DEMO · SYNTHETIC DATA
            </span>
            <div className="relative hidden md:block">
              <Search className="absolute left-2.5 top-2 h-3.5 w-3.5 text-inkMuted" aria-hidden="true" />
              <input
                type="search"
                value={jumpQuery}
                onChange={(e) => setJumpQuery(e.target.value)}
                placeholder="Jump to user, course (CS-301), or lock ID..."
                aria-label="Quick command search"
                className="w-72 rounded border border-steel bg-mist py-1 pl-8 pr-3 text-xs text-ink placeholder:text-inkMuted focus:border-enterprise-600 focus:bg-surface"
              />
            </div>
          </div>

          <div className="flex items-center gap-2">
            <div className="flex items-center gap-1.5 rounded border border-steel bg-mist px-2.5 py-1 text-xs">
              <Users className="h-3.5 w-3.5 text-enterprise-700" aria-hidden="true" />
              <span className="font-semibold text-ink">University Portal</span>
              <span className="font-mono text-[10px] text-inkMuted uppercase">{activeScreen}</span>
            </div>
          </div>
        </header>

        <main className="flex-1 p-4 sm:p-5">{children}</main>
      </div>

      {/* Mobile Drawer */}
      <dialog
        ref={dialogRef}
        aria-label="Enterprise navigation drawer"
        onCancel={(e) => {
          e.preventDefault();
          setDrawerOpen(false);
        }}
        className="ent-drawer border-r border-steel"
      >
        {drawerOpen ? (
          <div className="flex h-full flex-col justify-between p-4">
            <div>
              <div className="flex items-center justify-between border-b border-steel pb-3">
                <span className="text-xs font-bold uppercase tracking-wider text-ink">
                  LearnForge Enterprise
                </span>
                <button
                  type="button"
                  autoFocus
                  aria-label="Close enterprise menu"
                  onClick={() => setDrawerOpen(false)}
                  className="rounded border border-steel p-1 text-inkSub hover:bg-tint"
                >
                  <X className="h-4 w-4" aria-hidden="true" />
                </button>
              </div>
              <div className="mt-3 space-y-1">
                {RAIL_MODULES.map((m) => (
                  <button
                    key={m.id}
                    type="button"
                    onClick={() => {
                      onSelectScreen(m.id);
                      setDrawerOpen(false);
                    }}
                    className={`flex w-full items-center justify-between rounded px-3 py-2 text-xs ${
                      activeScreen === m.id
                        ? 'bg-enterprise-50 font-semibold text-enterprise-700'
                        : 'text-inkSub hover:bg-tint'
                    }`}
                  >
                    <span className="flex items-center gap-2">
                      {m.icon}
                      {m.label}
                    </span>
                    <span className="font-mono text-[10px]">{m.badge}</span>
                  </button>
                ))}
              </div>
            </div>
            <p className="border-t border-steel pt-3 font-mono text-[10px] text-inkMuted">
              Concept B · Design Demo Only
            </p>
          </div>
        ) : null}
      </dialog>
    </div>
  );
}