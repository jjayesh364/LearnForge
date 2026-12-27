import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CheckCircle2, Code2, FileText, Plus, ShieldCheck } from 'lucide-react';
import { ApiClientError } from '../../api/client';
import { AlertBanner } from '../../components/AlertBanner';
import { FacultySearchBar, FacultySectionHeader } from '../../components/faculty';
import { Button, buttonClasses } from '../../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/ui/Card';
import { DataTable } from '../../components/ui/DataTable';
import { EmptyState } from '../../components/ui/EmptyState';
import { ErrorState, LoadingState } from '../../components/ui/LoadingState';
import { StatusPill } from '../../components/ui/StatusPill';
import { cn } from '../../lib/cn';
import { facultyControlPlaneService } from '../../services/facultyControlPlaneService';
type AssessmentType = 'QUIZ' | 'CODING';

function getErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiClientError) return error.message;
  return error instanceof Error ? error.message : fallback;
}

export function FacultyAssessmentsPage() {
  const queryClient = useQueryClient();
  const [selectedOfferingId, setSelectedOfferingId] = useState('');
  const [typeFilter, setTypeFilter] = useState<'ALL' | AssessmentType>('ALL');
  const [search, setSearch] = useState('');

  // Draft assessment creation form (only enabled when faculty holds active DRAFT edit permission)
  const [draftVersionId, setDraftVersionId] = useState('');
  const [draftChapterId, setDraftChapterId] = useState('');
  const [assessmentType, setAssessmentType] = useState<AssessmentType>('QUIZ');
  const [title, setTitle] = useState('');
  const [passingScorePercent, setPassingScorePercent] = useState(70);
  const [isRequired, setIsRequired] = useState(true);
  const [instructions, setInstructions] = useState('');
  const [feedback, setFeedback] = useState<{ variant: 'success' | 'error'; message: string } | null>(
    null,
  );

  useEffect(() => {
    document.title = 'Assessments | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['faculty', 'offerings'],
    queryFn: () => facultyControlPlaneService.listOfferings(),
  });

  const editPermsQuery = useQuery({
    queryKey: ['faculty', 'edit-permissions'],
    queryFn: () => facultyControlPlaneService.listMyEditPermissions(),
  });

  const offerings = offeringsQuery.data ?? [];
  const selectedOffering = useMemo(
    () => offerings.find((o) => o.id === selectedOfferingId) ?? offerings[0] ?? null,
    [offerings, selectedOfferingId],
  );

  const previewQuery = useQuery({
    queryKey: ['faculty', 'version-preview', selectedOffering?.currentCourseVersionId],
    enabled: Boolean(selectedOffering?.currentCourseVersionId),
    queryFn: () => facultyControlPlaneService.previewVersion(selectedOffering!.currentCourseVersionId),
  });

  const activePerms = useMemo(
    () => (editPermsQuery.data ?? []).filter((p) => p.status === 'ACTIVE'),
    [editPermsQuery.data],
  );

  const firstPermCourseId = activePerms[0]?.courseId ?? '';
  const permVersionsQuery = useQuery({
    queryKey: ['faculty', 'perm-course-versions', firstPermCourseId],
    enabled: Boolean(firstPermCourseId),
    queryFn: () => facultyControlPlaneService.listVisibleVersions(firstPermCourseId),
  });

  const draftVersions = useMemo(
    () => (permVersionsQuery.data ?? []).filter((v) => v.status === 'DRAFT'),
    [permVersionsQuery.data],
  );

  const activeDraftVersion = useMemo(
    () => draftVersions.find((v) => v.id === draftVersionId) ?? draftVersions[0] ?? null,
    [draftVersions, draftVersionId],
  );

  const draftPreviewQuery = useQuery({
    queryKey: ['faculty', 'draft-preview', activeDraftVersion?.id],
    enabled: Boolean(activeDraftVersion?.id),
    queryFn: () => facultyControlPlaneService.previewVersion(activeDraftVersion!.id),
  });

  const createAssessmentMutation = useMutation({
    mutationFn: async () => {
      if (!draftChapterId) throw new Error('Select a draft chapter.');
      if (!title.trim()) throw new Error('Enter an assessment title.');
      return facultyControlPlaneService.createDraftAssessment(draftChapterId, {
        assessmentType,
        title: title.trim(),
        instructionsMarkdown: instructions.trim() || undefined,
        passingScorePercent,
        isRequired,
      });
    },
    onSuccess: async (created) => {
      setFeedback({
        variant: 'success',
        message: `Created ${created.assessmentType} assessment "${created.title}" in DRAFT.`,
      });
      setTitle('');
      setInstructions('');
      await queryClient.invalidateQueries({ queryKey: ['faculty', 'draft-preview'] });
    },
    onError: (err) => {
      setFeedback({
        variant: 'error',
        message: getErrorMessage(err, 'Unable to create draft assessment.'),
      });
    },
  });

  const assessmentsList = useMemo(() => {
    const items: Array<{
      id: string;
      title: string;
      assessmentType: AssessmentType;
      chapterLabel: string;
      passingScorePercent: number;
      isRequired: boolean;
      isActive: boolean;
    }> = [];

    for (const ch of previewQuery.data?.chapters ?? []) {
      for (const a of ch.assessments) {
        items.push({
          id: a.id,
          title: a.title,
          assessmentType: a.assessmentType === 'CODING' ? 'CODING' : 'QUIZ',
          chapterLabel: `Ch. ${ch.chapter.chapterOrder}: ${ch.chapter.title}`,
          passingScorePercent: a.passingScorePercent,
          isRequired: a.isRequired,
          isActive: a.isActive,
        });
      }
    }

    const q = search.trim().toLowerCase();
    return items.filter((item) => {
      if (typeFilter !== 'ALL' && item.assessmentType !== typeFilter) return false;
      if (!q) return true;
      return (
        item.title.toLowerCase().includes(q) ||
        item.chapterLabel.toLowerCase().includes(q)
      );
    });
  }, [previewQuery.data, typeFilter, search]);

  return (
    <div className="space-y-6 animate-faculty-enter">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h1 className="font-display text-2xl font-extrabold text-charcoal-ink">Assessments</h1>
          <p className="mt-1 text-sm text-charcoal-muted">
            Inspect quizzes and coding labs across your offerings, or add assessments to permitted draft versions.
          </p>
        </div>
        <Link
          to="/faculty/drafts"
          className={cn(buttonClasses({ variant: 'outline', size: 'sm' }), 'rounded-xl')}
        >
          Open Draft Studio
        </Link>
      </div>

      {feedback ? <AlertBanner variant={feedback.variant} message={feedback.message} /> : null}

      {/* Published Offering Assessments */}
      <Card className="rounded-2xl">
        <CardHeader>
          <div>
            <CardTitle>Course Assessments</CardTitle>
            <CardDescription>
              Configured passing thresholds, requirement rules, and chapter associations.
            </CardDescription>
          </div>
          {offerings.length > 0 ? (
            <select
              aria-label="Filter by offering"
              value={selectedOffering?.id ?? ''}
              onChange={(e) => setSelectedOfferingId(e.target.value)}
              className="rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs font-semibold text-charcoal"
            >
              {offerings.map((o) => (
                <option key={o.id} value={o.id}>
                  {o.courseCode} · {o.title}
                </option>
              ))}
            </select>
          ) : null}
        </CardHeader>
        <CardContent className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <FacultySearchBar
              value={search}
              onChange={setSearch}
              placeholder="Search assessments by title or chapter..."
              ariaLabel="Search assessments"
              className="flex-1"
            />
            <div className="flex items-center gap-1.5" role="group" aria-label="Assessment type filter">
              {(['ALL', 'QUIZ', 'CODING'] as const).map((t) => (
                <button
                  key={t}
                  type="button"
                  aria-pressed={typeFilter === t}
                  onClick={() => setTypeFilter(t)}
                  className={cn(
                    'rounded-xl px-3 py-1.5 text-xs font-semibold transition-colors',
                    typeFilter === t
                      ? 'bg-lavender text-cream'
                      : 'border border-sand-line bg-cream text-charcoal-muted hover:text-charcoal',
                  )}
                >
                  {t === 'ALL' ? 'All' : t === 'QUIZ' ? 'Quizzes' : 'Coding Labs'}
                </button>
              ))}
            </div>
          </div>

          {offeringsQuery.isLoading || previewQuery.isLoading ? (
            <LoadingState label="Loading assessments..." rows={3} />
          ) : offeringsQuery.isError ? (
            <ErrorState message={getErrorMessage(offeringsQuery.error, 'Unable to load offerings.')} />
          ) : !selectedOffering ? (
            <EmptyState
              icon={<FileText className="h-5 w-5" aria-hidden="true" />}
              title="No offerings assigned"
              description="Assign or create an offering to view its assessments."
            />
          ) : (
            <DataTable
              caption="Assessments in selected offering"
              columns={[
                {
                  id: 'title',
                  header: 'Assessment',
                  cell: (a) => (
                    <div className="flex items-center gap-2">
                      {a.assessmentType === 'CODING' ? (
                        <Code2 className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                      ) : (
                        <CheckCircle2 className="h-4 w-4 text-olive" aria-hidden="true" />
                      )}
                      <span className="font-semibold text-charcoal">{a.title}</span>
                    </div>
                  ),
                },
                {
                  id: 'type',
                  header: 'Type',
                  cell: (a) => (
                    <StatusPill
                      label={a.assessmentType}
                      tone={a.assessmentType === 'CODING' ? 'lavender' : 'mustard'}
                    />
                  ),
                },
                {
                  id: 'chapter',
                  header: 'Chapter',
                  cell: (a) => <span className="text-xs text-charcoal-muted">{a.chapterLabel}</span>,
                },
                {
                  id: 'passing',
                  header: 'Passing Threshold',
                  cell: (a) => <span className="font-mono text-xs">{a.passingScorePercent}%</span>,
                },
                {
                  id: 'required',
                  header: 'Requirement',
                  cell: (a) => (
                    <StatusPill label={a.isRequired ? 'Required' : 'Optional'} tone="neutral" />
                  ),
                },
                {
                  id: 'status',
                  header: 'Availability',
                  cell: (a) => (
                    <StatusPill
                      label={a.isActive ? 'Active' : 'Inactive'}
                      tone={a.isActive ? 'success' : 'neutral'}
                    />
                  ),
                },
              ]}
              data={assessmentsList}
              getRowKey={(a) => a.id}
              emptyTitle="No matching assessments"
              emptyDescription="Adjust your search or type filter to see assessments."
            />
          )}
        </CardContent>
      </Card>

      {/* Create Assessment in Permitted DRAFT */}
      <Card className="rounded-2xl">
        <CardHeader>
          <div>
            <FacultySectionHeader
              title="Create Assessment in Permitted Draft"
              description="Add a quiz or coding assessment to a DRAFT course version where you hold active edit permission."
            />
          </div>
        </CardHeader>
        <CardContent>
          {activePerms.length === 0 || draftVersions.length === 0 ? (
            <EmptyState
              icon={<ShieldCheck className="h-5 w-5" aria-hidden="true" />}
              title="No editable DRAFT course version available"
              description="An Administrator must grant you DRAFT edit permission on a course before you can add new assessments."
            />
          ) : (
            <div className="grid gap-4 md:grid-cols-2">
              <div className="space-y-3">
                <div>
                  <label htmlFor="fa-draft-version" className="block text-xs font-semibold text-charcoal">
                    Draft Version
                  </label>
                  <select
                    id="fa-draft-version"
                    value={activeDraftVersion?.id ?? ''}
                    onChange={(e) => {
                      setDraftVersionId(e.target.value);
                      setDraftChapterId('');
                    }}
                    className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                  >
                    {draftVersions.map((v) => (
                      <option key={v.id} value={v.id}>
                        v{v.versionNumber} · {v.title}
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label htmlFor="fa-draft-chapter" className="block text-xs font-semibold text-charcoal">
                    Chapter
                  </label>
                  <select
                    id="fa-draft-chapter"
                    value={draftChapterId}
                    onChange={(e) => setDraftChapterId(e.target.value)}
                    className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                  >
                    <option value="">Select chapter...</option>
                    {(draftPreviewQuery.data?.chapters ?? []).map((ch) => (
                      <option key={ch.chapter.id} value={ch.chapter.id}>
                        Ch. {ch.chapter.chapterOrder}: {ch.chapter.title}
                      </option>
                    ))}
                  </select>
                </div>

                <div className="grid grid-cols-2 gap-3">
                  <div>
                    <label htmlFor="fa-type" className="block text-xs font-semibold text-charcoal">
                      Type
                    </label>
                    <select
                      id="fa-type"
                      value={assessmentType}
                      onChange={(e) => setAssessmentType(e.target.value as AssessmentType)}
                      className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                    >
                      <option value="QUIZ">Quiz</option>
                      <option value="CODING">Coding Lab</option>
                    </select>
                  </div>
                  <div>
                    <label htmlFor="fa-passing" className="block text-xs font-semibold text-charcoal">
                      Passing %
                    </label>
                    <input
                      id="fa-passing"
                      type="number"
                      min={0}
                      max={100}
                      value={passingScorePercent}
                      onChange={(e) => setPassingScorePercent(Number(e.target.value))}
                      className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                    />
                  </div>
                </div>
              </div>

              <div className="space-y-3">
                <div>
                  <label htmlFor="fa-title" className="block text-xs font-semibold text-charcoal">
                    Assessment Title
                  </label>
                  <input
                    id="fa-title"
                    type="text"
                    value={title}
                    onChange={(e) => setTitle(e.target.value)}
                    placeholder="e.g. Recursion Checkpoint Quiz"
                    className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                  />
                </div>
                <div>
                  <label htmlFor="fa-instructions" className="block text-xs font-semibold text-charcoal">
                    Instructions (optional)
                  </label>
                  <textarea
                    id="fa-instructions"
                    rows={3}
                    value={instructions}
                    onChange={(e) => setInstructions(e.target.value)}
                    placeholder="Add clear guidance for students..."
                    className="mt-1 w-full rounded-xl border border-sand-strong bg-cream px-3 py-2 text-xs text-charcoal"
                  />
                </div>
                <label className="flex items-center gap-2 text-xs text-charcoal">
                  <input
                    type="checkbox"
                    checked={isRequired}
                    onChange={(e) => setIsRequired(e.target.checked)}
                  />
                  <span>Required for chapter progression</span>
                </label>
                <Button
                  variant="primary"
                  disabled={createAssessmentMutation.isPending}
                  onClick={() => createAssessmentMutation.mutate()}
                >
                  <Plus className="h-4 w-4" aria-hidden="true" />
                  <span>{createAssessmentMutation.isPending ? 'Creating...' : 'Create Draft Assessment'}</span>
                </Button>
              </div>
            </div>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
