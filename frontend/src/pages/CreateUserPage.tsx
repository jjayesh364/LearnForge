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

const SEMESTER_OPTIONS = Array.from({ length: 12 }, (_, idx) => `Semester ${idx + 1}`);
const ACADEMIC_YEAR_REGEX = /^(\d{4})(?:-(\d{2}|\d{4}))?$/;

function isValidAcademicYear(raw: string): boolean {
  const match = ACADEMIC_YEAR_REGEX.exec(raw.trim());
  if (!match) return false;
  const start = Number(match[1]);
  if (start < 1990 || start > 2100) return false;
  if (!match[2]) return true;
  const end =
    match[2].length === 2 ? Math.floor(start / 100) * 100 + Number(match[2]) : Number(match[2]);
  return end >= start && end <= start + 10;
}

export function CreateUserPage() {
  const nameId = useId();
  const emailId = useId();
  const roleId = useId();
  const regNoId = useId();
  const facultyIdId = useId();
  const departmentId = useId();
  const programmeId = useId();
  const semesterId = useId();
  const sectionId = useId();
  const academicYearId = useId();
  const designationId = useId();

  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [role, setRole] = useState<UserRole>('STUDENT');

  // Shared & Role-specific profile fields
  const [registrationNumber, setRegistrationNumber] = useState('');
  const [facultyIdentifier, setFacultyIdentifier] = useState('');
  const [department, setDepartment] = useState('');
  const [programme, setProgramme] = useState('');
  const [semester, setSemester] = useState('');
  const [sectionGroup, setSectionGroup] = useState('');
  const [academicYear, setAcademicYear] = useState('');
  const [designation, setDesignation] = useState('');

  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<CreateUserResponse | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    document.title = 'Create User | University Assessment Platform';
  }, []);

  const resetAcademicFields = () => {
    setRegistrationNumber('');
    setFacultyIdentifier('');
    setDepartment('');
    setProgramme('');
    setSemester('');
    setSectionGroup('');
    setAcademicYear('');
    setDesignation('');
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setCopied(false);

    if (name.trim().length < 2) {
      setError('Full name must be at least 2 characters.');
      return;
    }
    if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
      setError('Enter a valid institutional email address.');
      return;
    }

    if (role === 'STUDENT') {
      if (registrationNumber.trim().length < 2) {
        setError('Student registration number is required.');
        return;
      }
      if (department.trim().length < 2) {
        setError('Department is required.');
        return;
      }
      if (programme.trim().length < 2) {
        setError('Programme is required.');
        return;
      }
      if (!semester.trim()) {
        setError('Semester is required.');
        return;
      }
      if (academicYear.trim() && !isValidAcademicYear(academicYear)) {
        setError('Academic year must follow YYYY, YYYY-YY, or YYYY-YYYY format (e.g. 2026-2027).');
        return;
      }
    } else if (role === 'FACULTY') {
      if (facultyIdentifier.trim().length < 2) {
        setError('Faculty identifier is required.');
        return;
      }
      if (department.trim().length < 2) {
        setError('Department is required.');
        return;
      }
    }

    setSubmitting(true);
    try {
      const payload =
        role === 'STUDENT'
          ? {
              name: name.trim(),
              email: email.trim(),
              role,
              registrationNumber: registrationNumber.trim(),
              department: department.trim(),
              programme: programme.trim(),
              semester: semester.trim(),
              sectionGroup: sectionGroup.trim() || undefined,
              academicYear: academicYear.trim() || undefined,
            }
          : role === 'FACULTY'
            ? {
                name: name.trim(),
                email: email.trim(),
                role,
                facultyIdentifier: facultyIdentifier.trim(),
                department: department.trim(),
                designation: designation.trim() || undefined,
              }
            : {
                name: name.trim(),
                email: email.trim(),
                role,
              };

      const response = await adminService.createUser(payload);
      setCreated(response);
      setName('');
      setEmail('');
      resetAcademicFields();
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

  const activationLink =
    created && created.provisioningToken.oneTimeToken
      ? `${window.location.origin}/activate?token=${encodeURIComponent(created.provisioningToken.oneTimeToken)}`
      : '';

  const copyActivationLink = async () => {
    if (!activationLink) return;
    await navigator.clipboard.writeText(activationLink);
    setCopied(true);
  };

  return (
    <div className="mx-auto max-w-3xl space-y-6">
      <PageHeader
        eyebrow="User Provisioning"
        title="Create User Account"
        description="Provision an invited account with complete institutional profile details and automatically queue an activation email."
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
              An activation email has been queued for <strong>{created.user.email}</strong>.
              {activationLink ? (
                <>
                  {' '}
                  In local development mode, you may also copy the single-use activation link below:
                </>
              ) : null}
            </p>

            {activationLink ? (
              <div className="rounded-control border border-olive-border bg-cream p-3 font-mono text-xs text-charcoal break-all">
                {activationLink}
              </div>
            ) : null}

            <div className="flex flex-wrap items-center gap-3">
              {activationLink ? (
                <Button variant="success" size="sm" onClick={copyActivationLink}>
                  {copied ? <Check className="h-4 w-4" aria-hidden="true" /> : <Copy className="h-4 w-4" aria-hidden="true" />}
                  {copied ? 'Copied link' : 'Copy activation link'}
                </Button>
              ) : null}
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
          <CardTitle>Account &amp; Profile Details</CardTitle>
          <CardDescription>
            Fields marked with <span className="text-terracotta">*</span> are required. Accounts are
            created without passwords until the user activates via email.
          </CardDescription>
        </CardHeader>
        <CardContent>
          <form onSubmit={handleSubmit} noValidate className="space-y-6">
            {/* 1. Personal and account details */}
            <fieldset className="space-y-4">
              <legend className="font-display text-sm font-bold text-charcoal border-b border-sand-line pb-2 w-full">
                1. Personal and Account Details
              </legend>

              <div className="grid gap-4 sm:grid-cols-2">
                <div>
                  <label htmlFor={nameId} className="block text-xs font-semibold text-charcoal">
                    Full name <span aria-hidden="true" className="text-terracotta">*</span>
                  </label>
                  <input
                    id={nameId}
                    type="text"
                    required
                    value={name}
                    onChange={(e) => setName(e.target.value)}
                    placeholder="e.g. Ada Lovelace"
                    className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                  />
                </div>

                <div>
                  <label htmlFor={emailId} className="block text-xs font-semibold text-charcoal">
                    Institutional email <span aria-hidden="true" className="text-terracotta">*</span>
                  </label>
                  <input
                    id={emailId}
                    type="email"
                    required
                    spellCheck={false}
                    autoCapitalize="none"
                    value={email}
                    onChange={(e) => setEmail(e.target.value)}
                    placeholder="e.g. name@university.edu"
                    className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                  />
                </div>
              </div>

              <div>
                <label htmlFor={roleId} className="block text-xs font-semibold text-charcoal">
                  Assigned role <span aria-hidden="true" className="text-terracotta">*</span>
                </label>
                <select
                  id={roleId}
                  value={role}
                  onChange={(e) => {
                    setRole(e.target.value as UserRole);
                    setError(null);
                  }}
                  className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal sm:max-w-xs"
                >
                  <option value="STUDENT">Student</option>
                  <option value="FACULTY">Faculty</option>
                  <option value="ADMIN">Administrator</option>
                </select>
              </div>
            </fieldset>

            {/* 2. Academic information */}
            {role === 'STUDENT' ? (
              <fieldset className="space-y-4">
                <legend className="font-display text-sm font-bold text-charcoal border-b border-sand-line pb-2 w-full">
                  2. Academic Information (Student)
                </legend>

                <div className="grid gap-4 sm:grid-cols-2">
                  <div>
                    <label htmlFor={regNoId} className="block text-xs font-semibold text-charcoal">
                      Registration number <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <input
                      id={regNoId}
                      type="text"
                      required
                      value={registrationNumber}
                      onChange={(e) => setRegistrationNumber(e.target.value)}
                      placeholder="e.g. REG2026001"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div>
                    <label htmlFor={departmentId} className="block text-xs font-semibold text-charcoal">
                      Department <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <input
                      id={departmentId}
                      type="text"
                      required
                      value={department}
                      onChange={(e) => setDepartment(e.target.value)}
                      placeholder="e.g. Computer Science"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div>
                    <label htmlFor={programmeId} className="block text-xs font-semibold text-charcoal">
                      Programme <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <input
                      id={programmeId}
                      type="text"
                      required
                      value={programme}
                      onChange={(e) => setProgramme(e.target.value)}
                      placeholder="e.g. B.Tech CSE"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div>
                    <label htmlFor={semesterId} className="block text-xs font-semibold text-charcoal">
                      Semester <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <select
                      id={semesterId}
                      required
                      value={semester}
                      onChange={(e) => setSemester(e.target.value)}
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    >
                      <option value="">Select semester...</option>
                      {SEMESTER_OPTIONS.map((sem) => (
                        <option key={sem} value={sem}>
                          {sem}
                        </option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label htmlFor={sectionId} className="block text-xs font-semibold text-charcoal">
                      Section / Group <span className="font-normal text-charcoal-muted">(optional)</span>
                    </label>
                    <input
                      id={sectionId}
                      type="text"
                      value={sectionGroup}
                      onChange={(e) => setSectionGroup(e.target.value)}
                      placeholder="e.g. Section A"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div>
                    <label htmlFor={academicYearId} className="block text-xs font-semibold text-charcoal">
                      Academic year <span className="font-normal text-charcoal-muted">(optional)</span>
                    </label>
                    <input
                      id={academicYearId}
                      type="text"
                      value={academicYear}
                      onChange={(e) => setAcademicYear(e.target.value)}
                      placeholder="e.g. 2026-2027"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>
                </div>
              </fieldset>
            ) : role === 'FACULTY' ? (
              <fieldset className="space-y-4">
                <legend className="font-display text-sm font-bold text-charcoal border-b border-sand-line pb-2 w-full">
                  2. Academic Information (Faculty)
                </legend>

                <div className="grid gap-4 sm:grid-cols-2">
                  <div>
                    <label htmlFor={facultyIdId} className="block text-xs font-semibold text-charcoal">
                      Faculty identifier <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <input
                      id={facultyIdId}
                      type="text"
                      required
                      value={facultyIdentifier}
                      onChange={(e) => setFacultyIdentifier(e.target.value)}
                      placeholder="e.g. FAC2026001"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div>
                    <label htmlFor={departmentId} className="block text-xs font-semibold text-charcoal">
                      Department <span aria-hidden="true" className="text-terracotta">*</span>
                    </label>
                    <input
                      id={departmentId}
                      type="text"
                      required
                      value={department}
                      onChange={(e) => setDepartment(e.target.value)}
                      placeholder="e.g. Computer Science"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>

                  <div className="sm:col-span-2">
                    <label htmlFor={designationId} className="block text-xs font-semibold text-charcoal">
                      Designation <span className="font-normal text-charcoal-muted">(optional)</span>
                    </label>
                    <input
                      id={designationId}
                      type="text"
                      value={designation}
                      onChange={(e) => setDesignation(e.target.value)}
                      placeholder="e.g. Associate Professor"
                      className="mt-1.5 block w-full rounded-control border border-sand-strong bg-cream px-3.5 py-2.5 text-sm text-charcoal focus:border-charcoal"
                    />
                  </div>
                </div>
              </fieldset>
            ) : null}

            <div className="border-t border-sand-line pt-4">
              <Button type="submit" size="lg" disabled={submitting}>
                {submitting ? 'Provisioning Account...' : 'Create Account & Send Activation'}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
