import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { Copy, Check } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { adminService } from '../services/adminService';
import type { CreateUserResponse, UserRole } from '../types/api';

export function CreateUserPage() {
  const nameId = useId();
  const emailId = useId();
  const roleId = useId();

  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [role, setRole] = useState<UserRole>('STUDENT');
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<CreateUserResponse | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    document.title = 'Create User | University Assessment Platform';
  }, []);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setCopied(false);

    if (name.trim().length < 2) {
      setError('Full name must be at least 2 characters.');
      return;
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
      setError('Enter a valid email address.');
      return;
    }

    setSubmitting(true);
    try {
      const response = await adminService.createUser({
        name: name.trim(),
        email: email.trim(),
        role,
      });
      setCreated(response);
      setName('');
      setEmail('');
    } catch (err) {
      if (err instanceof ApiClientError) {
        setError(err.message);
      } else {
        setError('Unable to create user account.');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const activationLink = created
    ? `${window.location.origin}/activate?token=${encodeURIComponent(created.provisioningToken.oneTimeToken)}`
    : '';

  const copyActivationLink = async () => {
    if (!activationLink) return;
    await navigator.clipboard.writeText(activationLink);
    setCopied(true);
  };

  return (
    <div className="mx-auto max-w-2xl space-y-6">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-2xl font-bold text-slate-900">Create User Account</h1>
          <p className="mt-1 text-sm text-slate-600">
            Provision an invited account with a single-use cryptographic activation token (no email server is configured in Phase 1).
          </p>
        </div>
        <Link to="/admin/users" className="text-sm font-semibold text-navy-900 underline">
          Back to Users
        </Link>
      </div>

      {error ? <AlertBanner variant="error" message={error} /> : null}

      {created ? (
        <section className="space-y-4 rounded-xl border border-emerald-200 bg-emerald-50 p-6">
          <h2 className="text-base font-bold text-emerald-950">
            Account Provisioned: {created.user.name} ({created.user.email})
          </h2>
          <p className="text-sm text-emerald-900">
            Deliver this single-use activation link securely to the user. Only the SHA-256 hash is stored in PostgreSQL;{' '}
            <strong>this token cannot be viewed again after leaving this page.</strong>
          </p>

          <div className="rounded-lg border border-emerald-300 bg-white p-3 font-mono text-xs text-slate-900 break-all">
            {activationLink}
          </div>

          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              onClick={copyActivationLink}
              className="inline-flex items-center gap-1.5 rounded-lg bg-emerald-800 px-3.5 py-2 text-xs font-semibold text-white hover:bg-emerald-900"
            >
              {copied ? <Check className="h-4 w-4" aria-hidden="true" /> : <Copy className="h-4 w-4" aria-hidden="true" />}
              {copied ? 'Copied link' : 'Copy activation link'}
            </button>
            <Link
              to={`/admin/users/${created.user.id}`}
              className="rounded-lg border border-emerald-700 bg-white px-3.5 py-2 text-xs font-semibold text-emerald-900 hover:bg-emerald-100"
            >
              View User Details
            </Link>
            <span className="text-xs text-emerald-900">
              Expires: {new Date(created.provisioningToken.expiresAt).toLocaleString()}
            </span>
          </div>
        </section>
      ) : null}

      <form onSubmit={handleSubmit} className="space-y-5 rounded-xl border border-slate-200 bg-white p-6 shadow-sm">
        <div>
          <label htmlFor={nameId} className="block text-sm font-medium text-slate-800">
            Full name <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <input
            id={nameId}
            name="name"
            type="text"
            autoComplete="name"
            minLength={2}
            maxLength={150}
            required
            value={name}
            onChange={(e) => setName(e.target.value)}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 px-3.5 py-2.5 text-slate-900"
          />
        </div>

        <div>
          <label htmlFor={emailId} className="block text-sm font-medium text-slate-800">
            Institutional email <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <input
            id={emailId}
            name="email"
            type="email"
            spellCheck={false}
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 px-3.5 py-2.5 text-slate-900"
          />
        </div>

        <div>
          <label htmlFor={roleId} className="block text-sm font-medium text-slate-800">
            Assigned role <span aria-hidden="true" className="text-red-600">*</span>
          </label>
          <select
            id={roleId}
            name="role"
            value={role}
            onChange={(e) => setRole(e.target.value as UserRole)}
            className="mt-1.5 block w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-slate-900"
          >
            <option value="STUDENT">STUDENT</option>
            <option value="FACULTY">FACULTY</option>
            <option value="ADMIN">ADMIN</option>
          </select>
        </div>

        <button
          type="submit"
          disabled={submitting}
          className="rounded-lg bg-navy-900 px-5 py-2.5 text-sm font-semibold text-white hover:bg-navy-800 disabled:opacity-50"
        >
          {submitting ? 'Provisioning...' : 'Create Account & Generate Token'}
        </button>
      </form>
    </div>
  );
}
