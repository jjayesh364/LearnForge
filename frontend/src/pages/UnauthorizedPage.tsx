import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { ShieldAlert } from 'lucide-react';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { buttonClasses } from '../components/ui/Button';
import { Card, CardContent } from '../components/ui/Card';
import { useAuth } from '../context/AuthContext';

export function UnauthorizedPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Unauthorized | University Assessment Platform';
  }, []);

  const homePath = user ? getHomePathForRole(user.role) : '/login';

  return (
    <div className="mx-auto max-w-lg py-6">
      <Card className="border-terracotta-border bg-sand-soft">
        <CardContent className="p-8 text-center">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-control bg-terracotta-tint text-terracotta">
            <ShieldAlert className="h-6 w-6" aria-hidden="true" />
          </div>
          <h1 className="mt-4 font-display text-2xl font-bold tracking-tight text-charcoal">Access Denied</h1>
          <p className="mt-2 text-sm leading-relaxed text-charcoal-muted">
            Your current account role does not have permission to view this page or execute this operation.
          </p>
          <Link to={homePath} className={buttonClasses({ className: 'mt-6' })}>
            Return to Workspace
          </Link>
        </CardContent>
      </Card>
    </div>
  );
}