import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { GraduationCap, KeyRound, ShieldCheck, User } from 'lucide-react';
import { buttonClasses } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { StatusPill } from '../../components/ui/StatusPill';
import { DesktopAboutSection } from '../../components/DesktopAboutSection';
import { useAuth } from '../../context/AuthContext';
import { cn } from '../../lib/cn';
import { studentLearningService } from '../../services/studentLearningService';

export function StudentSettingsPage() {
  const { user } = useAuth();

  useEffect(() => {
    document.title = 'Account Settings | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const activeCount = (offeringsQuery.data ?? []).filter((o) => o.accessibleForLearning).length;

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div>
        <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">Account Settings</h1>
        <p className="mt-1 text-sm text-charcoal-muted">
          Review your institutional student profile and manage your account security.
        </p>
      </div>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="rounded-2xl">
          <CardHeader>
            <div className="flex items-center gap-2">
              <User className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
              <CardTitle className="text-base">Profile Information</CardTitle>
            </div>
            <CardDescription>Your authenticated LearnForge student account.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3 text-sm">
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Full Name</span>
              <span className="font-semibold text-charcoal">{user?.name ?? '—'}</span>
            </div>
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Email</span>
              <span className="font-mono text-xs text-charcoal">{user?.email ?? '—'}</span>
            </div>
            <div className="flex items-center justify-between border-b border-sand-line pb-2">
              <span className="text-charcoal-muted">Role</span>
              <StatusPill label={user?.role ?? 'STUDENT'} tone="mustard" />
            </div>
            <div className="flex items-center justify-between">
              <span className="text-charcoal-muted">Status</span>
              <StatusPill label={user?.status ?? 'ACTIVE'} tone="success" />
            </div>
          </CardContent>
        </Card>

        <Card className="rounded-2xl">
          <CardHeader>
            <div className="flex items-center gap-2">
              <ShieldCheck className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
              <CardTitle className="text-base">Security &amp; Enrollment</CardTitle>
            </div>
            <CardDescription>Keep your password updated and track active courses.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="flex items-center gap-3 rounded-xl border border-sand-line bg-cream p-3.5 text-xs">
              <GraduationCap className="h-5 w-5 text-lavender-deep" aria-hidden="true" />
              <div>
                <p className="font-semibold text-charcoal">Active Course Enrollments: {activeCount}</p>
                <p className="mt-0.5 text-charcoal-muted">
                  Enrollments are managed by your department and course instructors.
                </p>
              </div>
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
