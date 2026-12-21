import { useEffect, useId, useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { ArrowUpRight, Eye, EyeOff } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button, buttonClasses } from '../components/ui/Button';
import { authService } from '../services/authService';

export function ActivateAccountPage() {
  const [searchParams] = useSearchParams();
  const tokenId = useId();
  const passwordId = useId();
  const passwordHelpId = useId();

  const [token, setToken] = useState(searchParams.get('token') ?? '');
  const [newPassword, setNewPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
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
      <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.08em] text-lavender-deep">
        Account Onboarding
      </p>
      <h1 className="mt-1.5 font-display text-2xl font-bold tracking-[-0.02em] text-charcoal">
        Activate Account or Reset Password
      </h1>
      <p className="mt-1.5 text-sm leading-relaxed text-charcoal-muted">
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
          <Link to="/login" className={buttonClasses({ size: 'lg', className: 'w-full' })}>
            Continue to Sign In
          </Link>
        </div>
      ) : (
        <form onSubmit={handleSubmit} className="mt-6 space-y-5">
          <div>
            <label htmlFor={tokenId} className="block text-xs font-semibold text-charcoal">
              Single-use token <span aria-hidden="true" className="text-terracotta">*</span>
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
              className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 font-mono text-sm text-charcoal focus:border-charcoal"
            />
          </div>

          <div>
            <div className="flex items-center justify-between">
              <label htmlFor={passwordId} className="block text-xs font-semibold text-charcoal">
                New password <span aria-hidden="true" className="text-terracotta">*</span>
              </label>
              <button
                type="button"
                aria-pressed={showPassword}
                aria-label={showPassword ? 'Hide password' : 'Show password'}
                onClick={() => setShowPassword((prev) => !prev)}
                className="inline-flex items-center gap-1 rounded-control px-2 py-1 text-xs font-semibold text-lavender-deep hover:bg-cream"
              >
                {showPassword ? <EyeOff className="h-3.5 w-3.5" aria-hidden="true" /> : <Eye className="h-3.5 w-3.5" aria-hidden="true" />}
                {showPassword ? 'Hide' : 'Show'}
              </button>
            </div>
            <input
              id={passwordId}
              name="newPassword"
              type={showPassword ? 'text' : 'password'}
              autoComplete="new-password"
              minLength={12}
              maxLength={128}
              required
              aria-describedby={passwordHelpId}
              value={newPassword}
              onChange={(e) => setNewPassword(e.target.value)}
              className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
            />
            <p id={passwordHelpId} className="mt-1.5 text-xs text-charcoal-subtle">
              Minimum 12 characters. Passphrases are encouraged.
            </p>
          </div>

          <Button type="submit" size="lg" disabled={submitting} className="w-full">
            <span>{submitting ? 'Setting password...' : 'Set Password & Activate'}</span>
            <ArrowUpRight className="h-4 w-4" aria-hidden="true" />
          </Button>
        </form>
      )}

      <div className="mt-6 border-t border-sand-strong/60 pt-4 text-center text-xs text-charcoal-muted">
        <Link to="/login" className="font-semibold text-lavender-deep underline hover:text-charcoal">
          Back to Sign In
        </Link>
      </div>
    </div>
  );
}