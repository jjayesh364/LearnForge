import { useEffect, useId, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { Eye, EyeOff } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { getHomePathForRole } from '../components/ProtectedRoute';
import { useAuth } from '../context/AuthContext';

const INSTITUTIONAL_EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

export function isValidLoginEmail(
  rawEmail: string,
  isDevMode: boolean = import.meta.env.DEV,
): boolean {
  const normalized = rawEmail.trim().toLowerCase();
  if (!normalized) {
    return false;
  }
  if (isDevMode && normalized === 'admin@localhost') {
    return true;
  }
  return INSTITUTIONAL_EMAIL_REGEX.test(normalized);
}

export function LoginPage() {
  const { user, login } = useAuth();
  const navigate = useNavigate();

  const emailId = useId();
  const passwordId = useId();
  const emailErrId = useId();
  const passErrId = useId();

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showPassword, setShowPassword] = useState(false);
  const [touched, setTouched] = useState({ email: false, password: false });
  const [submitting, setSubmitting] = useState(false);
  const [serverError, setServerError] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'Sign In | University Assessment Platform';
  }, []);

  useEffect(() => {
    if (user) {
      navigate(user.mustChangePassword ? '/change-password' : getHomePathForRole(user.role), {
        replace: true,
      });
    }
  }, [user, navigate]);

  const emailError =
    touched.email && !isValidLoginEmail(email)
      ? 'Please enter a valid institutional email address.'
      : null;

  const passwordError =
    touched.password && !password ? 'Please enter your password.' : null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setTouched({ email: true, password: true });
    setServerError(null);

    const trimmedEmail = email.trim();
    if (!isValidLoginEmail(trimmedEmail) || !password) {
      return;
    }

    setSubmitting(true);
    try {
      const authenticated = await login({ email: trimmedEmail, password });
      navigate(
        authenticated.mustChangePassword ? '/change-password' : getHomePathForRole(authenticated.role),
        { replace: true },
      );
    } catch (err) {
      if (err instanceof ApiClientError) {
        setServerError(err.message);
      } else {
        setServerError('Unable to reach the authentication server. Please try again.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div>
      <h1 className="text-xl font-bold text-slate-900">Sign in to your account</h1>
      <p className="mt-1 text-sm text-slate-600">
        Access assessments, curriculum management, and security controls.
      </p>

      {serverError ? (
        <div className="mt-4">
          <AlertBanner variant="error" message={serverError} />
        </div>
      ) : null}

      <form onSubmit={handleSubmit} noValidate className="mt-6 space-y-5">
        <div>
          <label htmlFor={emailId} className="block text-sm font-medium text-slate-800">
            Email address <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <input
            id={emailId}
            name="email"
            type="email"
            autoComplete="username"
            spellCheck={false}
            enterKeyHint="next"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            onBlur={() => setTouched((prev) => ({ ...prev, email: true }))}
            aria-invalid={emailError ? 'true' : undefined}
            aria-describedby={emailError ? emailErrId : undefined}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900 shadow-sm focus:border-navy-800"
          />
          {emailError ? (
            <p id={emailErrId} className="mt-1.5 text-xs font-medium text-red-700">
              {emailError}
            </p>
          ) : null}
        </div>

        <div>
          <div className="flex items-center justify-between">
            <label htmlFor={passwordId} className="block text-sm font-medium text-slate-800">
              Password <span aria-hidden="true" className="text-red-600">*</span>
            </label>
            <button
              type="button"
              aria-pressed={showPassword}
              aria-label={showPassword ? 'Hide password' : 'Show password'}
              onClick={() => setShowPassword((prev) => !prev)}
              className="inline-flex items-center gap-1 rounded px-2 py-1 text-xs font-medium text-slate-600 hover:bg-slate-100 hover:text-slate-900"
            >
              {showPassword ? <EyeOff className="h-3.5 w-3.5" aria-hidden="true" /> : <Eye className="h-3.5 w-3.5" aria-hidden="true" />}
              {showPassword ? 'Hide' : 'Show'}
            </button>
          </div>
          <input
            id={passwordId}
            name="password"
            type={showPassword ? 'text' : 'password'}
            autoComplete="current-password"
            enterKeyHint="done"
            required
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            onBlur={() => setTouched((prev) => ({ ...prev, password: true }))}
            aria-invalid={passwordError ? 'true' : undefined}
            aria-describedby={passwordError ? passErrId : undefined}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900 shadow-sm focus:border-navy-800"
          />
          {passwordError ? (
            <p id={passErrId} className="mt-1.5 text-xs font-medium text-red-700">
              {passwordError}
            </p>
          ) : null}
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="w-full rounded-lg bg-navy-900 px-4 py-2.5 text-sm font-semibold text-white shadow-sm hover:bg-navy-800 disabled:opacity-50"
        >
          {submitting ? 'Signing in...' : 'Sign In'}
        </button>
      </form>

      <div className="mt-6 border-t border-slate-200 pt-4 text-center text-sm text-slate-600">
        Have an administrator-issued activation or reset token?{' '}
        <Link to="/activate" className="font-semibold text-navy-900 underline hover:text-navy-800">
          Activate account
        </Link>
      </div>
    </div>
  );
}
