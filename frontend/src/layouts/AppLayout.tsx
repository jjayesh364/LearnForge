import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, NavLink, Outlet, useLocation, useNavigate } from 'react-router-dom';
import {
  Award,
  BarChart3,
  Bell,
  BookOpen,
  Calendar,
  CheckCircle2,
  ChevronDown,
  ChevronRight,
  Code2,
  FileCheck2,
  FileSpreadsheet,
  FileText,
  GraduationCap,
  HelpCircle,
  KeyRound,
  Layers,
  LayoutDashboard,
  Lock,
  LogOut,
  Mail,
  Menu,
  Moon,
  PanelLeftClose,
  PanelLeftOpen,
  Search,
  Settings,
  Sparkles,
  Sun,
  Users,
} from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';
import { DesktopUpdateBanner } from '../components/DesktopUpdateBanner';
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
  if (pathname === '/admin') return [{ label: 'Administration', to: '/admin' }, { label: 'Dashboard' }];
  if (pathname === '/admin/users') return [{ label: 'Administration', to: '/admin' }, { label: 'Users' }];
  if (pathname === '/admin/users/new') return [{ label: 'Administration', to: '/admin' }, { label: 'Users', to: '/admin/users' }, { label: 'Provision Account' }];
  if (pathname === '/admin/users/bulk-import') return [{ label: 'Administration', to: '/admin' }, { label: 'Bulk Imports' }];
  if (pathname.startsWith('/admin/users/')) return [{ label: 'Administration', to: '/admin' }, { label: 'Users', to: '/admin/users' }, { label: 'User Profile' }];
  if (pathname === '/admin/emails') return [{ label: 'Administration', to: '/admin' }, { label: 'Email Delivery' }];
  if (pathname === '/admin/locks') return [{ label: 'Administration', to: '/admin' }, { label: 'Account Locks' }];
  if (pathname === '/admin/audit-logs') return [{ label: 'Administration', to: '/admin' }, { label: 'Audit Logs' }];
  if (pathname === '/admin/courses') return [{ label: 'Administration', to: '/admin' }, { label: 'Course Studio' }];
  if (pathname === '/admin/assessments') return [{ label: 'Administration', to: '/admin' }, { label: 'Assessments' }];
  if (pathname === '/admin/analytics') return [{ label: 'Administration', to: '/admin' }, { label: 'Analytics' }];
  if (pathname === '/admin/studio') return [{ label: 'Administration', to: '/admin' }, { label: 'AI Course Studio' }];
  if (pathname === '/admin/settings') return [{ label: 'Administration', to: '/admin' }, { label: 'Settings' }];
  if (pathname === '/admin/help') return [{ label: 'Administration', to: '/admin' }, { label: 'Help Center' }];
  if (pathname.startsWith('/admin/courses/') && pathname.endsWith('/generate')) {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Courses', to: '/admin/courses' }, { label: 'AI Course Generation' }];
  }
  if (pathname.startsWith('/admin/courses/') && pathname.includes('/versions/') && pathname.endsWith('/review')) {
    return [{ label: 'Administration', to: '/admin' }, { label: 'Courses', to: '/admin/courses' }, { label: 'Course Review Studio' }];
  }
  if (pathname === '/admin/offerings') return [{ label: 'Administration', to: '/admin' }, { label: 'Offerings & Groups' }];

  if (pathname === '/faculty') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Dashboard' }];
  if (pathname === '/faculty/students') return [{ label: 'Faculty', to: '/faculty' }, { label: 'My Classes' }];
  if (pathname === '/faculty/courses') return [{ label: 'Faculty', to: '/faculty' }, { label: 'My Courses' }];
  if (pathname === '/faculty/assessments') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Assessments' }];
  if (pathname === '/faculty/marking') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Marking & Submissions' }];
  if (pathname === '/faculty/analytics') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Results & Analytics' }];
  if (pathname === '/faculty/calendar') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Calendar' }];
  if (pathname === '/faculty/settings') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Settings' }];
  if (pathname === '/faculty/drafts') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Draft Studio' }];
  if (pathname === '/faculty/ai-review') return [{ label: 'Faculty', to: '/faculty' }, { label: 'AI Proposal Review' }];
  if (pathname === '/faculty/control-plane') return [{ label: 'Faculty', to: '/faculty' }, { label: 'Course Control Plane' }];

  if (pathname === '/student') return [{ label: 'Student', to: '/student' }, { label: 'Student Workspace' }];
  if (pathname === '/student/courses') return [{ label: 'Student', to: '/student' }, { label: 'My Courses' }];
  if (pathname === '/student/learning') return [{ label: 'Student', to: '/student' }, { label: 'Learning Workspace' }];
  if (pathname === '/student/assessments') return [{ label: 'Student', to: '/student' }, { label: 'Assessments' }];
  if (pathname === '/student/coding') return [{ label: 'Student', to: '/student' }, { label: 'Coding Labs' }];
  if (pathname === '/student/results') return [{ label: 'Student', to: '/student' }, { label: 'My Results' }];
  if (pathname === '/student/calendar') return [{ label: 'Student', to: '/student' }, { label: 'Calendar' }];
  if (pathname === '/student/notifications') return [{ label: 'Student', to: '/student' }, { label: 'Notifications' }];
  if (pathname === '/student/settings') return [{ label: 'Student', to: '/student' }, { label: 'Settings' }];
  if (pathname.startsWith('/student/offerings/')) {
    return [{ label: 'Student', to: '/student' }, { label: 'My Courses', to: '/student/courses' }, { label: 'Course Workspace' }];
  }

  if (pathname === '/change-password') return [{ label: 'Account' }, { label: 'Security' }];
  if (pathname === '/unauthorized') return [{ label: 'Access Denied' }];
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
      { to: '/admin/users', label: 'Users', end: true, icon: <Users className="h-4 w-4" /> },
      { to: '/admin/courses', label: 'Courses', icon: <BookOpen className="h-4 w-4" /> },
      { to: '/admin/offerings', label: 'Offerings & Groups', icon: <Layers className="h-4 w-4" /> },
      { to: '/admin/assessments', label: 'Assessments', icon: <FileCheck2 className="h-4 w-4" /> },
      { to: '/admin/analytics', label: 'Analytics', icon: <BarChart3 className="h-4 w-4" /> },
      { to: '/admin/studio', label: 'AI Course Studio', icon: <Sparkles className="h-4 w-4" /> },
      { to: '/admin/users/bulk-import', label: 'Bulk Imports', icon: <FileSpreadsheet className="h-4 w-4" /> },
      { to: '/admin/emails', label: 'Email Delivery', icon: <Mail className="h-4 w-4" /> },
      { to: '/admin/audit-logs', label: 'Audit Logs', icon: <FileText className="h-4 w-4" /> },
      { to: '/admin/locks', label: 'Account Locks', icon: <Lock className="h-4 w-4" /> },
      { to: '/admin/settings', label: 'Settings', icon: <Settings className="h-4 w-4" /> },
      { to: '/admin/help', label: 'Help Center', icon: <HelpCircle className="h-4 w-4" /> },
    ];
  }
  if (role === 'FACULTY') {
    return [
      { to: '/faculty', label: 'Dashboard', end: true, icon: <LayoutDashboard className="h-4 w-4" /> },
      { to: '/faculty/students', label: 'My Classes', icon: <Users className="h-4 w-4" /> },
      { to: '/faculty/courses', label: 'My Courses', icon: <BookOpen className="h-4 w-4" /> },
      { to: '/faculty/assessments', label: 'Assessments', icon: <FileCheck2 className="h-4 w-4" /> },
      { to: '/faculty/marking', label: 'Marking & Submissions', icon: <CheckCircle2 className="h-4 w-4" /> },
      { to: '/faculty/analytics', label: 'Results & Analytics', icon: <BarChart3 className="h-4 w-4" /> },
      { to: '/faculty/calendar', label: 'Calendar', icon: <Calendar className="h-4 w-4" /> },
      { to: '/faculty/settings', label: 'Settings', icon: <Settings className="h-4 w-4" /> },
    ];
  }
  if (role === 'STUDENT') {
    return [
      { to: '/student', label: 'Student Workspace', end: true, icon: <LayoutDashboard className="h-4 w-4" /> },
      { to: '/student/courses', label: 'My Courses', icon: <BookOpen className="h-4 w-4" /> },
      { to: '/student/learning', label: 'Learning Workspace', icon: <GraduationCap className="h-4 w-4" /> },
      { to: '/student/assessments', label: 'Assessments', icon: <FileCheck2 className="h-4 w-4" /> },
      { to: '/student/coding', label: 'Coding Labs', icon: <Code2 className="h-4 w-4" /> },
      { to: '/student/results', label: 'My Results', icon: <Award className="h-4 w-4" /> },
      { to: '/student/calendar', label: 'Calendar', icon: <Calendar className="h-4 w-4" /> },
      { to: '/student/notifications', label: 'Notifications', icon: <Bell className="h-4 w-4" /> },
      { to: '/student/settings', label: 'Settings', icon: <Settings className="h-4 w-4" /> },
    ];
  }
  return [];
}

