import { useState } from 'react';
import { Link, NavLink, Outlet, useNavigate } from 'react-router-dom';
import { LogOut, Menu, Shield, X } from 'lucide-react';
import { useAuth } from '../context/AuthContext';
import { RoleBadge } from '../components/StatusBadge';

export function AppLayout() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);

  const handleLogout = async () => {
    await logout();
    navigate('/login', { replace: true });
  };

  const navLinkClass = ({ isActive }: { isActive: boolean }) =>
    `rounded-lg px-3 py-2 text-sm font-medium transition-colors ${
      isActive ? 'bg-navy-800 text-white' : 'text-slate-200 hover:bg-navy-800/70 hover:text-white'
    }`;

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900">
      <a
        href="#main-content"
        className="visually-hidden fixed left-3 top-3 z-50 rounded-md bg-navy-900 px-4 py-2 text-sm font-semibold text-white shadow-lg"
      >
        Skip to main content
      </a>

      <header className="border-b border-navy-800 bg-navy-950 text-white">
        <div className="mx-auto flex max-w-7xl items-center justify-between gap-4 px-4 py-3 sm:px-6">
          <div className="flex items-center gap-3">
            <Shield className="h-6 w-6 text-sky-300" aria-hidden="true" />
            <Link to="/" className="text-base font-semibold tracking-tight text-white">
              University Assessment Platform
            </Link>
          </div>

          <button
            type="button"
            aria-expanded={mobileMenuOpen}
            aria-controls="primary-navigation"
            aria-label={mobileMenuOpen ? 'Close navigation menu' : 'Open navigation menu'}
            onClick={() => setMobileMenuOpen((prev) => !prev)}
            className="rounded-lg p-2 text-slate-200 hover:bg-navy-800 md:hidden"
          >
            {mobileMenuOpen ? <X className="h-5 w-5" /> : <Menu className="h-5 w-5" />}
          </button>

          <nav
            id="primary-navigation"
            aria-label="Primary"
            className="hidden items-center gap-1 md:flex"
          >
            {user?.role === 'ADMIN' ? (
              <>
                <NavLink to="/admin" end className={navLinkClass}>
                  Dashboard
                </NavLink>
                <NavLink to="/admin/users" className={navLinkClass}>
                  Users
                </NavLink>
                <NavLink to="/admin/locks" className={navLinkClass}>
                  Account Locks
                </NavLink>
                <NavLink to="/admin/audit-logs" className={navLinkClass}>
                  Audit Logs
                </NavLink>
              </>
            ) : null}

            {user?.role === 'FACULTY' ? (
              <NavLink to="/faculty" className={navLinkClass}>
                Faculty Workspace
              </NavLink>
            ) : null}

            {user?.role === 'STUDENT' ? (
              <NavLink to="/student" className={navLinkClass}>
                Student Workspace
              </NavLink>
            ) : null}

            <NavLink to="/change-password" className={navLinkClass}>
              Security
            </NavLink>
          </nav>

          {user ? (
            <div className="hidden items-center gap-3 md:flex">
              <div className="text-right">
                <p className="text-sm font-medium text-white">{user.name}</p>
                <div className="mt-0.5 flex items-center justify-end gap-1.5">
                  <RoleBadge role={user.role} />
                </div>
              </div>
              <button
                type="button"
                onClick={handleLogout}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-600 bg-navy-900 px-3 py-2 text-xs font-medium text-slate-100 hover:bg-navy-800"
              >
                <LogOut className="h-4 w-4" aria-hidden="true" />
                Sign out
              </button>
            </div>
          ) : null}
        </div>

        {mobileMenuOpen ? (
          <nav aria-label="Mobile" className="border-t border-navy-800 bg-navy-900 px-4 py-3 md:hidden">
            <div className="flex flex-col gap-1">
              {user?.role === 'ADMIN' ? (
                <>
                  <NavLink to="/admin" end className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                    Dashboard
                  </NavLink>
                  <NavLink to="/admin/users" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                    Users
                  </NavLink>
                  <NavLink to="/admin/locks" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                    Account Locks
                  </NavLink>
                  <NavLink to="/admin/audit-logs" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                    Audit Logs
                  </NavLink>
                </>
              ) : null}
              {user?.role === 'FACULTY' ? (
                <NavLink to="/faculty" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                  Faculty Workspace
                </NavLink>
              ) : null}
              {user?.role === 'STUDENT' ? (
                <NavLink to="/student" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                  Student Workspace
                </NavLink>
              ) : null}
              <NavLink to="/change-password" className={navLinkClass} onClick={() => setMobileMenuOpen(false)}>
                Security
              </NavLink>
              <button
                type="button"
                onClick={handleLogout}
                className="mt-2 inline-flex items-center justify-center gap-2 rounded-lg border border-slate-600 px-3 py-2 text-sm font-medium text-white hover:bg-navy-800"
              >
                <LogOut className="h-4 w-4" aria-hidden="true" />
                Sign out
              </button>
            </div>
          </nav>
        ) : null}
      </header>

      <main id="main-content" tabIndex={-1} className="mx-auto max-w-7xl px-4 py-8 sm:px-6">
        <Outlet />
      </main>
    </div>
  );
}
