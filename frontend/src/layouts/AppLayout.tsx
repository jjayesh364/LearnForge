import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import {
  ArrowUpRight,
  BookOpen,
  ChevronDown,
  ChevronRight,
  Compass,
  FileSpreadsheet,
  FileText,
  GraduationCap,
  KeyRound,
  Layers,
  LayoutDashboard,
  Lock,
  LogOut,
  Mail,
  Menu,
  ShieldCheck,
  Users,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { SweepingGoldArc } from '../components/EditorialArtwork';
import { RoleBadge } from '../components/StatusBadge';
import { Drawer } from '../components/ui/Drawer';
import { cn } from '../lib/cn';
import type { UserRole } from '../types/api';

interface NavEntry {
  to: string;
  label: string;
  end?: boolean;
  icon: JSX.Element;
}

interface BreadcrumbItem {
  label: string;
  to?: string;
}

function getBreadcrumbs(pathname: string): BreadcrumbItem[] {
  if (pathname === '/admin') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Dashboard' }];
  }
  if (pathname === '/admin/users') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Users' }];
  }
  if (pathname === '/admin/users/new') {
    return [
      { label: 'Administration', to: '/admin' },
      { label: 'Users', to: '/admin/users' },
      { label: 'Provision Account' },
    ];
  }
  if (pathname === '/admin/users/bulk-import') {
    return [
      { label: 'Administration', to: '/admin' },
      { label: 'Users', to: '/admin/users' },
      { label: 'Bulk Import' },
    ];
  }
  if (pathname === '/admin/emails') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Email Delivery' }];
  }
  if (pathname.startsWith('/admin/users/')) {
    return [
      { label: 'Administration', to: '/admin' },
      { label: 'Users', to: '/admin/users' },
      { label: 'User Profile' },
    ];
  }
  if (pathname === '/admin/locks') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Account Locks' }];
  }
  if (pathname === '/admin/audit-logs') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Audit Logs' }];
  }
  if (pathname === '/admin/courses') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Course Studio' }];
  }
  if (pathname.startsWith('/admin/courses/') && pathname.endsWith('/generate')) {
    return [
      { label: 'Administration', to: '/admin' },
      { label: 'Course Studio', to: '/admin/courses' },
      { label: 'AI Course Generation' },
    ];
  }
  if (pathname.startsWith('/admin/courses/') && pathname.includes('/versions/') && pathname.endsWith('/review')) {
    return [
      { label: 'Administration', to: '/admin' },
      { label: 'Course Studio', to: '/admin/courses' },
      { label: 'Course Review Studio' },
    ];
  }
  if (pathname === '/admin/offerings') {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Offerings & Groups' }];
  }
  if (pathname === '/faculty') {
    return [{ label: 'Faculty', to: '/faculty' }, { label: 'Faculty Workspace' }];
  }
  if (pathname === '/faculty/control-plane') {
    return [{ label: 'Faculty', to: '/faculty' }, { label: 'Course Delivery & Studio' }];
  }
  if (pathname === '/student') {
    return [{ label: 'Student', to: '/student' }, { label: 'Student Workspace' }];
  }
  if (pathname.startsWith('/student/offerings/')) {
    return [
      { label: 'Student', to: '/student' },
      { label: 'Student Workspace', to: '/student' },
      { label: 'Course Workspace' },
    ];
  }
  if (pathname === '/change-password') {
    return [{ label: 'Account' }, { label: 'Security' }];
  }
  if (pathname === '/unauthorized') {
    return [{ label: 'Access Denied' }];
  }
  return [{ label: 'Platform' }];
}

function getInitials(name: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return 'U';
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return `${parts[0][0]}${parts[parts.length - 1][0]}`.toUpperCase();
}

