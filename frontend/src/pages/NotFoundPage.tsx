import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { useAuth } from '../context/AuthContext';

export function NotFoundPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Page Not Found | University Assessment Platform';
  }, []);

  const homePath = user ? getHomePathForRole(user.role) : '/login';

  return (
    <div className="mx-auto max-w-lg rounded-2xl border border-slate-200 bg-white p-8 text-center shadow-sm">
      <p className="text-sm font-semibold uppercase tracking-widest text-slate-500">404</p>
      <h1 className="mt-2 text-2xl font-bold text-slate-900">Page Not Found</h1>
      <p className="mt-2 text-sm text-slate-600">
        The requested route does not exist in Phase 1 of the platform.
      </p>
      <Link
        to={homePath}
        className="mt-6 inline-block rounded-lg bg-navy-900 px-5 py-2.5 text-sm font-semibold text-white hover:bg-navy-800"
      >
        Go Home
      </Link>
    </div>
  );
}
