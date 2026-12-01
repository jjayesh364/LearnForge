import { useEffect, useId, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { authService } from '../services/authService';

export function ActivateAccountPage() {
  const [searchParams] = useSearchParams();
  const tokenId = useId();
  const passwordId = useId();
  const passwordHelpId = useId();

  const [token, setToken] = useState(searchParams.get('token') ?? '');
  const [newPassword, setNewPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [activatedEmail, setActivatedEmail] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'Activate Account | University Assessment Platform';
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);

    if (token.trim().length < 16) {
      setError('Enter the full single-use activation or reset token provided by your administrator.');
      return;
    }
    if (newPassword.length < 12 || newPassword.length > 128) {
      setError('Password must be between 12 and 128 characters.');
      return;
    }

    setSubmitting(true);
    try {
      const user = await authService.activateAccount({
        token: token.trim(),
        newPassword,
      });
      setActivatedEmail(user.email);
      setNewPassword('');
      setToken('');
    } catch (err) {
      if (err instanceof ApiClientError) {
        setError(err.message);
      } else {
        setError('Unable to activate account. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div>
      <h1 className="text-xl font-bold text-slate-900">Activate Account or Reset Password</h1>
      <p className="mt-1 text-sm text-slate-600">
        Enter your single-use provisioning token and choose a strong password.
      </p>

      {error ? (
        <div className="mt-4">
          <AlertBanner variant="error" message={error} />
        </div>
      ) : null}

      {activatedEmail ? (
        <div className="mt-5 space-y-4">
          <AlertBanner
            variant="success"
            title="Account Ready"
            message={`Credentials have been set for ${activatedEmail}. You may now sign in.`}
          />
          <Link
            to="/login"
            className="block w-full rounded-lg bg-navy-900 px-4 py-2.5 text-center text-sm font-semibold text-white hover:bg-navy-800"
          >
            Continue to Sign In
          </Link>
        </div>
      ) : (
        <form onSubmit={handleSubmit} className="mt-6 space-y-5">
          <div>
            <label htmlFor={tokenId} className="block text-sm font-medium text-slate-800">
              Single-use token <span aria-hidden="true" className="text-red-600">*</span>
            </label>
            <input
              id={tokenId}
              name="token"
              type="text"
              spellCheck={false}
              autoCapitalize="none"
              autoCorrect="off"
              required
              value={token}
              onChange={(e) => setToken(e.target.value)}
              className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 font-mono text-sm text-slate-900 shadow-sm focus:border-navy-800"
            />
          </div>

          <div>
            <label htmlFor={passwordId} className="block text-sm font-medium text-slate-800">
              New password <span aria-hidden="true" className="text-red-600">*</span>
            </label>
            <input
              id={passwordId}
              name="newPassword"
              type="password"
              autoComplete="new-password"
              minLength={12}
              maxLength={128}
              required
              aria-describedby={passwordHelpId}
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
              className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900 shadow-sm focus:border-navy-800"
            />
            <p id={passwordHelpId} className="mt-1.5 text-xs text-slate-600">
              Minimum 12 characters. Passphrases are encouraged.
            </p>
          </div>

          <button
            type="submit"
            disabled={submitting}
            className="w-full rounded-lg bg-navy-900 px-4 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-navy-800 disabled:opacity-50"
          >
            {submitting ? 'Setting password...' : 'Set Password & Activate'}
          </button>
        </form>
      )}

      <div className="mt-6 border-t border-slate-200 pt-4 text-center text-sm text-slate-600">
        <Link to="/login" className="font-semibold text-navy-900 underline hover:text-navy-800">
          Back to Sign In
        </Link>
      </div>
    </div>
  );
}
