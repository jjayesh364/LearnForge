import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { KeyRound, ShieldCheck, User } from 'lucide-react';
import { buttonClasses } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { StatusPill } from '../../components/ui/StatusPill';
import { DesktopAboutSection } from '../../components/DesktopAboutSection';
import { useAuth } from '../../context/AuthContext';
import { cn } from '../../lib/cn';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';

export function FacultySettingsPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Faculty Settings | LearnForge';
  }, []);

  const editPermsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const activePerms = (editPermsQuery.data ?? []).filter((p) => p.status === 'ACTIVE');

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div>
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">Settings</h1>
        <p className="mt-1 text-sm text-charcoal-muted">
          Review your authenticated faculty profile, course edit permissions, and security options.
        </p>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="rounded-2xl">
          <CardHeader>
            <div className="flex items-center gap-2">
              <User className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
              <CardTitle className="text-base">Faculty Profile</CardTitle>
            </div>
            <CardDescription>Authenticated institutional account details.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3 text-sm">
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Name</span>
              <span className="font-semibold text-charcoal">{user?.name ?? '—'}</span>
            </div>
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Email</span>
              <span className="font-mono text-xs text-charcoal">{user?.email ?? '—'}</span>
            </div>
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Role</span>
              <StatusPill label={user?.role ?? 'FACULTY'} tone="lavender" />
            </div>
            <div className="flex items-center justify-between">
              <span className="text-charcoal-muted">Account Status</span>
              <StatusPill label={user?.status ?? 'ACTIVE'} tone="success" />
            </div>
          </CardContent>
        </Card>

        <Card className="rounded-2xl">
          <CardHeader>
            <div className="flex items-center gap-2">
              <ShieldCheck className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
              <CardTitle className="text-base">Account Security &amp; Access</CardTitle>
            </div>
            <CardDescription>Manage your password and view granted Draft Studio scopes.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="rounded-xl border border-sand-line bg-cream p-3.5 text-xs">
              <p className="font-semibold text-charcoal">
                Active Draft Studio Permissions: {activePerms.length}
              </p>
              <p className="mt-1 text-charcoal-muted">
                Course and version edit permissions are scoped and audited by Administrators.
              </p>
            </div>
            <Link
              to="/change-password"
              className={cn(buttonClasses({ variant: 'primary', size: 'sm' }), 'rounded-xl')}
            >
              <KeyRound className="h-4 w-4" aria-hidden="true" />
              <span>Update Password</span>
            </Link>
          </CardContent>
        </Card>
      </div>

      <DesktopAboutSection />
    </div>
  );
}
