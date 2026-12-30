import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { Moon, ShieldCheck, Sun } from 'lucide-react';
import { Button, buttonClasses, Card, CardContent, DetailList, PageHeader } from '../components/ui';
import { DesktopAboutSection } from '../components/DesktopAboutSection';
import { useAuth } from '../context/AuthContext';
import { useTheme } from '../context/ThemeContext';

export function AdminSettingsPage() {
  const { user } = useAuth();
  const { theme, toggleTheme } = useTheme();

  useEffect(() => {
    document.title = 'Settings | University Assessment Platform';
  }, []);

  return (
    <div className="space-y-5">
      <PageHeader
        title="Settings"
        description="Platform preferences, administrator profile, and account security"
      />

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardContent className="space-y-4">
            <h2 className="font-display text-base font-bold text-[var(--ink)]">Administrator Profile</h2>
            <DetailList
              items={[
                { label: 'Full name', value: user?.name ?? 'Administrator' },
                { label: 'Email address', value: user?.email ?? '—' },
                { label: 'Role', value: user?.role ?? 'ADMIN' },
                { label: 'Account status', value: user?.status ?? 'ACTIVE' },
              ]}
            />
          </CardContent>
        </Card>

        <Card>
          <CardContent className="space-y-4">
            <h2 className="font-display text-base font-bold text-[var(--ink)]">Preferences &amp; Security</h2>
            <div className="flex items-center justify-between rounded-[8px] border border-[var(--line)] bg-[var(--soft)] px-3.5 py-2.5">
              <div>
                <p className="text-xs font-semibold text-[var(--ink)]">Appearance Theme</p>
                <p className="text-[11px] text-[var(--muted)]">
                  Current mode: {theme === 'dark' ? 'Dark' : 'Light'}
                </p>
              </div>
              <Button type="button" variant="outline" size="sm" onClick={toggleTheme}>
                {theme === 'dark' ? <Sun className="h-3.5 w-3.5" /> : <Moon className="h-3.5 w-3.5" />}
                <span>Switch to {theme === 'dark' ? 'Light' : 'Dark'}</span>
              </Button>
            </div>

            <div className="flex items-center justify-between rounded-[8px] border border-[var(--line)] bg-[var(--soft)] px-3.5 py-2.5">
              <div>
                <p className="text-xs font-semibold text-[var(--ink)]">Password &amp; Session Security</p>
                <p className="text-[11px] text-[var(--muted)]">Update your account password</p>
              </div>
              <Link to="/change-password" className={buttonClasses({ variant: 'primary', size: 'sm' })}>
                <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Manage</span>
              </Link>
            </div>
          </CardContent>
        </Card>
      </div>

      <DesktopAboutSection />
    </div>
  );
}
