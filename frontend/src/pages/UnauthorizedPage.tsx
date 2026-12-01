import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { ShieldAlert } from 'lucide-react';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { useAuth } from '../context/AuthContext';

export function UnauthorizedPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Unauthorized | University Assessment Platform';
  }, []);

  const homePath = user ? getHomePathForRole(user.role) : '/login';

  return (
    <div className="mx-auto max-w-lg rounded-2xl border border-red-200 bg-white p-8 text-center shadow-sm">
      <ShieldAlert className="mx-auto h-10 w-10 text-red-700" aria-hidden="true" />
      <h1 className="mt-4 text-2xl font-bold text-slate-900">Access Denied</h1>
      <p className="mt-2 text-sm text-slate-600">
        Your current account role does not have permission to view this page or execute this operation.
      </p>
      <Link
        to={homePath}
        className="mt-6 inline-block rounded-lg bg-navy-900 px-5 py-2.5 text-sm font-semibold text-white hover:bg-navy-800"
      >
        Return to Workspace
      </Link>
    </div>
  );
}
