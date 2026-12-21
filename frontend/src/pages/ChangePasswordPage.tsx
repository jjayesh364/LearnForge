import { useEffect, useId, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Eye, EyeOff, KeyRound } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { PageHeader } from '../components/ui/PageHeader';
import { useAuth } from '../context/AuthContext';
import { authService } from '../services/authService';

export function ChangePasswordPage() {
  const { user, refreshUser } = useAuth();
  const navigate = useNavigate();

  const currentId = useId();
  const newId = useId();
  const helpId = useId();

  const [currentPassword, setCurrentPassword] = useState('');
  const [newPassword, setNewPassword] = useState('');
  const [showCurrent, setShowCurrent] = useState(false);
  const [showNew, setShowNew] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'Change Password | University Assessment Platform';
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccess(null);

    if (newPassword.length < 12 || newPassword.length > 128) {
      setError('New password must be between 12 and 128 characters.');
      return;
    }

    setSubmitting(true);
    try {
      await authService.changePassword({ currentPassword, newPassword });
      const updated = await refreshUser();
      setCurrentPassword('');
      setNewPassword('');
      setSuccess('Your password has been updated.');
      if (updated && user?.mustChangePassword) {
        navigate(getHomePathForRole(updated.role), { replace: true });
      }
    } catch (err) {
      if (err instanceof ApiClientError) {
        setError(err.message);
      } else {
        setError('Unable to update password.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="mx-auto max-w-xl space-y-6">
      <PageHeader
        eyebrow="Account Security"
        title="Change Password"
        description="Update your authentication credentials. Changing your password rotates your active session identifier."
      />

      {user?.mustChangePassword ? (
        <AlertBanner
          variant="info"
          title="Password change required"
          message="Your account requires a password update before you can access platform modules."
        />
      ) : null}

      {error ? <AlertBanner variant="error" message={error} /> : null}
      {success ? <AlertBanner variant="success" message={success} /> : null}

      <Card>
        <CardHeader>
          <div className="flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-control bg-mustard text-charcoal">
              <KeyRound className="h-4 w-4" aria-hidden="true" />
            </span>
            <div>
              <CardTitle>Update Credentials</CardTitle>
              <CardDescription>Minimum 12 characters; avoid reusing your current password.</CardDescription>
            </div>
          </div>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSubmit} className="space-y-5">
            <div>
              <div className="flex items-center justify-between">
                <label htmlFor={currentId} className="block text-xs font-semibold text-charcoal">
                  Current password <span aria-hidden="true" className="text-terracotta">*</span>
                </label>
                <button
                  type="button"
                  aria-pressed={showCurrent}
                  aria-label={showCurrent ? 'Hide current password' : 'Show current password'}
                  onClick={() => setShowCurrent((prev) => !prev)}
                  className="inline-flex items-center gap-1 rounded-control px-2 py-1 text-xs font-semibold text-lavender-deep hover:bg-sand"
                >
                  {showCurrent ? <EyeOff className="h-3.5 w-3.5" aria-hidden="true" /> : <Eye className="h-3.5 w-3.5" aria-hidden="true" />}
                  {showCurrent ? 'Hide' : 'Show'}
                </button>
              </div>
              <input
                id={currentId}
                name="currentPassword"
                type={showCurrent ? 'text' : 'password'}
                autoComplete="current-password"
                required
                value={currentPassword}
                onChange={(e) => setCurrentPassword(e.target.value)}
                className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
              />
            </div>

            <div>
              <div className="flex items-center justify-between">
                <label htmlFor={newId} className="block text-xs font-semibold text-charcoal">
                  New password <span aria-hidden="true" className="text-terracotta">*</span>
                </label>
                <button
                  type="button"
                  aria-pressed={showNew}
                  aria-label={showNew ? 'Hide new password' : 'Show new password'}
                  onClick={() => setShowNew((prev) => !prev)}
                  className="inline-flex items-center gap-1 rounded-control px-2 py-1 text-xs font-semibold text-lavender-deep hover:bg-sand"
                >
                  {showNew ? <EyeOff className="h-3.5 w-3.5" aria-hidden="true" /> : <Eye className="h-3.5 w-3.5" aria-hidden="true" />}
                  {showNew ? 'Hide' : 'Show'}
                </button>
              </div>
              <input
                id={newId}
                name="newPassword"
                type={showNew ? 'text' : 'password'}
                autoComplete="new-password"
                minLength={12}
                maxLength={128}
                required
                aria-describedby={helpId}
                value={newPassword}
                onChange={(e) => setNewPassword(e.target.value)}
                className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
              />
              <p id={helpId} className="mt-1.5 text-xs text-charcoal-subtle">
                Use at least 12 characters and avoid reusing your current password.
              </p>
            </div>

            <div className="pt-1">
              <Button type="submit" disabled={submitting}>
                {submitting ? 'Updating...' : 'Save New Password'}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}