function getRoleNavItems(role?: UserRole): NavEntry[] {
  if (role === 'ADMIN') {
    return [
      { to: '/admin', label: 'Dashboard', end: true, icon: <LayoutDashboard className="h-4 w-4" /> },
      { to: '/admin/users', label: 'Users', icon: <Users className="h-4 w-4" /> },
      { to: '/admin/users/bulk-import', label: 'Bulk Import', icon: <FileSpreadsheet className="h-4 w-4" /> },
      { to: '/admin/emails', label: 'Email Delivery', icon: <Mail className="h-4 w-4" /> },
      { to: '/admin/locks', label: 'Account Locks', icon: <Lock className="h-4 w-4" /> },
      { to: '/admin/audit-logs', label: 'Audit Logs', icon: <FileText className="h-4 w-4" /> },
      { to: '/admin/courses', label: 'Course Studio', icon: <BookOpen className="h-4 w-4" /> },
      { to: '/admin/offerings', label: 'Offerings & Groups', icon: <Layers className="h-4 w-4" /> },
    ];
  }
  if (role === 'FACULTY') {
    return [
      { to: '/faculty', label: 'Faculty Workspace', end: true, icon: <BookOpen className="h-4 w-4" /> },
      {
        to: '/faculty/control-plane',
        label: 'Control Plane',
        icon: <Layers className="h-4 w-4" />,
      },
    ];
  }
  if (role === 'STUDENT') {
    return [
      { to: '/student', label: 'Student Workspace', end: false, icon: <GraduationCap className="h-4 w-4" /> },
    ];
  }
  return [];
}

function SidebarNavList({
  role,
  onNavigate,
}: {
  role?: UserRole;
  onNavigate?: () => void;
}) {
  const roleItems = useMemo(() => getRoleNavItems(role), [role]);

  return (
    <div className="space-y-6">
      {roleItems.length > 0 ? (
        <div>
          <p className="px-2.5 font-mono text-[10px] font-semibold uppercase tracking-[0.08em] text-charcoal-subtle">
            {role === 'ADMIN' ? 'Administration' : role === 'FACULTY' ? 'Teaching' : 'Learning'}
          </p>
          <div className="mt-2 space-y-1">
            {roleItems.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                onClick={onNavigate}
                className={({ isActive }) =>
                  cn(
                    'flex items-center gap-3 rounded-control px-2.5 py-2 text-sm transition-colors',
                    isActive
                      ? 'font-semibold text-charcoal'
                      : 'font-medium text-charcoal-muted hover:bg-sand/60 hover:text-charcoal',
                  )
                }
              >
                {({ isActive }) => (
                  <>
                    <span
                      aria-hidden="true"
                      className={cn(
                        'flex h-6 w-6 shrink-0 items-center justify-center rounded-control transition-colors',
                        isActive ? 'bg-lavender text-cream' : 'text-charcoal-subtle',
                      )}
                    >
                      {item.icon}
                    </span>
                    <span>{item.label}</span>
                  </>
                )}
              </NavLink>
            ))}
          </div>
        </div>
      ) : null}

      <div>
        <p className="px-2.5 font-mono text-[10px] font-semibold uppercase tracking-[0.08em] text-charcoal-subtle">
          Account
        </p>
        <div className="mt-2 space-y-1">
          <NavLink
            to="/change-password"
            onClick={onNavigate}
            className={({ isActive }) =>
              cn(
                'flex items-center gap-3 rounded-control px-2.5 py-2 text-sm transition-colors',
                isActive
                  ? 'font-semibold text-charcoal'
                  : 'font-medium text-charcoal-muted hover:bg-sand/60 hover:text-charcoal',
              )
            }
          >
            {({ isActive }) => (
              <>
                <span
                  aria-hidden="true"
                  className={cn(
                    'flex h-6 w-6 shrink-0 items-center justify-center rounded-control transition-colors',
                    isActive ? 'bg-lavender text-cream' : 'text-charcoal-subtle',
                  )}
                >
                  <KeyRound className="h-4 w-4" />
                </span>
                <span>Security</span>
              </>
            )}
          </NavLink>
        </div>
      </div>
    </div>
  );
}