function SidebarNavList({
  role,
  collapsed = false,
  onNavigate,
}: {
  role?: UserRole;
  collapsed?: boolean;
  onNavigate?: () => void;
}) {
  const items = useMemo(() => getRoleNavItems(role), [role]);

  return (
    <div className="space-y-4">
      {items.length > 0 ? (
        <div>
          {!collapsed ? (
            <p className="mb-2.5 px-2.5 text-[10px] font-medium uppercase tracking-[1.2px] text-[var(--muted)]">
              Workspace
            </p>
          ) : (
            <div className="mx-auto my-2 h-px w-6 bg-[var(--line)]" aria-hidden="true" />
          )}
          <div className="grid gap-1">
            {items.map((item) => (
              <NavLink
                key={item.to}
                to={item.to}
                end={item.end}
                title={collapsed ? item.label : undefined}
                onClick={onNavigate}
                className={({ isActive }) =>
                  cn(
                    'flex items-center gap-2.5 rounded-[8px] px-2.5 py-2.5 text-[12px] transition-colors',
                    collapsed && 'justify-center px-2',
                    isActive
                      ? 'bg-[var(--accent)] font-semibold text-[var(--accent-ink)]'
                      : 'font-medium text-[var(--muted)] hover:bg-[var(--soft)] hover:text-[var(--ink)]',
                  )
                }
              >
                <span aria-hidden="true" className="flex h-[18px] w-[18px] shrink-0 items-center justify-center">
                  {item.icon}
                </span>
                {!collapsed ? <span className="truncate">{item.label}</span> : null}
              </NavLink>
            ))}
          </div>
        </div>
      ) : null}

      {role === 'FACULTY' ? (
        <div>
          {!collapsed ? (
            <p className="mb-2 px-2.5 text-[10px] font-medium uppercase tracking-[1.2px] text-[var(--muted)]">
              Studio &amp; Governance
            </p>
          ) : (
            <div className="mx-auto my-2 h-px w-6 bg-[var(--line)]" aria-hidden="true" />
          )}
          <div className="grid gap-1">
            <NavLink
              to="/faculty/drafts"
              title={collapsed ? 'Draft Studio' : undefined}
              onClick={onNavigate}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-[12px] transition-colors',
                  collapsed && 'justify-center px-2',
                  isActive
                    ? 'bg-[var(--accent)] font-semibold text-[var(--accent-ink)]'
                    : 'font-medium text-[var(--muted)] hover:bg-[var(--soft)] hover:text-[var(--ink)]',
                )
              }
            >
              <span aria-hidden="true" className="flex h-[18px] w-[18px] shrink-0 items-center justify-center">
                <Layers className="h-4 w-4" />
              </span>
              {!collapsed ? <span className="truncate">Draft Studio</span> : null}
            </NavLink>
            <NavLink
              to="/faculty/ai-review"
              title={collapsed ? 'AI Proposal Review' : undefined}
              onClick={onNavigate}
              className={({ isActive }) =>
                cn(
                  'flex items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-[12px] transition-colors',
                  collapsed && 'justify-center px-2',
                  isActive
                    ? 'bg-[var(--accent)] font-semibold text-[var(--accent-ink)]'
                    : 'font-medium text-[var(--muted)] hover:bg-[var(--soft)] hover:text-[var(--ink)]',
                )
              }
            >
              <span aria-hidden="true" className="flex h-[18px] w-[18px] shrink-0 items-center justify-center">
                <Sparkles className="h-4 w-4" />
              </span>
              {!collapsed ? <span className="truncate">AI Proposal Review</span> : null}
            </NavLink>
          </div>
        </div>
      ) : null}
    </div>
  );
}

