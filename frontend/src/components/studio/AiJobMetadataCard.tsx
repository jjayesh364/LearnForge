import { FileCode2, FileText, Fingerprint, Presentation, Sparkles } from 'lucide-react';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../ui/Card';
import { StatusPill } from '../ui/StatusPill';
import type { AiProposalResponse } from '../../types/api';
import {
  countProposalProgress,
  extractProvenanceReferences,
  formatSourceTypeLabel,
  getGenerationStatusTone,
  truncateSha256,
} from './aiReviewHelpers';

export interface AiJobMetadataCardProps {
  courseLabel?: string;
  versionLabel?: string;
  sourceType: string;
  sanitizedFilename: string | null | undefined;
  sourceTitle: string | null | undefined;
  sourceFileSha256: string | null | undefined;
  providerName: string;
  status: string;
  createdAt: string;
  proposals: AiProposalResponse[];
}

function renderSourceIcon(sourceType: string) {
  if (sourceType === 'PDF_UPLOAD') {
    return <FileText className="h-4 w-4 text-lavender-deep" aria-hidden="true" />;
  }
  if (sourceType === 'PPTX_UPLOAD' || sourceType === 'PPT_UPLOAD') {
    return <Presentation className="h-4 w-4 text-charcoal" aria-hidden="true" />;
  }
  return <Sparkles className="h-4 w-4 text-lavender-deep" aria-hidden="true" />;
}

export function AiJobMetadataCard({
  courseLabel,
  versionLabel,
  sourceType,
  sanitizedFilename,
  sourceTitle,
  sourceFileSha256,
  providerName,
  status,
  createdAt,
  proposals,
}: AiJobMetadataCardProps) {
  const shortHash = truncateSha256(sourceFileSha256);
  const refs = extractProvenanceReferences(proposals.map((p) => p.sourceTrace));
  const pageRefs = refs.filter((r) => r.kind === 'PAGE');
  const slideRefs = refs.filter((r) => r.kind === 'SLIDE');
  const otherRefs = refs.filter((r) => r.kind === 'REF');
  const stats = countProposalProgress(proposals);

  return (
    <Card aria-label="AI job source metadata and provenance">
      <CardHeader className="bg-sand">
        <div className="min-w-0 space-y-1">
          {(courseLabel || versionLabel) ? (
            <p className="font-mono text-[11px] font-bold uppercase tracking-wide text-lavender-deep">
              {[courseLabel, versionLabel].filter(Boolean).join(' · ')}
            </p>
          ) : null}
          <CardTitle className="flex items-center gap-2 text-base sm:text-lg">
            {renderSourceIcon(sourceType)}
            <span className="truncate">{sourceTitle || sanitizedFilename || formatSourceTypeLabel(sourceType)}</span>
          </CardTitle>
          <CardDescription>
            Created {new Date(createdAt).toLocaleString()} · Staging proposals require Admin confirmation before publishing.
          </CardDescription>
        </div>

        <div className="flex flex-wrap items-center gap-2">
          <StatusPill label={sourceType} tone="charcoal" />
          <StatusPill label={status} tone={getGenerationStatusTone(status)} withDot />
        </div>
      </CardHeader>

      <CardContent className="space-y-4">
        <dl className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
          <div className="rounded-control border border-sand-line bg-cream p-3">
            <dt className="font-mono text-[11px] uppercase text-charcoal-muted">Source Format</dt>
            <dd className="mt-1 text-xs font-semibold text-charcoal">
              {formatSourceTypeLabel(sourceType)}
            </dd>
          </div>

          <div className="rounded-control border border-sand-line bg-cream p-3">
            <dt className="font-mono text-[11px] uppercase text-charcoal-muted">Sanitized Filename</dt>
            <dd className="mt-1 truncate font-mono text-xs font-semibold text-charcoal" title={sanitizedFilename ?? undefined}>
              {sanitizedFilename || 'None (text submission)'}
            </dd>
          </div>

          <div className="rounded-control border border-sand-line bg-cream p-3">
            <dt className="flex items-center gap-1 font-mono text-[11px] uppercase text-charcoal-muted">
              <Fingerprint className="h-3 w-3" aria-hidden="true" />
              SHA-256 Digest
            </dt>
            <dd
              className="mt-1 truncate font-mono text-xs font-semibold text-charcoal"
              title={sourceFileSha256 ?? undefined}
            >
              {shortHash ?? 'Not recorded'}
            </dd>
          </div>

          <div className="rounded-control border border-sand-line bg-cream p-3">
            <dt className="flex items-center gap-1 font-mono text-[11px] uppercase text-charcoal-muted">
              <FileCode2 className="h-3 w-3" aria-hidden="true" />
              AI Provider &amp; Tally
            </dt>
            <dd className="mt-1 font-mono text-xs font-semibold text-charcoal">
              {providerName} · {stats.total} total ({stats.facultyPending} pending / {stats.facultyCompleted} reviewed)
            </dd>
          </div>
        </dl>

        <div className="rounded-control border border-sand-line bg-cream p-3">
          <p className="font-mono text-[11px] font-bold uppercase tracking-wide text-charcoal-muted">
            Source Provenance References
          </p>
          {refs.length === 0 ? (
            <p className="mt-1.5 text-xs text-charcoal-muted">
              No explicit PDF page or PowerPoint slide references recorded for this job.
            </p>
          ) : (
            <div className="mt-2 flex flex-wrap gap-2">
              {pageRefs.map((ref) => (
                <StatusPill key={`page-${ref.label}`} label={ref.label} tone="lavender" />
              ))}
              {slideRefs.map((ref) => (
                <StatusPill key={`slide-${ref.label}`} label={ref.label} tone="mustard" />
              ))}
              {otherRefs.map((ref) => (
                <StatusPill key={`ref-${ref.label}`} label={ref.label} tone="neutral" />
              ))}
            </div>
          )}
        </div>
      </CardContent>
    </Card>
  );
}