export function AppLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [userMenuOpen, setUserMenuOpen] = useState(false);
  const userMenuRef = useRef<HTMLDivElement>(null);

  const breadcrumbs = useMemo(() => getBreadcrumbs(location.pathname), [location.pathname]);
  const isFullWidthStudio =
    location.pathname.startsWith('/admin/courses/') && location.pathname.endsWith('/review');

  useEffect(() => {
    setMobileMenuOpen(false);
    setUserMenuOpen(false);
  }, [location.pathname]);

  useEffect(() => {
    if (!userMenuOpen) return;

    const handlePointerDown = (event: MouseEvent) => {
      if (userMenuRef.current && !userMenuRef.current.contains(event.target as Node)) {
        setUserMenuOpen(false);
      }
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setUserMenuOpen(false);
      }
    };

    document.addEventListener('mousedown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('mousedown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [userMenuOpen]);

  const handleLogout = async () => {
    setUserMenuOpen(false);
    setMobileMenuOpen(false);
    await logout();
    navigate('/login', { replace: true });
  };

  const sidebarFeature =
    user?.role === 'ADMIN'
      ? location.pathname === '/admin/locks'
        ? {
            title: 'Provision User',
            to: '/admin/users/new',
            cta: 'Create Account',
            icon: <Users className="h-4 w-4 text-charcoal" aria-hidden="true" />,
          }
        : {
            title: 'Lock Governance',
            to: '/admin/locks',
            cta: 'Review Locks',
            icon: <Lock className="h-4 w-4 text-charcoal" aria-hidden="true" />,
          }
      : {
          title: 'Account Security',
          to: '/change-password',
          cta: 'Update Password',
          icon: <ShieldCheck className="h-4 w-4 text-charcoal" aria-hidden="true" />,
        };

  return (
    <div className="min-h-screen bg-cream text-charcoal lg:flex">
      <a
        href="#main-content"
        className="visually-hidden fixed left-3 top-3 z-50 rounded-control bg-charcoal px-4 py-2 text-sm font-semibold text-cream shadow-lg"
      >
        Skip to main content
      </a>

      {/* Slim Editorial Sidebar (Desktop lg+) */}
      <aside className="hidden lg:flex lg:w-[224px] lg:shrink-0 lg:flex-col lg:justify-between lg:border-r lg:border-sand-line lg:bg-cream lg:px-5 lg:py-6">
        <div>
          <Link to="/" className="flex items-center gap-2.5">
            <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-control bg-charcoal text-mustard">
              <Compass className="h-4 w-4" aria-hidden="true" />
            </div>
            <div className="min-w-0">
              <span className="block truncate font-display text-2xl font-bold tracking-tight text-charcoal leading-none">
                LearnForge
              </span>
              <span className="mt-0.5 block truncate font-mono text-[9px] uppercase tracking-[0.12em] text-charcoal-subtle">
                University Portal
              </span>
            </div>
          </Link>

          <nav aria-label="Primary" className="mt-9">
            <SidebarNavList role={user?.role} />
          </nav>
        </div>

        {/* Signature Mustard Action Block linking to real supported route */}
        <div className="relative mt-8 pt-4">
          <div className="relative z-10 mx-auto -mb-4 flex h-9 w-9 items-center justify-center rounded-full border-2 border-charcoal bg-cream">
            {sidebarFeature.icon}
          </div>
          <div className="bg-mustard px-4 pb-4 pt-6 text-center">
            <p className="font-display text-sm font-bold leading-snug text-charcoal">
              {sidebarFeature.title}
            </p>
            <Link
              to={sidebarFeature.to}
              className="mt-3 inline-flex w-full items-center justify-center gap-1.5 bg-cream px-3 py-2 text-xs font-semibold text-charcoal hover:bg-sand-soft"
            >
              <span>{sidebarFeature.cta}</span>
              <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
            </Link>
          </div>
        </div>
      </aside>

      {/* Main Column */}
      <div className="relative flex min-w-0 flex-1 flex-col overflow-x-clip">
        <SweepingGoldArc />

        <header className="sticky top-0 z-20 flex h-16 items-center justify-between gap-4 border-b border-sand-line/80 bg-cream/95 px-4 backdrop-blur-sm sm:px-8">
          <div className="flex min-w-0 items-center gap-3">
            <button
              type="button"
              aria-expanded={mobileMenuOpen}
              aria-label="Open navigation menu"
              onClick={() => setMobileMenuOpen((prev) => !prev)}
              className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-control border border-sand-strong bg-cream text-charcoal hover:bg-sand lg:hidden"
            >
              <Menu className="h-4 w-4" aria-hidden="true" />
            </button>

            <nav aria-label="Breadcrumb" className="min-w-0">
              <ol className="flex items-center gap-1.5 overflow-hidden text-xs sm:text-sm">
                {breadcrumbs.map((crumb, index) => {
                  const isLast = index === breadcrumbs.length - 1;
                  return (
                    <li key={`${crumb.label}-${index}`} className="flex min-w-0 items-center gap-1.5">
                      {index > 0 ? (
                        <ChevronRight className="h-3.5 w-3.5 shrink-0 text-charcoal-subtle" aria-hidden="true" />
                      ) : null}
                      {crumb.to && !isLast ? (
                        <Link
                          to={crumb.to}
                          className="truncate font-medium text-charcoal-muted hover:text-charcoal hover:underline"
                        >
                          {crumb.label}
                        </Link>
                      ) : (
                        <span
                          aria-current={isLast ? 'page' : undefined}
                          className={cn(
                            'truncate',
                            isLast ? 'font-display font-bold text-charcoal' : 'text-charcoal-muted',
                          )}
                        >
                          {crumb.label}
                        </span>
                      )}
                    </li>
                  );
                })}
              </ol>
            </nav>
          </div>

          {user ? (
            <div className="relative shrink-0" ref={userMenuRef}>
              <button
                type="button"
                aria-expanded={userMenuOpen}
                aria-haspopup="menu"
                onClick={() => setUserMenuOpen((prev) => !prev)}
                className="inline-flex items-center gap-2 rounded-control border border-sand-line bg-sand/70 px-2.5 py-1.5 text-left transition-colors hover:bg-sand"
              >
                <span
                  aria-hidden="true"
                  className="flex h-6 w-6 items-center justify-center rounded-control bg-charcoal font-display text-[11px] font-bold text-cream"
                >
                  {getInitials(user.name)}
                </span>
                <span className="hidden max-w-[140px] truncate text-xs font-semibold text-charcoal sm:inline">
                  {user.name}
                </span>
                <RoleBadge role={user.role} />
                <ChevronDown
                  className={cn(
                    'h-3.5 w-3.5 text-charcoal-subtle transition-transform',
                    userMenuOpen && 'rotate-180',
                  )}
                  aria-hidden="true"
                />
              </button>

              {userMenuOpen ? (
                <div
                  role="menu"
                  aria-label="Account actions"
                  className="absolute right-0 mt-2 w-60 rounded-card border border-sand-strong bg-cream p-1.5 shadow-lg"
                >
                  <div className="border-b border-sand-line px-3 py-2">
                    <p className="truncate text-xs font-semibold text-charcoal">{user.name}</p>
                    <p className="truncate font-mono text-[11px] text-charcoal-subtle">{user.email}</p>
                  </div>
                  <Link
                    to="/change-password"
                    role="menuitem"
                    onClick={() => setUserMenuOpen(false)}
                    className="mt-1 flex items-center gap-2 rounded-control px-3 py-2 text-xs font-medium text-charcoal hover:bg-sand"
                  >
                    <KeyRound className="h-3.5 w-3.5 text-lavender-deep" aria-hidden="true" />
                    Security &amp; Password
                  </Link>
                  <button
                    type="button"
                    role="menuitem"
                    onClick={handleLogout}
                    className="flex w-full items-center gap-2 rounded-control px-3 py-2 text-left text-xs font-medium text-terracotta hover:bg-terracotta-tint"
                  >
                    <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                    Sign out
                  </button>
                </div>
              ) : null}
            </div>
          ) : null}
        </header>

        <main
          id="main-content"
          tabIndex={-1}
          className={cn(
            'relative z-10 mx-auto w-full flex-1 px-4 py-6 sm:px-6',
            isFullWidthStudio ? 'max-w-none' : 'max-w-[1440px] sm:px-8',
          )}
        >
          <Outlet />
        </main>
      </div>

      {/* Mobile Navigation Drawer */}
      <Drawer
        open={mobileMenuOpen}
        title="LearnForge"
        onClose={() => setMobileMenuOpen(false)}
      >
        <div className="flex h-full flex-col justify-between gap-6">
          <nav aria-label="Mobile">
            <SidebarNavList role={user?.role} onNavigate={() => setMobileMenuOpen(false)} />
          </nav>
          {user ? (
            <div className="space-y-3 border-t border-sand-line pt-4">
              <div className="px-1">
                <p className="truncate text-xs font-semibold text-charcoal">{user.name}</p>
                <p className="truncate font-mono text-[11px] text-charcoal-subtle">{user.email}</p>
                <div className="mt-1.5">
                  <RoleBadge role={user.role} />
                </div>
              </div>
              <button
                type="button"
                onClick={handleLogout}
                className="flex w-full items-center justify-center gap-2 rounded-control border border-sand-strong bg-sand-soft px-3 py-2 text-xs font-semibold text-terracotta hover:bg-terracotta-tint"
              >
                <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                Sign out
              </button>
            </div>
          ) : null}
        </div>
      </Drawer>
    </div>
  );
}