export function AppLayout() {
  const { user, logout } = useAuth();
  const { theme, toggleTheme } = useTheme();
  const navigate = useNavigate();
  const location = useLocation();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [userMenuOpen, setUserMenuOpen] = useState(false);
  const [sidebarCollapsed, setSidebarCollapsed] = useState(false);
  const [globalSearch, setGlobalSearch] = useState('');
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

  const handleGlobalSearchSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    const q = globalSearch.trim();
    if (!q) return;
    if (user?.role === 'ADMIN') {
      navigate(`/admin/courses?search=${encodeURIComponent(q)}`);
    } else if (user?.role === 'FACULTY') {
      navigate('/faculty/courses');
    } else if (user?.role === 'STUDENT') {
      navigate('/student/courses');
    }
  };

  const settingsPath =
    user?.role === 'ADMIN'
      ? '/admin/settings'
      : user?.role === 'FACULTY'
        ? '/faculty/settings'
        : '/student/settings';

  const notificationsPath =
    user?.role === 'STUDENT'
      ? '/student/notifications'
      : user?.role === 'FACULTY'
        ? '/faculty/marking'
        : '/admin/emails';

  return (
    <div className="min-h-screen bg-[var(--bg)] p-0 text-[var(--ink)] sm:px-[2.2%] sm:py-5">
      <a
        href="#main-content"
        className="visually-hidden fixed left-3 top-3 z-50 rounded-[8px] bg-[var(--accent)] px-4 py-2 text-sm font-semibold text-[var(--accent-ink)] shadow-lg"
      >
        Skip to main content
      </a>

      <div
        className={cn(
          'mx-auto grid min-h-screen max-w-[1600px] grid-cols-1 overflow-hidden bg-[var(--paper)] sm:min-h-[calc(100vh-40px)] sm:rounded-[14px] sm:border sm:border-[var(--line)] sm:shadow-[var(--shell-shadow)]',
          sidebarCollapsed ? 'lg:grid-cols-[76px_minmax(0,1fr)]' : 'lg:grid-cols-[235px_minmax(0,1fr)]',
        )}
      >
        {/* Sidebar (Desktop lg+) */}
        <aside
          className={cn(
            'hidden lg:flex lg:flex-col lg:border-r lg:border-[var(--line)] lg:bg-[var(--paper)] lg:py-[22px]',
            sidebarCollapsed ? 'lg:px-3' : 'lg:px-[15px]',
          )}
        >
          <div className={cn('flex items-center justify-between gap-2 pb-6', sidebarCollapsed ? 'flex-col px-0' : 'px-2')}>
            <Link to="/" className="flex min-w-0 items-center gap-2.5">
              <div className="flex h-[34px] w-[34px] shrink-0 items-center justify-center rounded-[10px] bg-[var(--purple)] font-display text-lg font-bold text-white">
                L
              </div>
              {!sidebarCollapsed ? (
                <span className="truncate text-[19px] font-bold tracking-tight text-[var(--ink)]">
                  LearnForge
                </span>
              ) : null}
            </Link>
            <button
              type="button"
              aria-label={sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar'}
              title={sidebarCollapsed ? 'Expand sidebar' : 'Collapse sidebar'}
              onClick={() => setSidebarCollapsed((prev) => !prev)}
              className="inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-[8px] border border-[var(--line)] bg-[var(--soft)] text-[var(--muted)] transition-colors hover:text-[var(--ink)]"
            >
              {sidebarCollapsed ? (
                <PanelLeftOpen className="h-3.5 w-3.5" aria-hidden="true" />
              ) : (
                <PanelLeftClose className="h-3.5 w-3.5" aria-hidden="true" />
              )}
            </button>
          </div>

          <nav aria-label="Primary" className="flex-1 overflow-y-auto">
            <SidebarNavList role={user?.role} collapsed={sidebarCollapsed} />
          </nav>

          {user ? (
            <div className="mt-auto space-y-1 border-t border-[var(--line)] pt-4">
              {!sidebarCollapsed ? (
                <Link
                  to="/change-password"
                  className="flex items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-[11px] font-medium text-[var(--muted)] transition-colors hover:bg-[var(--soft)] hover:text-[var(--ink)]"
                >
                  <KeyRound className="h-3.5 w-3.5 shrink-0" aria-hidden="true" />
                  <span>Update Password</span>
                </Link>
              ) : null}
              <button
                type="button"
                onClick={handleLogout}
                title={sidebarCollapsed ? 'Sign out' : undefined}
                className={cn(
                  'flex w-full items-center gap-2.5 rounded-[8px] px-2.5 py-2 text-[12px] font-medium text-[var(--muted)] transition-colors hover:bg-[var(--soft)] hover:text-[var(--ink)]',
                  sidebarCollapsed && 'justify-center px-2',
                )}
              >
                <LogOut className="h-4 w-4 shrink-0" aria-hidden="true" />
                {!sidebarCollapsed ? <span>Sign out</span> : null}
              </button>
            </div>
          ) : null}
        </aside>

        {/* Main Column */}
        <div className="flex min-w-0 flex-col bg-[var(--paper)]">
          <header className="sticky top-0 z-20 flex h-16 items-center justify-between gap-4 border-b border-[var(--line)] bg-[var(--paper)]/95 px-4 backdrop-blur-sm sm:px-[26px]">
            <div className="flex min-w-0 items-center gap-3">
              <button
                type="button"
                aria-expanded={mobileMenuOpen}
                aria-label="Open navigation menu"
                onClick={() => setMobileMenuOpen((prev) => !prev)}
                className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[8px] border border-[var(--line)] bg-[var(--paper)] text-[var(--ink)] hover:bg-[var(--soft)] lg:hidden"
              >
                <Menu className="h-4 w-4" aria-hidden="true" />
              </button>

              <nav aria-label="Breadcrumb" className="min-w-0">
                <ol className="flex items-center gap-1.5 overflow-hidden text-[13px]">
                  {breadcrumbs.map((crumb, index) => {
                    const isLast = index === breadcrumbs.length - 1;
                    return (
                      <li
                        key={`${crumb.label}-${index}`}
                        className={cn(
                          'min-w-0 items-center gap-1.5',
                          isLast ? 'flex' : 'hidden sm:flex',
                        )}
                      >
                        {index > 0 ? (
                          <ChevronRight className="hidden h-3.5 w-3.5 shrink-0 text-[var(--muted)] sm:inline-block" aria-hidden="true" />
                        ) : null}
                        {crumb.to && !isLast ? (
                          <Link
                            to={crumb.to}
                            className="truncate font-medium text-[var(--muted)] hover:text-[var(--ink)] hover:underline"
                          >
                            {crumb.label}
                          </Link>
                        ) : (
                          <span
                            aria-current={isLast ? 'page' : undefined}
                            className={cn(
                              'whitespace-nowrap',
                              isLast ? 'font-semibold text-[var(--ink)]' : 'text-[var(--muted)]',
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

            <div className="flex shrink-0 items-center gap-2.5 sm:gap-3.5">
              <form onSubmit={handleGlobalSearchSubmit} className="hidden md:block">
                <div className="relative">
                  <Search
                    className="pointer-events-none absolute left-3 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-[var(--muted)]"
                    aria-hidden="true"
                  />
                  <input
                    type="search"
                    value={globalSearch}
                    onChange={(e) => setGlobalSearch(e.target.value)}
                    placeholder="Search LearnForge"
                    aria-label="Search LearnForge"
                    className="h-9 w-[210px] rounded-[8px] border border-[var(--line)] bg-[var(--paper)] pl-8 pr-3 text-[11px] text-[var(--ink)] placeholder:text-[var(--muted)] focus:border-[var(--purple)] focus:outline-none"
                  />
                </div>
              </form>

              <button
                type="button"
                onClick={toggleTheme}
                aria-label={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
                title={theme === 'dark' ? 'Switch to light theme' : 'Switch to dark theme'}
                className="inline-flex h-8 w-8 items-center justify-center rounded-[8px] text-[var(--muted)] transition-colors hover:bg-[var(--soft)] hover:text-[var(--ink)]"
              >
                {theme === 'dark' ? (
                  <Sun className="h-4 w-4" aria-hidden="true" />
                ) : (
                  <Moon className="h-4 w-4" aria-hidden="true" />
                )}
              </button>

              {user ? (
                <Link
                  to={notificationsPath}
                  aria-label="Notifications"
                  title="Notifications"
                  className="inline-flex h-8 w-8 items-center justify-center rounded-[8px] text-[var(--muted)] transition-colors hover:bg-[var(--soft)] hover:text-[var(--ink)]"
                >
                  <Bell className="h-4 w-4" aria-hidden="true" />
                </Link>
              ) : null}

              {user ? (
                <div className="relative" ref={userMenuRef}>
                  <button
                    type="button"
                    aria-expanded={userMenuOpen}
                    aria-haspopup="menu"
                    onClick={() => setUserMenuOpen((prev) => !prev)}
                    className="inline-flex items-center gap-2 rounded-[8px] px-1.5 py-1 text-left transition-colors hover:bg-[var(--soft)]"
                  >
                    <span className="hidden max-w-[140px] truncate text-xs font-medium text-[var(--ink)] sm:inline">
                      {user.name}
                    </span>
                    <span
                      aria-hidden="true"
                      className="flex h-[33px] w-[33px] items-center justify-center rounded-full bg-[var(--lav)] text-xs font-bold text-[var(--purple-deep)]"
                    >
                      {getInitials(user.name)}
                    </span>
                    <ChevronDown
                      className={cn(
                        'h-3.5 w-3.5 text-[var(--muted)] transition-transform',
                        userMenuOpen && 'rotate-180',
                      )}
                      aria-hidden="true"
                    />
                  </button>

                  {userMenuOpen ? (
                    <div
                      role="menu"
                      aria-label="Account actions"
                      className="absolute right-0 mt-2 w-60 rounded-[12px] border border-[var(--line)] bg-[var(--paper)] p-1.5 shadow-[var(--shadow)]"
                    >
                      <div className="border-b border-[var(--line)] px-3 py-2">
                        <div className="flex items-center justify-between gap-2">
                          <p className="truncate text-xs font-semibold text-[var(--ink)]">{user.name}</p>
                          <RoleBadge role={user.role} />
                        </div>
                        <p className="mt-0.5 truncate font-mono text-[10px] text-[var(--muted)]">{user.email}</p>
                      </div>
                      <Link
                        to={settingsPath}
                        role="menuitem"
                        onClick={() => setUserMenuOpen(false)}
                        className="mt-1 flex items-center gap-2 rounded-[8px] px-3 py-2 text-xs font-medium text-[var(--ink)] hover:bg-[var(--soft)]"
                      >
                        <Settings className="h-3.5 w-3.5 text-[var(--purple)]" aria-hidden="true" />
                        Settings
                      </Link>
                      <Link
                        to="/change-password"
                        role="menuitem"
                        onClick={() => setUserMenuOpen(false)}
                        className="flex items-center gap-2 rounded-[8px] px-3 py-2 text-xs font-medium text-[var(--ink)] hover:bg-[var(--soft)]"
                      >
                        <KeyRound className="h-3.5 w-3.5 text-[var(--purple)]" aria-hidden="true" />
                        Security &amp; Password
                      </Link>
                      <button
                        type="button"
                        role="menuitem"
                        onClick={handleLogout}
                        className="flex w-full items-center gap-2 rounded-[8px] px-3 py-2 text-left text-xs font-medium text-[var(--rose-ink)] hover:bg-[var(--rose)]"
                      >
                        <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
                        Sign out
                      </button>
                    </div>
                  ) : null}
                </div>
              ) : null}
            </div>
          </header>

          <main
            id="main-content"
            tabIndex={-1}
            className={cn(
              'mx-auto w-full flex-1 px-4 py-6 sm:px-[28px] sm:py-[26px]',
              isFullWidthStudio ? 'max-w-none' : 'max-w-[1440px]',
            )}
          >
            <DesktopUpdateBanner />
            <Outlet />
          </main>
        </div>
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
            <div className="space-y-3 border-t border-[var(--line)] pt-4">
              <div className="px-1">
                <p className="truncate text-xs font-semibold text-[var(--ink)]">{user.name}</p>
                <p className="truncate font-mono text-[10px] text-[var(--muted)]">{user.email}</p>
                <div className="mt-1.5">
                  <RoleBadge role={user.role} />
                </div>
              </div>
              <button
                type="button"
                onClick={handleLogout}
                className="flex w-full items-center justify-center gap-2 rounded-[8px] border border-[var(--line)] bg-[var(--soft)] px-3 py-2 text-xs font-semibold text-[var(--rose-ink)] hover:bg-[var(--rose)]"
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
