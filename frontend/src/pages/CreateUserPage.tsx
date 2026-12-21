import { useEffect, useId, useState } from 'react';
import { Link } from 'react-router-dom';
import { ArrowLeft, Check, Copy } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { PageHeader } from '../components/ui/PageHeader';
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
      <PageHeader
        eyebrow="User Provisioning"
        title="Create User Account"
        description="Provision an invited account with a single-use cryptographic activation token (no email server is configured in Phase 1)."
        actions={
          <Link to="/admin/users" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            Back to Users
          </Link>
        }
      />

      {error ? <AlertBanner variant="error" message={error} /> : null}

      {created ? (
        <Card className="border-olive-border bg-olive-tint">
          <CardContent className="space-y-4">
            <h2 className="font-display text-lg font-bold text-charcoal">
              Account Provisioned: {created.user.name} ({created.user.email})
            </h2>
            <p className="text-sm leading-relaxed text-olive">
              Deliver this single-use activation link securely to the user. Only the SHA-256 hash is stored in PostgreSQL;{' '}
              <strong>this token cannot be viewed again after leaving this page.</strong>
            </p>

            <div className="rounded-control border border-olive-border bg-cream p-3 font-mono text-xs text-charcoal break-all">
              {activationLink}
            </div>

            <div className="flex flex-wrap items-center gap-3">
              <Button variant="success" size="sm" onClick={copyActivationLink}>
                {copied ? <Check className="h-4 w-4" aria-hidden="true" /> : <Copy className="h-4 w-4" aria-hidden="true" />}
                {copied ? 'Copied link' : 'Copy activation link'}
              </Button>
              <Link
                to={`/admin/users/${created.user.id}`}
                className={buttonClasses({ variant: 'outline', size: 'sm' })}
              >
                View User Details
              </Link>
              <span className="font-mono text-xs text-olive tabular-nums">
                Expires: {new Date(created.provisioningToken.expiresAt).toLocaleString()}
              </span>
            </div>
          </CardContent>
        </Card>
      ) : null}

      <Card>
        <CardHeader>
          <div>
            <CardTitle>Account Details</CardTitle>
            <CardDescription>Assign an institutional email and platform role.</CardDescription>
          </div>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSubmit} className="space-y-5">
            <div>
              <label htmlFor={nameId} className="block text-xs font-semibold text-charcoal">
                Full name <span aria-hidden="true" className="text-terracotta">*</span>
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
                className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
              />
            </div>

            <div>
              <label htmlFor={emailId} className="block text-xs font-semibold text-charcoal">
                Institutional email <span aria-hidden="true" className="text-terracotta">*</span>
              </label>
              <input
                id={emailId}
                name="email"
                type="email"
                spellCheck={false}
                autoCapitalize="none"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
              />
            </div>

            <div>
              <label htmlFor={roleId} className="block text-xs font-semibold text-charcoal">
                Assigned role <span aria-hidden="true" className="text-terracotta">*</span>
              </label>
              <select
                id={roleId}
                name="role"
                value={role}
                onChange={(e) => setRole(e.target.value as UserRole)}
                className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
              >
                <option value="STUDENT">STUDENT</option>
                <option value="FACULTY">FACULTY</option>
                <option value="ADMIN">ADMIN</option>
              </select>
            </div>

            <div className="pt-1">
              <Button type="submit" disabled={submitting}>
                {submitting ? 'Provisioning...' : 'Create Account & Generate Token'}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}