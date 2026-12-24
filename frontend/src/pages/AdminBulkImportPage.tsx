import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ArrowLeft, Download, FileSpreadsheet, RefreshCw, Upload } from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button, buttonClasses } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { EmptyState } from '../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { Tabs, type TabItem } from '../components/ui/Tabs';
import { adminService } from '../services/adminService';
import type { BulkImportDetailResponse, BulkImportPreviewResponse } from '../types/api';

function rowTone(status: string) {
  if (status === 'CREATED') return 'success' as const;
  if (status === 'FAILED') return 'danger' as const;
  return 'neutral' as const;
}

export function AdminBulkImportPage() {
  const queryClient = useQueryClient();

  const [targetRole, setTargetRole] = useState<'STUDENT' | 'FACULTY'>('STUDENT');
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [preview, setPreview] = useState<BulkImportPreviewResponse | null>(null);
  const [activeDetail, setActiveDetail] = useState<BulkImportDetailResponse | null>(null);
  const [selectedImportId, setSelectedImportId] = useState<string>('');
  const [feedback, setFeedback] = useState<{ variant: 'success' | 'error'; message: string } | null>(
    null,
  );

  useEffect(() => {
    document.title = 'Bulk User Import | University Assessment Platform';
  }, []);

  const historyQuery = useQuery({
    queryKey: ['admin', 'bulk-imports'],
    queryFn: () => adminService.listBulkImports(25),
  });

  const detailQuery = useQuery({
    queryKey: ['admin', 'bulk-import-detail', selectedImportId],
    enabled: Boolean(selectedImportId),
    queryFn: () => adminService.getBulkImportDetail(selectedImportId),
  });

  const previewMutation = useMutation({
    mutationFn: () => {
      if (!selectedFile) throw new Error('Please choose an .xlsx file first.');
      return adminService.previewBulkImport(targetRole, selectedFile);
    },
    onSuccess: (data) => {
      setFeedback(null);
      setPreview(data);
    },
    onError: (err) => {
      setPreview(null);
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Unable to parse Excel file.',
      });
    },
  });

  const executeMutation = useMutation({
    mutationFn: () => {
      if (!preview) throw new Error('Preview the Excel file before importing.');
      return adminService.executeBulkImport({
        targetRole: preview.targetRole as 'STUDENT' | 'FACULTY',
        filename: preview.filename,
        rows: preview.rows.map((r) => ({
          rowNumber: r.rowNumber,
          fullName: r.fullName,
          email: r.email ?? '',
          identifier: r.identifier,
          department: r.department,
          programme: r.programme,
          semester: r.semester,
          sectionGroup: r.sectionGroup,
          academicYear: r.academicYear,
          designation: r.designation,
        })),
      });
    },
    onSuccess: async (detail) => {
      setActiveDetail(detail);
      setSelectedImportId(detail.job.id);
      setPreview(null);
      setSelectedFile(null);
      setFeedback({
        variant: detail.job.failedCount > 0 ? 'error' : 'success',
        message: `Import completed: ${detail.job.createdCount} created, ${detail.job.failedCount} failed. Activation emails queued for created accounts.`,
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'bulk-imports'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'users'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Bulk import execution failed.',
      });
    },
  });

  const retryMutation = useMutation({
    mutationFn: (importId: string) => adminService.retryBulkImport(importId),
    onSuccess: async (detail) => {
      setActiveDetail(detail);
      setFeedback({
        variant: detail.job.failedCount > 0 ? 'error' : 'success',
        message: `Retry completed: ${detail.job.createdCount} created, ${detail.job.failedCount} remaining failed.`,
      });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'bulk-imports'] });
      await queryClient.invalidateQueries({ queryKey: ['admin', 'bulk-import-detail', detail.job.id] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: err instanceof ApiClientError ? err.message : 'Retry failed.',
      });
    },
  });

  const displayedDetail = detailQuery.data ?? activeDetail;

  const duplicateCount = preview
    ? preview.rows.filter((r) =>
        r.errors.some((err) => /duplicate|already exists/i.test(err)),
      ).length
    : 0;

  const tabs: TabItem[] = [
    {
      id: 'upload',
      label: 'Upload & Preview',
      content: (
        <div className="space-y-6">
          <Card>
            <CardHeader>
              <CardTitle>1. Download Excel Template &amp; Upload (.xlsx)</CardTitle>
              <CardDescription>
                {targetRole === 'STUDENT'
                  ? 'Student required columns: Full Name*, Email*, Registration Number*, Department*, Programme*, Semester*. Optional: Section / Group, Academic Year.'
                  : 'Faculty required columns: Full Name*, Institutional Email*, Faculty Identifier*, Department*. Optional: Designation.'}{' '}
                Never include passwords in Excel files.
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              <div className="flex flex-wrap items-center gap-3">
                <label className="text-xs font-semibold text-charcoal">
                  Account Role
                  <select
                    aria-label="Target role"
                    value={targetRole}
                    onChange={(e) => {
                      setTargetRole(e.target.value as 'STUDENT' | 'FACULTY');
                      setPreview(null);
                    }}
                    className="ml-2 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-sm text-charcoal"
                  >
                    <option value="STUDENT">Student</option>
                    <option value="FACULTY">Faculty</option>
                  </select>
                </label>

                <a
                  href={adminService.getBulkTemplateUrl('STUDENT')}
                  download="student_import_template.xlsx"
                  className={buttonClasses({ variant: 'outline', size: 'sm' })}
                >
                  <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Student Template (.xlsx)</span>
                </a>

                <a
                  href={adminService.getBulkTemplateUrl('FACULTY')}
                  download="faculty_import_template.xlsx"
                  className={buttonClasses({ variant: 'outline', size: 'sm' })}
                >
                  <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>Faculty Template (.xlsx)</span>
                </a>
              </div>

              <div className="flex flex-wrap items-center gap-3 rounded-control border border-sand-line bg-sand-soft p-4">
                <input
                  aria-label="Excel workbook (.xlsx)"
                  type="file"
                  accept=".xlsx,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                  onChange={(e) => {
                    const f = e.target.files?.[0] ?? null;
                    setSelectedFile(f);
                    setPreview(null);
                    setFeedback(null);
                  }}
                  className="text-xs text-charcoal"
                />
                <Button
                  type="button"
                  variant="primary"
                  size="sm"
                  disabled={!selectedFile || previewMutation.isPending}
                  onClick={() => previewMutation.mutate()}
                >
                  <Upload className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>{previewMutation.isPending ? 'Parsing...' : 'Preview Excel Rows'}</span>
                </Button>
              </div>
            </CardContent>
          </Card>

          {preview ? (
            <Card>
              <CardHeader>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <div>
                    <CardTitle>2. Preview Parsed Rows — {preview.filename}</CardTitle>
                    <CardDescription>
                      {preview.totalRows} rows parsed · {preview.validCount} valid ·{' '}
                      {preview.invalidCount} invalid
                    </CardDescription>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <StatusPill label={`Total: ${preview.totalRows}`} tone="neutral" />
                    <StatusPill label={`${preview.validCount} Valid`} tone="success" />
                    {preview.invalidCount > 0 ? (
                      <StatusPill label={`${preview.invalidCount} Invalid`} tone="danger" />
                    ) : null}
                    {duplicateCount > 0 ? (
                      <StatusPill label={`${duplicateCount} Duplicate`} tone="mustard" />
                    ) : null}
                    <Button
                      type="button"
                      variant="primary"
                      disabled={preview.validCount === 0 || executeMutation.isPending}
                      onClick={() => executeMutation.mutate()}
                    >
                      {executeMutation.isPending ? 'Importing...' : 'Confirm & Import Users'}
                    </Button>
                  </div>
                </div>
              </CardHeader>
              <CardContent>
                <div className="overflow-x-auto">
                  <table className="w-full border-collapse text-left text-xs">
                    <thead>
                      <tr className="border-b border-sand-line font-mono text-[11px] uppercase text-charcoal-subtle">
                        <th className="py-2 pr-3">Row</th>
                        <th className="py-2 pr-3">Name</th>
                        <th className="py-2 pr-3">Email</th>
                        <th className="py-2 pr-3">Identifier</th>
                        <th className="py-2 pr-3">Department</th>
                        <th className="py-2">Validation</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-sand-line">
                      {preview.rows.map((r) => (
                        <tr key={r.rowNumber}>
                          <td className="py-2 pr-3 font-mono">{r.rowNumber}</td>
                          <td className="py-2 pr-3 font-medium text-charcoal">{r.fullName || '—'}</td>
                          <td className="py-2 pr-3 font-mono text-charcoal-muted">
                            {r.email || '—'}
                          </td>
                          <td className="py-2 pr-3 font-mono">{r.identifier || '—'}</td>
                          <td className="py-2 pr-3 text-charcoal-muted">{r.department || '—'}</td>
                          <td className="py-2">
                            {r.valid ? (
                              <StatusPill label="Valid" tone="success" />
                            ) : (
                              <span className="text-terracotta font-medium">
                                {r.errors.join(' ')}
                              </span>
                            )}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </CardContent>
            </Card>
          ) : null}
        </div>
      ),
    },
    {
      id: 'history',
      label: 'Import History',
      badge: historyQuery.data?.length ?? 0,
      content: (
        <div className="space-y-5">
          {historyQuery.isLoading ? (
            <LoadingState label="Loading bulk import history..." rows={3} />
          ) : historyQuery.isError ? (
            <ErrorState message="Unable to load bulk import history." />
          ) : (historyQuery.data?.length ?? 0) === 0 ? (
            <EmptyState
              icon={<FileSpreadsheet className="h-5 w-5" aria-hidden="true" />}
              title="No bulk imports recorded yet"
              description="Upload an .xlsx student or faculty roster in the Upload & Preview tab."
            />
          ) : (
            <div className="space-y-2.5">
              {historyQuery.data!.map((job) => (
                <div
                  key={job.id}
                  className="flex flex-wrap items-center justify-between gap-3 rounded-control border border-sand-line bg-cream p-3.5 text-xs"
                >
                  <div className="space-y-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-semibold text-charcoal">{job.originalFilename}</span>
                      <StatusPill label={job.targetRole} tone="lavender" />
                      <StatusPill
                        label={job.status}
                        tone={
                          job.status === 'COMPLETED'
                            ? 'success'
                            : job.status === 'FAILED'
                              ? 'danger'
                              : 'mustard'
                        }
                      />
                    </div>
                    <p className="text-charcoal-muted">
                      Created: {job.createdCount} · Failed: {job.failedCount} · Total: {job.totalRows} ·{' '}
                      {new Date(job.createdAt).toLocaleString()}
                    </p>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    {job.failedCount > 0 ? (
                      <>
                        <a
                          href={adminService.getBulkErrorReportUrl(job.id)}
                          download
                          className={buttonClasses({ variant: 'outline', size: 'sm' })}
                        >
                          <Download className="h-3.5 w-3.5" aria-hidden="true" />
                          <span>Error Report</span>
                        </a>
                        <Button
                          size="sm"
                          variant="primary"
                          disabled={retryMutation.isPending}
                          onClick={() => retryMutation.mutate(job.id)}
                        >
                          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                          <span>Retry Failed</span>
                        </Button>
                      </>
                    ) : null}
                    <Button
                      size="sm"
                      variant={selectedImportId === job.id ? 'primary' : 'outline'}
                      onClick={() => setSelectedImportId(job.id)}
                    >
                      Inspect Rows
                    </Button>
                  </div>
                </div>
              ))}
            </div>
          )}

          {displayedDetail ? (
            <Card>
              <CardHeader>
                <CardTitle className="text-base">
                  Import Details — {displayedDetail.job.originalFilename}
                </CardTitle>
              </CardHeader>
              <CardContent>
                <div className="overflow-x-auto">
                  <table className="w-full border-collapse text-left text-xs">
                    <thead>
                      <tr className="border-b border-sand-line font-mono text-[11px] uppercase text-charcoal-subtle">
                        <th className="py-2 pr-3">Row</th>
                        <th className="py-2 pr-3">Name</th>
                        <th className="py-2 pr-3">Email</th>
                        <th className="py-2 pr-3">Status</th>
                        <th className="py-2">Notes</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-sand-line">
                      {displayedDetail.rows.map((row) => (
                        <tr key={row.id}>
                          <td className="py-2 pr-3 font-mono">{row.rowNumber}</td>
                          <td className="py-2 pr-3 font-medium">{row.fullName || '—'}</td>
                          <td className="py-2 pr-3 font-mono text-charcoal-muted">
                            {row.email || '—'}
                          </td>
                          <td className="py-2 pr-3">
                            <StatusPill label={row.rowStatus} tone={rowTone(row.rowStatus)} />
                          </td>
                          <td className="py-2 text-terracotta">{row.errorMessage || '—'}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </CardContent>
            </Card>
          ) : null}
        </div>
      ),
    },
  ];

  return (
    <div className="space-y-6">
      <PageHeader
        eyebrow="User Provisioning"
        title="Bulk Excel User Import"
        description="Import student and faculty cohorts from .xlsx spreadsheets with row-level validation, activation emails, and safe retry."
        actions={
          <Link to="/admin/users" className={buttonClasses({ variant: 'outline', size: 'sm' })}>
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to Users</span>
          </Link>
        }
      />

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      <Tabs items={tabs} ariaLabel="Bulk import workspace" defaultValue="upload" />
    </div>
  );
}
