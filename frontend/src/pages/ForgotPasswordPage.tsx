import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowLeft, Mail } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button } from '../components/ui/Button';
import { authService } from '../services/authService';

export function ForgotPasswordPage() {
  const emailId = useId();
  const [mode, setMode] = useState<'reset' | 'activation'>('reset');
  const [email, setEmail] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [successMessage, setSuccessMessage] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'Account Recovery | University Assessment Platform';
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setSuccessMessage(null);

    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
      setError('Please enter a valid institutional email address.');
      return;
    }

    setSubmitting(true);
    try {
      const res =
        mode === 'reset'
          ? await authService.forgotPassword(email.trim())
          : await authService.resendActivation(email.trim());
      setSuccessMessage(res.message);
      setEmail('');
    } catch (err) {
      if (err instanceof ApiClientError) {
        setError(err.message);
      } else {
        setError('Unable to process your request right now. Please try again shortly.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div>
      <p className="font-mono text-[11px] font-semibold uppercase tracking-[0.08em] text-lavender-deep">
        Account Help
      </p>
      <h1 className="mt-1.5 font-display text-2xl font-bold tracking-[-0.02em] text-charcoal">
        {mode === 'reset' ? 'Reset your password' : 'Resend activation email'}
      </h1>
      <p className="mt-1.5 text-sm leading-relaxed text-charcoal-muted">
        {mode === 'reset'
          ? 'Enter your institutional email address and we will send you a password reset link.'
          : 'Need a new activation link? Enter your institutional email address below.'}
      </p>

      <div className="mt-4 flex gap-2">
        <Button
          type="button"
          size="sm"
          variant={mode === 'reset' ? 'primary' : 'outline'}
          onClick={() => {
            setMode('reset');
            setError(null);
            setSuccessMessage(null);
          }}
        >
          Password Reset
        </Button>
        <Button
          type="button"
          size="sm"
          variant={mode === 'activation' ? 'primary' : 'outline'}
          onClick={() => {
            setMode('activation');
            setError(null);
            setSuccessMessage(null);
          }}
        >
          Resend Activation
        </Button>
      </div>

      {error ? (
        <div className="mt-4">
          <AlertBanner variant="error" message={error} />
        </div>
      ) : null}

      {successMessage ? (
        <div className="mt-4">
          <AlertBanner variant="success" title="Request Received" message={successMessage} />
        </div>
      ) : null}

      <form onSubmit={handleSubmit} className="mt-5 space-y-4">
        <div>
          <label htmlFor={emailId} className="block text-xs font-semibold text-charcoal">
            Institutional email address
          </label>
          <input
            id={emailId}
            type="email"
            required
            spellCheck={false}
            autoCapitalize="none"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            placeholder="name@university.edu"
            className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
          />
        </div>

        <Button type="submit" size="lg" className="w-full" disabled={submitting}>
          <Mail className="h-4 w-4" aria-hidden="true" />
          <span>
            {submitting
              ? 'Sending...'
              : mode === 'reset'
                ? 'Send Reset Link'
                : 'Resend Activation Email'}
          </span>
        </Button>
      </form>

      <div className="mt-5 border-t border-sand-line pt-4">
        <Link
          to="/login"
          className="inline-flex items-center gap-1.5 text-xs font-semibold text-charcoal underline underline-offset-2"
        >
          <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
          <span>Back to Sign In</span>
        </Link>
      </div>
    </div>
  );
}
