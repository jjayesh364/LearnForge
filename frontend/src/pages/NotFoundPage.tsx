import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { Compass } from 'lucide-react';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { buttonClasses } from '../components/ui/Button';
import { Card, CardContent } from '../components/ui/Card';
import { useAuth } from '../context/AuthContext';

export function NotFoundPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Page Not Found | University Assessment Platform';
  }, []);

  const homePath = user ? getHomePathForRole(user.role) : '/login';

  return (
    <div className="flex min-h-screen items-center justify-center bg-cream px-4 py-12">
      <Card className="w-full max-w-lg bg-sand">
        <CardContent className="p-8 text-center">
          <div className="mx-auto flex h-12 w-12 items-center justify-center rounded-control bg-mustard text-charcoal">
            <Compass className="h-6 w-6" aria-hidden="true" />
          </div>
          <p className="mt-4 font-mono text-xs font-semibold uppercase tracking-[0.08em] text-lavender-deep">
            404 — Route Not Found
          </p>
          <h1 className="mt-1.5 font-display text-2xl font-bold tracking-tight text-charcoal">Page Not Found</h1>
          <p className="mt-2 text-sm leading-relaxed text-charcoal-muted">
            The requested route does not exist in the current platform release.
          </p>
          <Link to={homePath} className={buttonClasses({ className: 'mt-6' })}>
            Go Home
          </Link>
        </CardContent>
      </Card>
    </div>
  );
}