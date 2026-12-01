import { useEffect, useId, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { getHomePathForRole } from '../components/ProtectedRoute';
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
    <div className="mx-auto max-w-lg rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
      <h1 className="text-xl font-bold text-slate-900">Change Password</h1>
      <p className="mt-1 text-sm text-slate-600">
        Update your authentication credentials. Changing your password rotates your active session identifier.
      </p>

      {user?.mustChangePassword ? (
        <div className="mt-4">
          <AlertBanner
            variant="info"
            title="Password change required"
            message="Your account requires a password update before you can access platform modules."
          />
        </div>
      ) : null}

      {error ? (
        <div className="mt-4">
          <AlertBanner variant="error" message={error} />
        </div>
      ) : null}

      {success ? (
        <div className="mt-4">
          <AlertBanner variant="success" message={success} />
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="mt-6 space-y-5">
        <div>
          <label htmlFor={currentId} className="block text-sm font-medium text-slate-800">
            Current password <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <input
            id={currentId}
            name="currentPassword"
            type="password"
            autoComplete="current-password"
            required
            value={currentPassword}
            onChange={(e) => setCurrentPassword(e.target.value)}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900 shadow-sm focus:border-navy-800"
          />
        </div>

        <div>
          <label htmlFor={newId} className="block text-sm font-medium text-slate-800">
            New password <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <input
            id={newId}
            name="newPassword"
            type="password"
            autoComplete="new-password"
            minLength={12}
            maxLength={128}
            required
            aria-describedby={helpId}
            value={newPassword}
            onChange={(e) => setNewPassword(e.target.value)}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900 shadow-sm focus:border-navy-800"
          />
          <p id={helpId} className="mt-1.5 text-xs text-slate-600">
            Use at least 12 characters and avoid reusing your current password.
          </p>
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="rounded-lg bg-navy-900 px-5 py-2.5 text-sm font-semibold text-white hover:bg-navy-800 disabled:opacity-50"
        >
          {submitting ? 'Updating...' : 'Save New Password'}
        </button>
      </form>
    </div>
  );
}
