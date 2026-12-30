import { useEffect, useId, useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowRight, BookPlus, ShieldCheck, Sparkles } from 'lucide-react';
import { Link } from 'react-router-dom';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { ConfirmDialog } from '../components/ConfirmDialog';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { DataTable, type DataTableColumn } from '../components/ui/DataTable';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { adminService } from '../services/adminService';
import { courseStudioService } from '../services/courseStudioService';
import type { CourseSummaryResponse, CourseVersionResponse, EditPermissionResponse } from '../types/api';

function courseStatusTone(status: string) {
  if (status === 'ACTIVE') return 'success' as const;
  if (status === 'ARCHIVED') return 'neutral' as const;
  return 'mustard' as const;
}

function versionTone(status: string) {
  if (status === 'PUBLISHED') return 'success' as const;
  if (status === 'ARCHIVED') return 'neutral' as const;
  return 'mustard' as const;
}

export function AdminCourseStudioPage() {
  const queryClient = useQueryClient();
  const codeId = useId();
  const titleId = useId();
  const descId = useId();

  const [statusFilter, setStatusFilter] = useState('');
  const [searchFilter, setSearchFilter] = useState('');
  const [selectedCourseId, setSelectedCourseId] = useState<string>('');
  const [newlyCreatedCourse, setNewlyCreatedCourse] = useState<CourseSummaryResponse | null>(null);
  const [feedback, setFeedback] = useState<{ variant: 'error' | 'success'; message: string } | null>(null);

  // Step 1: Create Master Course
  const [newCode, setNewCode] = useState('');
  const [newTitle, setNewTitle] = useState('');
  const [newDesc, setNewDesc] = useState('');
  const [courseToArchive, setCourseToArchive] = useState<CourseSummaryResponse | null>(null);

  // Faculty edit permission grant form (preserved governance capability)
  const [facultyUserId, setFacultyUserId] = useState('');
  const [permCourseVersionId, setPermCourseVersionId] = useState('');
  const [permExpiresAt, setPermExpiresAt] = useState('');
  const [permNotes, setPermNotes] = useState('');
  const [permToRevoke, setPermToRevoke] = useState<EditPermissionResponse | null>(null);

  useEffect(() => {
    document.title = 'Course Studio | University Assessment Platform';
  }, []);

  useEffect(() => {
    setPermCourseVersionId('');
  }, [selectedCourseId]);

  const coursesQuery = useQuery({
    queryKey: ['admin', 'courses', statusFilter, searchFilter],
    queryFn: () => courseStudioService.listCourses(statusFilter, searchFilter),
  });

  const facultyUsersQuery = useQuery({
    queryKey: ['admin', 'users', 'FACULTY'],
    queryFn: () => adminService.listUsers({ role: 'FACULTY', status: 'ACTIVE', size: 100 }),
  });

  const courses = coursesQuery.data ?? [];
  const selectedCourse = useMemo(
    () => courses.find((c) => c.id === selectedCourseId) ?? courses[0] ?? null,
    [courses, selectedCourseId],
  );

  const versionsQuery = useQuery({
    queryKey: ['studio', 'ADMIN', 'versions', selectedCourse?.id],
    enabled: Boolean(selectedCourse),
    queryFn: () => courseStudioService.listVersions(selectedCourse!.id),
  });

  const permissionsQuery = useQuery({
    queryKey: ['admin', 'edit-permissions', selectedCourse?.id],
    enabled: Boolean(selectedCourse),
    queryFn: () => courseStudioService.listEditPermissions(selectedCourse!.id),
  });

  const draftVersions = (versionsQuery.data ?? []).filter((v) => v.status === 'DRAFT');

  const createCourseMutation = useMutation({
    mutationFn: () =>
      courseStudioService.createCourse({
        code: newCode,
        title: newTitle,
        description: newDesc || undefined,
        creationSource: 'AI_GENERATED',
      }),
    onSuccess: async (created) => {
      setNewCode('');
      setNewTitle('');
      setNewDesc('');
      setSelectedCourseId(created.id);
      setNewlyCreatedCourse(created);
      setFeedback({
        variant: 'success',
        message: `Created Master Course ${created.code} (${created.title}). Launch AI Course Generation next.`,
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'courses'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to create master course.',
      });
    },
  });

  const archiveCourseMutation = useMutation({
    mutationFn: (courseId: string) => courseStudioService.archiveCourse(courseId),
    onSuccess: async (archived) => {
      setCourseToArchive(null);
      setFeedback({ variant: 'success', message: `Archived course ${archived.code}.` });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'courses'] });
    },
    onError: (err) => {
      setCourseToArchive(null);
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to archive course.',
      });
    },
  });

  const archiveVersionMutation = useMutation({
    mutationFn: (versionId: string) => courseStudioService.archiveVersion(versionId),
    onSuccess: async (archived) => {
      setFeedback({ variant: 'success', message: `Archived course version v${archived.versionNumber}.` });
      await queryClient.invalidateQueries({ queryKey: ['studio', 'ADMIN', 'versions', selectedCourse?.id] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'courses'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to archive course version.',
      });
    },
  });

  const grantPermissionMutation = useMutation({
    mutationFn: () =>
      courseStudioService.grantEditPermission(selectedCourse!.id, {
        facultyUserId,
        courseVersionId: permCourseVersionId || null,
        expiresAt: permExpiresAt ? new Date(permExpiresAt).toISOString() : null,
        notes: permNotes || undefined,
      }),
    onSuccess: async () => {
      setPermCourseVersionId('');
      setPermNotes('');
      setPermExpiresAt('');
      setFeedback({ variant: 'success', message: 'Granted Faculty DRAFT edit permission.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'edit-permissions', selectedCourse?.id],
      });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to grant edit permission.',
      });
    },
  });

  const revokePermissionMutation = useMutation({
    mutationFn: (perm: EditPermissionResponse) =>
      courseStudioService.revokeEditPermission(selectedCourse!.id, perm.id),
    onSuccess: async () => {
      setPermToRevoke(null);
      setFeedback({ variant: 'success', message: 'Revoked Faculty edit permission.' });
      await queryClient.invalidateQueries({
        queryKey: ['admin', 'edit-permissions', selectedCourse?.id],
      });
    },
    onError: (err) => {
      setPermToRevoke(null);
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to revoke edit permission.',
      });
    },
  });

  const courseColumns: Array<DataTableColumn<CourseSummaryResponse>> = [
    {
      id: 'code',
      header: 'Code / Title',
      cell: (c) => (
        <button
          type="button"
          onClick={() => setSelectedCourseId(c.id)}
          className="text-left hover:underline"
        >
          <p className="font-mono text-xs font-bold text-lavender-deep">{c.code}</p>
          <p className="font-semibold text-charcoal">{c.title}</p>
        </button>
      ),
    },
    {
      id: 'status',
      header: 'Status',
      cell: (c) => <StatusPill label={c.status} tone={courseStatusTone(c.status)} withDot />,
    },
    {
      id: 'versions',
      header: 'Latest Version',
      cell: (c) => (
        <span className="font-mono text-xs text-charcoal-muted">
          {c.latestVersionNumber ? `v${c.latestVersionNumber} (${c.latestVersionStatus})` : 'No versions yet'}
        </span>
      ),
    },
    {
      id: 'actions',
      header: 'Actions',
      cell: (c) => (
        <div className="flex flex-wrap gap-2">
          {c.status === 'ACTIVE' ? (
            <Link
              to={`/admin/courses/${c.id}/generate`}
              className="inline-flex items-center gap-1 rounded-control bg-charcoal px-2.5 py-1 text-xs font-semibold text-cream hover:bg-charcoal/90"
            >
              <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
              Generate with AI
            </Link>
          ) : null}
          <Button size="sm" variant="outline" onClick={() => setSelectedCourseId(c.id)}>
            Versions
          </Button>
          {c.status !== 'ARCHIVED' ? (
            <Button size="sm" variant="ghost" onClick={() => setCourseToArchive(c)}>
              Archive
            </Button>
          ) : null}
        </div>
      ),
    },
  ];

  const versionColumns: Array<DataTableColumn<CourseVersionResponse>> = [
    {
      id: 'version',
      header: 'Version',
      cell: (v) => (
        <div>
          <p className="font-mono text-xs font-bold text-charcoal">v{v.versionNumber}</p>
          <p className="text-xs font-semibold text-charcoal">{v.title}</p>
        </div>
      ),
    },
    {
      id: 'source',
      header: 'Origin',
      cell: (v) => <StatusPill label={v.creationSource} tone="lavender" />,
    },
    {
      id: 'status',
      header: 'Lifecycle Status',
      cell: (v) => <StatusPill label={v.status} tone={versionTone(v.status)} withDot />,
    },
    {
      id: 'review',
      header: 'Review State',
      cell: (v) => (
        <StatusPill
          label={v.reviewStatus}
          tone={v.reviewStatus === 'APPROVED' ? 'success' : 'mustard'}
        />
      ),
    },
    {
      id: 'actions',
      header: 'Workspace',
      cell: (v) => (
        <div className="flex flex-wrap gap-2">
          <Link
            to={`/admin/courses/${v.courseId}/versions/${v.id}/review`}
            className="inline-flex items-center gap-1 rounded-control border border-charcoal bg-mustard-tint px-3 py-1 text-xs font-semibold text-charcoal hover:bg-mustard"
          >
            Open Course Review Studio
            <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
          </Link>
          {v.status === 'PUBLISHED' ? (
            <Button
              size="sm"
              variant="ghost"
              disabled={archiveVersionMutation.isPending}
              onClick={() => archiveVersionMutation.mutate(v.id)}
            >
              Archive
            </Button>
          ) : null}
        </div>
      ),
    },
  ];

  const studioTabs: TabItem[] = selectedCourse
    ? [
        {
          id: 'versions',
          label: 'AI Course Versions & Review',
          badge: versionsQuery.data?.length ?? 0,
          content: (
            <div className="space-y-4">
              {selectedCourse.status === 'ACTIVE' ? (
                <div className="flex flex-wrap items-center justify-between gap-4 rounded-card border border-sand-strong bg-mustard-tint/50 p-4">
                  <div>
                    <h3 className="font-display text-base font-bold text-charcoal">
                      Generate Complete Curriculum with AI
                    </h3>
                    <p className="mt-0.5 text-xs text-charcoal-muted">
                      Upload your university syllabus and optional lecture slides/PDFs. AI creates chapters,
                      lessons, learning materials, 4-option MCQs, and checked Java 21 coding labs.
                    </p>
                  </div>
                  <Link
                    to={`/admin/courses/${selectedCourse.id}/generate`}
                    className="inline-flex items-center gap-2 rounded-control bg-charcoal px-4 py-2 text-sm font-semibold text-cream shadow-editorial-sm hover:bg-charcoal/90"
                  >
                    <Sparkles className="h-4 w-4 text-mustard" aria-hidden="true" />
                    Generate Course with AI
                  </Link>
                </div>
              ) : null}

              {versionsQuery.isLoading ? (
                <LoadingState label="Loading course versions..." />
              ) : (
                <DataTable
                  caption="Course Versions"
                  columns={versionColumns}
                  data={versionsQuery.data ?? []}
                  getRowKey={(v) => v.id}
                  emptyTitle="No course versions generated yet"
                  emptyDescription='Click "Generate Course with AI" above to create your first draft version.'
                />
              )}
            </div>
          ),
        },
        {
          id: 'permissions',
          label: 'Faculty Edit Permissions',
          badge: permissionsQuery.data?.filter((p) => p.status === 'ACTIVE').length ?? 0,
          content: (
            <div className="space-y-6">
              <Card>
                <CardHeader>
                  <CardTitle>Grant Scoped DRAFT Edit Permission</CardTitle>
                  <CardDescription>
                    Authorized Faculty can review and stage edits on DRAFT versions only while ACTIVE,
                    unrevoked, and unexpired. Publishing remains Admin-only.
                  </CardDescription>
                </CardHeader>
                <CardContent>
                  <form
                    onSubmit={(e) => {
                      e.preventDefault();
                      grantPermissionMutation.mutate();
                    }}
                    className="grid gap-3 md:grid-cols-5"
                  >
                    <div>
                      <label htmlFor="perm-faculty" className="block text-xs font-semibold text-charcoal">
                        Faculty Member
                      </label>
                      <select
                        id="perm-faculty"
                        required
                        value={facultyUserId}
                        onChange={(e) => setFacultyUserId(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="">Select faculty user...</option>
                        {(facultyUsersQuery.data?.items ?? []).map((u) => (
                          <option key={u.id} value={u.id}>
                            {u.name} ({u.email})
                          </option>
                        ))}
                      </select>
                    </div>
                    <div>
                      <label htmlFor="perm-version" className="block text-xs font-semibold text-charcoal">
                        Target Version Scope (Optional)
                      </label>
                      <select
                        id="perm-version"
                        value={permCourseVersionId}
                        onChange={(e) => setPermCourseVersionId(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      >
                        <option value="">All course versions</option>
                        {draftVersions.map((v) => (
                          <option key={v.id} value={v.id}>
                            v{v.versionNumber} — {v.title}
                          </option>
                        ))}
                      </select>
                    </div>
                    <div>
                      <label htmlFor="perm-expiry" className="block text-xs font-semibold text-charcoal">
                        Expires At (Optional)
                      </label>
                      <input
                        id="perm-expiry"
                        type="datetime-local"
                        value={permExpiresAt}
                        onChange={(e) => setPermExpiresAt(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                    <div>
                      <label htmlFor="perm-notes" className="block text-xs font-semibold text-charcoal">
                        Scope Notes
                      </label>
                      <input
                        id="perm-notes"
                        placeholder="e.g. Fall term lab updates"
                        value={permNotes}
                        onChange={(e) => setPermNotes(e.target.value)}
                        className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-2.5 py-1.5 text-sm"
                      />
                    </div>
                    <div className="flex items-end">
                      <Button type="submit" disabled={!facultyUserId || grantPermissionMutation.isPending}>
                        <ShieldCheck className="h-4 w-4" aria-hidden="true" />
                        Grant Edit Access
                      </Button>
                    </div>
                  </form>
                </CardContent>
              </Card>

              <Card>
                <CardHeader>
                  <CardTitle>Permission History ({selectedCourse.code})</CardTitle>
                </CardHeader>
                <CardContent>
                  <DataTable
                    caption="Faculty Edit Permissions"
                    columns={[
                      {
                        id: 'faculty',
                        header: 'Faculty Identifier',
                        cell: (p) => (
                          <span className="font-mono text-xs">
                            {p.facultyIdentifier
                              ? p.facultyName
                                ? `${p.facultyIdentifier} (${p.facultyName})`
                                : p.facultyIdentifier
                              : (p.facultyName ?? '—')}
                          </span>
                        ),
                      },
                      {
                        id: 'scope',
                        header: 'Version Scope',
                        cell: (p) => {
                          if (!p.courseVersionId) {
                            return <StatusPill label="All Versions" tone="charcoal" />;
                          }
                          const scopedVer = (versionsQuery.data ?? []).find((v) => v.id === p.courseVersionId);
                          return (
                            <StatusPill
                              label={scopedVer ? `v${scopedVer.versionNumber} Only` : p.courseVersionId.slice(0, 8)}
                              tone="lavender"
                            />
                          );
                        },
                      },
                      {
                        id: 'status',
                        header: 'Status',
                        cell: (p) => (
                          <StatusPill
                            label={p.status}
                            tone={p.status === 'ACTIVE' ? 'success' : 'neutral'}
                          />
                        ),
                      },
                      {
                        id: 'expires',
                        header: 'Expires At',
                        cell: (p) => (
                          <span className="font-mono text-xs text-charcoal-muted">
                            {p.expiresAt ? new Date(p.expiresAt).toLocaleString() : 'No expiry'}
                          </span>
                        ),
                      },
                      {
                        id: 'notes',
                        header: 'Notes',
                        cell: (p) => <span className="text-xs text-charcoal">{p.notes || '—'}</span>,
                      },
                      {
                        id: 'action',
                        header: 'Action',
                        cell: (p) =>
                          p.status === 'ACTIVE' ? (
                            <Button size="sm" variant="outline" onClick={() => setPermToRevoke(p)}>
                              Revoke
                            </Button>
                          ) : null,
                      },
                    ]}
                    data={permissionsQuery.data ?? []}
                    getRowKey={(p) => p.id}
                    emptyTitle="No faculty permissions recorded"
                    emptyDescription="Grant scoped DRAFT edit access above when needed."
                  />
                </CardContent>
              </Card>
            </div>
          ),
        },
      ]
    : [];

  return (
    <div className="space-y-6">
      <PageHeader
        title="AI-First Course Studio"
        description="Create Master Courses, upload your university syllabus and lecture materials, and review AI-generated courses before publishing."
      />

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      {newlyCreatedCourse ? (
        <Card className="border-charcoal bg-mustard-tint/60">
          <CardContent className="flex flex-wrap items-center justify-between gap-4 py-4">
            <div>
              <p className="font-mono text-xs font-bold uppercase text-lavender-deep">
                Next Step · Ready for AI Generation
              </p>
              <p className="font-display text-lg font-bold text-charcoal">
                {newlyCreatedCourse.code} — {newlyCreatedCourse.title}
              </p>
              <p className="text-xs text-charcoal-muted">
                Upload your university syllabus and lecture decks to generate chapters, lessons, MCQs, and Java 21
                coding labs automatically.
              </p>
            </div>
            <Link
              to={`/admin/courses/${newlyCreatedCourse.id}/generate`}
              className="inline-flex items-center gap-2 rounded-control bg-charcoal px-4 py-2.5 text-sm font-semibold text-cream shadow-editorial-sm hover:bg-charcoal/90"
            >
              <Sparkles className="h-4 w-4 text-mustard" aria-hidden="true" />
              Generate Course with AI
            </Link>
          </CardContent>
        </Card>
      ) : null}

      <div className="grid gap-6 lg:grid-cols-12">
        <Card className="lg:col-span-5">
          <CardHeader>
            <CardTitle>Create Master Course</CardTitle>
            <CardDescription>
              Step 1: Register the course identity. After creating, launch the AI Course Generation Wizard.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                createCourseMutation.mutate();
              }}
              className="space-y-3"
            >
              <div>
                <label htmlFor={codeId} className="block text-xs font-semibold text-charcoal">
                  Course Code
                </label>
                <input
                  id={codeId}
                  required
                  placeholder="CS-301"
                  value={newCode}
                  onChange={(e) => setNewCode(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 font-mono text-sm uppercase"
                />
              </div>
              <div>
                <label htmlFor={titleId} className="block text-xs font-semibold text-charcoal">
                  Course Title
                </label>
                <input
                  id={titleId}
                  required
                  placeholder="Object Oriented Programming"
                  value={newTitle}
                  onChange={(e) => setNewTitle(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                />
              </div>
              <div>
                <label htmlFor={descId} className="block text-xs font-semibold text-charcoal">
                  Course Description
                </label>
                <textarea
                  id={descId}
                  rows={3}
                  placeholder="Brief academic overview of this university course..."
                  value={newDesc}
                  onChange={(e) => setNewDesc(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                />
              </div>
              <Button type="submit" disabled={createCourseMutation.isPending}>
                <BookPlus className="h-4 w-4" aria-hidden="true" />
                Create Master Course
              </Button>
            </form>
          </CardContent>
        </Card>

        <Card className="lg:col-span-7">
          <CardHeader>
            <CardTitle>Master Course Directory</CardTitle>
            <div className="mt-2 flex flex-wrap gap-2">
              <div className="flex-1">
                <label htmlFor="course-search" className="sr-only">
                  Search master courses
                </label>
                <input
                  id="course-search"
                  aria-label="Search master courses"
                  placeholder="Search code or title..."
                  value={searchFilter}
                  onChange={(e) => setSearchFilter(e.target.value)}
                  className="w-full rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                />
              </div>
              <div>
                <label htmlFor="course-status-filter" className="sr-only">
                  Filter courses by status
                </label>
                <select
                  id="course-status-filter"
                  aria-label="Filter courses by status"
                  value={statusFilter}
                  onChange={(e) => setStatusFilter(e.target.value)}
                  className="rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm"
                >
                  <option value="">All statuses</option>
                  <option value="ACTIVE">ACTIVE</option>
                  <option value="ARCHIVED">ARCHIVED</option>
                </select>
              </div>
            </div>
          </CardHeader>
          <CardContent>
            {coursesQuery.isLoading ? (
              <LoadingState label="Loading master courses..." />
            ) : coursesQuery.isError ? (
              <ErrorState
                message="Unable to load master courses."
                action={
                  <Button size="sm" variant="outline" onClick={() => void coursesQuery.refetch()}>
                    Retry
                  </Button>
                }
              />
            ) : (
              <DataTable
                caption="Master Courses"
                columns={courseColumns}
                data={courses}
                getRowKey={(c) => c.id}
                emptyTitle="No master courses yet"
                emptyDescription="Create your first Master Course on the left, then generate curriculum with AI."
              />
            )}
          </CardContent>
        </Card>
      </div>

      {selectedCourse ? (
        <div className="rounded-panel border border-sand-line bg-cream p-5">
          <div className="mb-4 flex flex-wrap items-center justify-between gap-2">
            <div>
              <p className="font-mono text-xs font-bold uppercase text-lavender-deep">
                Selected Master Course · {selectedCourse.code}
              </p>
              <h2 className="font-display text-2xl font-bold text-charcoal">{selectedCourse.title}</h2>
            </div>
            <StatusPill label={selectedCourse.status} tone={courseStatusTone(selectedCourse.status)} />
          </div>
          <Tabs items={studioTabs} ariaLabel="Course studio sections" defaultValue="versions" />
        </div>
      ) : (
        <EmptyState
          icon={<Sparkles className="h-5 w-5" aria-hidden="true" />}
          title="Select or Create a Master Course"
          description="Create a new Master Course above to launch the AI Course Generation Wizard."
        />
      )}

      <ConfirmDialog
        open={Boolean(courseToArchive)}
        title="Archive Master Course?"
        description={
          courseToArchive
            ? `Archive ${courseToArchive.code} (${courseToArchive.title})? Existing offerings retain history, but the master course cannot be used for new offerings.`
            : ''
        }
        confirmLabel="Archive Course"
        destructive
        isSubmitting={archiveCourseMutation.isPending}
        onCancel={() => setCourseToArchive(null)}
        onConfirm={() => {
          if (courseToArchive) archiveCourseMutation.mutate(courseToArchive.id);
        }}
      />

      <ConfirmDialog
        open={Boolean(permToRevoke)}
        title="Revoke Faculty Edit Permission?"
        description={
          permToRevoke
            ? `Immediately revoke DRAFT edit permission for faculty ${permToRevoke.facultyIdentifier ?? permToRevoke.facultyName ?? 'account'}?`
            : ''
        }
        confirmLabel="Revoke Access"
        destructive
        isSubmitting={revokePermissionMutation.isPending}
        onCancel={() => setPermToRevoke(null)}
        onConfirm={() => {
          if (permToRevoke) revokePermissionMutation.mutate(permToRevoke);
        }}
      />
    </div>
  );
}
