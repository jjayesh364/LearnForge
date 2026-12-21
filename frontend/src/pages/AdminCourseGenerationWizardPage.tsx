import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from 'react-router-dom';
import {
  AlertTriangle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  FileText,
  FileUp,
  Globe,
  Loader2,
  RotateCcw,
  Sparkles,
  Trash2,
  Upload,
} from 'lucide-react';
import { ApiClientError } from '../api/client';
import { AlertBanner } from '../components/AlertBanner';
import { Button } from '../components/ui/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../components/ui/Card';
import { ErrorState, LoadingState } from '../components/ui/LoadingState';
import { PageHeader } from '../components/ui/PageHeader';
import { StatusPill } from '../components/ui/StatusPill';
import { courseStudioService } from '../services/courseStudioService';
import type { AiCourseGenerationStatusResponse } from '../types/api';

type WizardStep = 1 | 2 | 3 | 4;

const MAX_SYLLABUS_BYTES = 10 * 1024 * 1024;
const MAX_SYLLABUS_TXT_BYTES = 2 * 1024 * 1024;
const MAX_MATERIAL_PDF_BYTES = 10 * 1024 * 1024;
const MAX_MATERIAL_PRESENTATION_BYTES = 15 * 1024 * 1024;
const MAX_MATERIAL_FILES = 30;
const MAX_TOTAL_UPLOAD_BYTES = 256 * 1024 * 1024;

const STAGE_STEPS: Array<{ key: string; label: string }> = [
  { key: 'READING_SYLLABUS', label: 'Reading university syllabus' },
  { key: 'EXTRACTING_MATERIALS', label: 'Extracting uploaded documents' },
  { key: 'DESIGNING_CHAPTERS', label: 'Identifying units & designing chapter structure' },
  { key: 'GENERATING_LESSONS', label: 'Generating lessons, learning materials & MCQ quizzes' },
  { key: 'CREATING_ASSESSMENTS', label: 'Creating Java 21 coding assessments & test cases' },
  { key: 'VALIDATING_WITH_WORKER', label: 'Queueing isolated Java 21 worker validation' },
  { key: 'PREPARING_REVIEW_STUDIO', label: 'Preparing Course Review Studio' },
];

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function validateSyllabusFile(file: File | null): string | null {
  if (!file) return 'Please upload your university syllabus document (.pdf, .docx, or .txt).';
  if (file.size <= 0) return 'The selected syllabus file is empty.';
  const lower = file.name.toLowerCase();
  if (!lower.endsWith('.pdf') && !lower.endsWith('.docx') && !lower.endsWith('.txt')) {
    return 'Unsupported syllabus format. Please upload a .pdf, .docx, or .txt document.';
  }
  const limit = lower.endsWith('.txt') ? MAX_SYLLABUS_TXT_BYTES : MAX_SYLLABUS_BYTES;
  if (file.size > limit) {
    const limitMb = Math.round(limit / (1024 * 1024));
    return `Syllabus exceeds the ${limitMb} MB limit (${formatFileSize(file.size)} selected).`;
  }
  return null;
}

function validateStudyMaterialFile(file: File): string | null {
  if (file.size <= 0) return `${file.name} is empty and cannot be processed.`;
  const lower = file.name.toLowerCase();
  if (!lower.endsWith('.pdf') && !lower.endsWith('.ppt') && !lower.endsWith('.pptx')) {
    return `${file.name} has an unsupported format. Study materials must be .pdf, .ppt, or .pptx.`;
  }
  const maxBytes = lower.endsWith('.pdf') ? MAX_MATERIAL_PDF_BYTES : MAX_MATERIAL_PRESENTATION_BYTES;
  const maxMb = Math.round(maxBytes / (1024 * 1024));
  if (file.size > maxBytes) {
    return `${file.name} exceeds the ${maxMb} MB per-file upload limit (${formatFileSize(file.size)}).`;
  }
  return null;
}

function resolveStageIndex(stageKey: string | null): number {
  if (!stageKey) return 0;
  const idx = STAGE_STEPS.findIndex((s) => s.key === stageKey);
  return idx >= 0 ? idx : 2;
}

export function AdminCourseGenerationWizardPage() {
  const { courseId = '' } = useParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const syllabusInputId = useId();
  const materialsInputId = useId();
  const langId = useId();
  const diffId = useId();
  const progLangId = useId();
  const syllabusInputRef = useRef<HTMLInputElement | null>(null);
  const materialsInputRef = useRef<HTMLInputElement | null>(null);

  const [step, setStep] = useState<WizardStep>(1);
  const [syllabusFile, setSyllabusFile] = useState<File | null>(null);
  const [syllabusError, setSyllabusError] = useState<string | null>(null);
  const [studyMaterials, setStudyMaterials] = useState<File[]>([]);
  const [materialsError, setMaterialsError] = useState<string | null>(null);
  const [useUploadedDocuments, setUseUploadedDocuments] = useState<boolean>(false);
  const [useOnlineMaterials, setUseOnlineMaterials] = useState<boolean>(false);
  const [courseLanguage, setCourseLanguage] = useState<string>('English');
  const [difficultyLevel, setDifficultyLevel] = useState<string>('University undergraduate');
  const [programmingLanguage, setProgrammingLanguage] = useState<string>('Java 21');
  const [uploadPercent, setUploadPercent] = useState<number>(0);
  const [activeJobId, setActiveJobId] = useState<string | null>(null);
  const [submitError, setSubmitError] = useState<string | null>(null);

  useEffect(() => {
    document.title = 'AI Course Generation Wizard | University Assessment Platform';
  }, []);

  const courseQuery = useQuery({
    queryKey: ['admin', 'course', courseId],
    enabled: Boolean(courseId),
    queryFn: () => courseStudioService.getCourse(courseId),
  });

  const jobStatusQuery = useQuery({
    queryKey: ['admin', 'ai-job-status', activeJobId],
    enabled: Boolean(activeJobId),
    queryFn: () => courseStudioService.getAiJobStatus(activeJobId!),
    refetchInterval: (query) => {
      const status = query.state.data?.status;
      if (!status || status === 'PENDING' || status === 'RUNNING') {
        return 1200;
      }
      return false;
    },
  });

  const startGenerationMutation = useMutation({
    mutationFn: () => {
      if (!syllabusFile) {
        throw new Error('University syllabus file is required.');
      }
      setSubmitError(null);
      setUploadPercent(0);
      return courseStudioService.startCourseGeneration(
        courseId,
        {
          syllabusFile,
          studyMaterials,
          useUploadedDocuments,
          useOnlineMaterials,
          courseLanguage,
          difficultyLevel,
          programmingLanguage,
        },
        setUploadPercent,
      );
    },
    onSuccess: (job) => {
      queryClient.setQueryData(['admin', 'ai-job-status', job.jobId], job);
      setActiveJobId(job.jobId);
      setSubmitError(null);
    },
    onError: (err) => {
      setUploadPercent(0);
      setSubmitError(
        err instanceof ApiClientError
          ? err.message
          : err instanceof Error
            ? err.message
            : 'Failed to start course generation.',
      );
    },
  });

  const retryMutation = useMutation({
    mutationFn: (jobId: string) => courseStudioService.retryAiCourseJob(jobId),
    onMutate: () => {
      setSubmitError(null);
    },
    onSuccess: async (retriedJob) => {
      queryClient.setQueryData(['admin', 'ai-job-status', retriedJob.jobId], retriedJob);
      setActiveJobId(retriedJob.jobId);
      setSubmitError(null);
      await queryClient.invalidateQueries({ queryKey: ['admin', 'ai-job-status', retriedJob.jobId] });
    },
    onError: (err) => {
      setSubmitError(err instanceof ApiClientError ? err.message : 'Unable to retry generation job.');
      if (activeJobId) {
        void queryClient.invalidateQueries({ queryKey: ['admin', 'ai-job-status', activeJobId] });
      }
    },
  });

  const job: AiCourseGenerationStatusResponse | undefined = jobStatusQuery.data;
  const activeStageIndex = useMemo(() => resolveStageIndex(job?.currentStage ?? null), [job?.currentStage]);

  useEffect(() => {
    if (job?.status === 'COMPLETED' && job.courseVersionId) {
      const timer = window.setTimeout(() => {
        navigate(`/admin/courses/${courseId}/versions/${job.courseVersionId}/review`);
      }, 900);
      return () => window.clearTimeout(timer);
    }
    return undefined;
  }, [job?.status, job?.courseVersionId, courseId, navigate]);

  const studyMaterialsTotalBytes = useMemo(
    () => studyMaterials.reduce((acc, f) => acc + f.size, 0),
    [studyMaterials],
  );
  const totalUploadBytes = (syllabusFile?.size ?? 0) + studyMaterialsTotalBytes;
  const exceedsAggregateLimit = totalUploadBytes > MAX_TOTAL_UPLOAD_BYTES;

  const handleAddStudyMaterials = (fileList: FileList | null) => {
    if (!fileList || fileList.length === 0) return;
    const incoming = Array.from(fileList);
    const errors: string[] = [];
    const candidateFiles: File[] = [];

    for (const file of incoming) {
      const err = validateStudyMaterialFile(file);
      if (err) {
        errors.push(err);
        continue;
      }
      const alreadyAttached = studyMaterials.some((f) => f.name === file.name && f.size === file.size);
      const alreadyInBatch = candidateFiles.some((f) => f.name === file.name && f.size === file.size);
      if (alreadyAttached || alreadyInBatch) {
        continue;
      }
      candidateFiles.push(file);
    }

    const projectedCount = studyMaterials.length + candidateFiles.length;
    const candidateBytes = candidateFiles.reduce((acc, f) => acc + f.size, 0);
    const projectedTotalBytes = totalUploadBytes + candidateBytes;

    let nextFiles = studyMaterials;
    if (projectedCount > MAX_MATERIAL_FILES) {
      errors.push(
        `Cannot attach ${projectedCount} study material files. Maximum ${MAX_MATERIAL_FILES} study material files may be attached per generation.`,
      );
    } else if (projectedTotalBytes > MAX_TOTAL_UPLOAD_BYTES) {
      errors.push(
        `Aggregate upload size (${formatFileSize(projectedTotalBytes)}) exceeds the ${Math.round(MAX_TOTAL_UPLOAD_BYTES / (1024 * 1024))} MB total request limit.`,
      );
    } else if (candidateFiles.length > 0) {
      nextFiles = [...studyMaterials, ...candidateFiles];
      setStudyMaterials(nextFiles);
      if (studyMaterials.length === 0) {
        setUseUploadedDocuments(true);
      }
    }

    setMaterialsError(errors.length > 0 ? errors.join(' ') : null);
    if (materialsInputRef.current) {
      materialsInputRef.current.value = '';
    }
  };

  if (courseQuery.isLoading) {
    return <LoadingState label="Loading Master Course details..." />;
  }

  if (courseQuery.isError || !courseQuery.data) {
    return (
      <ErrorState
        message="Unable to load the selected Master Course."
        action={
          <Link to="/admin/courses" className="text-sm font-semibold text-lavender-deep underline">
            Return to Master Courses
          </Link>
        }
      />
    );
  }

  const course = courseQuery.data;

  // Non-blocking generation progress view once submitted
  if (activeJobId) {
    const isCompleted = job?.status === 'COMPLETED';
    const isFailed = job?.status === 'FAILED';

    return (
      <div className="mx-auto max-w-4xl space-y-6">
        <PageHeader
          title={`Generating ${course.code} — ${course.title}`}
          description="AI is structuring chapters from your syllabus, drafting lessons, writing 4-option MCQs, and preparing Java 21 coding labs."
          actions={
            <Link
              to="/admin/courses"
              className="inline-flex items-center gap-1.5 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal hover:bg-sand-soft"
            >
              <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
              Back to Courses
            </Link>
          }
        />

        {submitError ? <AlertBanner variant="error" message={submitError} /> : null}

        <Card>
          <CardHeader>
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <CardTitle>Course Generation Progress</CardTitle>
                <CardDescription>
                  {job?.stageMessage ?? 'Initializing extraction and curriculum pipeline...'}
                </CardDescription>
              </div>
              <StatusPill
                label={job?.status ?? 'RUNNING'}
                tone={isCompleted ? 'success' : isFailed ? 'danger' : 'lavender'}
                withDot
              />
            </div>
          </CardHeader>
          <CardContent className="space-y-5">
            {job && job.chaptersPlanned > 0 ? (
              <div className="rounded-card border border-sand-line bg-sand-soft p-4">
                <div className="flex items-center justify-between text-xs font-semibold text-charcoal">
                  <span>Chapters Processed</span>
                  <span className="font-mono">
                    {job.chaptersCompleted} / {job.chaptersPlanned} chapters
                  </span>
                </div>
                <div
                  role="progressbar"
                  aria-label="Chapters generated"
                  aria-valuemin={0}
                  aria-valuemax={job.chaptersPlanned}
                  aria-valuenow={job.chaptersCompleted}
                  className="mt-2 h-2.5 w-full overflow-hidden rounded-pill bg-sand"
                >
                  <div
                    className="h-full bg-lavender transition-all"
                    style={{
                      width: `${Math.round((job.chaptersCompleted / Math.max(1, job.chaptersPlanned)) * 100)}%`,
                    }}
                  />
                </div>
              </div>
            ) : null}

            <ol className="space-y-2.5">
              {STAGE_STEPS.map((st, idx) => {
                const done = isCompleted || (!isFailed && idx < activeStageIndex);
                const current = !isCompleted && !isFailed && idx === activeStageIndex;
                return (
                  <li
                    key={st.key}
                    className={`flex items-center gap-3 rounded-control border px-3.5 py-2.5 text-sm ${
                      done
                        ? 'border-semantic-success/30 bg-semantic-success/10 text-charcoal'
                        : current
                          ? 'border-lavender bg-lavender/10 font-semibold text-charcoal'
                          : 'border-sand-line bg-cream text-charcoal-muted'
                    }`}
                  >
                    {done ? (
                      <CheckCircle2 className="h-4 w-4 shrink-0 text-semantic-success" aria-hidden="true" />
                    ) : current ? (
                      <Loader2 className="h-4 w-4 shrink-0 animate-spin text-lavender-deep" aria-hidden="true" />
                    ) : (
                      <span className="inline-block h-2.5 w-2.5 shrink-0 rounded-full bg-sand-strong" />
                    )}
                    <span>{st.label}</span>
                  </li>
                );
              })}
            </ol>

            {job?.onlineRetrievalLimitationNotice ? (
              <AlertBanner
                variant="info"
                title="Online Sources Notice"
                message={job.onlineRetrievalLimitationNotice}
              />
            ) : null}

            {isFailed ? (
              <div className="space-y-3 rounded-card border border-semantic-error/40 bg-semantic-error/10 p-4">
                <div className="flex items-start gap-2">
                  <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-semantic-error" aria-hidden="true" />
                  <div className="text-xs text-charcoal">
                    <p className="font-semibold">
                      Generation paused ({job?.errorCategory ?? 'ERROR'})
                    </p>
                    <p className="mt-1">{job?.errorMessage}</p>
                    <p className="mt-1 text-charcoal-muted">
                      Any already-completed chapters remain safely saved in this draft. Retrying will continue
                      without creating duplicates.
                    </p>
                  </div>
                </div>
                <div className="flex flex-wrap gap-2">
                  <Button
                    type="button"
                    disabled={retryMutation.isPending || job?.status !== 'FAILED'}
                    onClick={() => retryMutation.mutate(job.jobId)}
                  >
                    <RotateCcw className="h-4 w-4" aria-hidden="true" />
                    Retry Safely Without Duplicates
                  </Button>
                  {job.chaptersCompleted > 0 ? (
                    <Button
                      type="button"
                      variant="outline"
                      onClick={() =>
                        navigate(`/admin/courses/${courseId}/versions/${job.courseVersionId}/review`)
                      }
                    >
                      Inspect Preserved Draft Chapters
                    </Button>
                  ) : null}
                </div>
              </div>
            ) : null}

            {isCompleted && job?.courseVersionId ? (
              <div className="flex flex-wrap items-center justify-between gap-3 rounded-card border border-semantic-success/40 bg-semantic-success/10 p-4">
                <p className="text-sm font-semibold text-charcoal">
                  Unpublished AI draft created cleanly. Opening the Course Review Studio...
                </p>
                <Button
                  type="button"
                  onClick={() =>
                    navigate(`/admin/courses/${courseId}/versions/${job.courseVersionId}/review`)
                  }
                >
                  Open Course Review Studio
                  <ArrowRight className="h-4 w-4" aria-hidden="true" />
                </Button>
              </div>
            ) : null}
          </CardContent>
        </Card>
      </div>
    );
  }

  return (
    <div className="mx-auto max-w-4xl space-y-6">
      <PageHeader
        title={`Generate Course with AI — ${course.code}`}
        description={`Provide your university syllabus and optional teaching materials for "${course.title}". AI builds an unpublished draft course for your review.`}
        actions={
          <Link
            to="/admin/courses"
            className="inline-flex items-center gap-1.5 rounded-control border border-sand-strong bg-cream px-3 py-1.5 text-xs font-semibold text-charcoal hover:bg-sand-soft"
          >
            <ArrowLeft className="h-3.5 w-3.5" aria-hidden="true" />
            Back to Courses
          </Link>
        }
      />

      {submitError ? <AlertBanner variant="error" message={submitError} /> : null}

      {/* Wizard Step Indicator */}
      <nav aria-label="Course generation wizard steps" className="grid gap-2 sm:grid-cols-4">
        {[
          { num: 1 as WizardStep, title: 'Step A · Syllabus' },
          { num: 2 as WizardStep, title: 'Step B · Materials' },
          { num: 3 as WizardStep, title: 'Step C · Sources' },
          { num: 4 as WizardStep, title: 'Step D · Generate' },
        ].map((item) => {
          const active = step === item.num;
          const completed = step > item.num;
          return (
            <button
              key={item.num}
              type="button"
              onClick={() => {
                if (item.num === 1 || (item.num > 1 && syllabusFile && !syllabusError)) {
                  setStep(item.num);
                }
              }}
              className={`rounded-card border px-3.5 py-2.5 text-left transition ${
                active
                  ? 'border-charcoal bg-mustard-tint text-charcoal shadow-editorial-sm'
                  : completed
                    ? 'border-semantic-success/40 bg-cream text-charcoal'
                    : 'border-sand-line bg-sand-soft text-charcoal-muted'
              }`}
            >
              <p className="font-mono text-[11px] font-bold uppercase tracking-wider">{item.title}</p>
              <p className="mt-0.5 text-xs font-semibold">
                {item.num === 1 && (syllabusFile ? syllabusFile.name : 'Required document')}
                {item.num === 2 && `${studyMaterials.length} / ${MAX_MATERIAL_FILES} files`}
                {item.num === 3 &&
                  [useUploadedDocuments ? 'University files' : null, useOnlineMaterials ? 'Online docs' : null]
                    .filter(Boolean)
                    .join(' + ') || (item.num === 3 ? 'Syllabus only' : '')}
                {item.num === 4 && `${courseLanguage} · ${programmingLanguage}`}
              </p>
            </button>
          );
        })}
      </nav>

      {/* Step A: Upload University Syllabus */}
      {step === 1 ? (
        <Card>
          <CardHeader>
            <CardTitle>Step A — Upload University Syllabus (Required)</CardTitle>
            <CardDescription>
              The syllabus is the authoritative source of truth for chapters, topic sequence, and learning scope.
              Supported formats: PDF (.pdf), Word (.docx), or Plain Text (.txt) up to 10 MB.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div>
              <label htmlFor={syllabusInputId} className="block text-sm font-semibold text-charcoal">
                University Syllabus File
              </label>
              <input
                ref={syllabusInputRef}
                id={syllabusInputId}
                type="file"
                accept=".pdf,.docx,.txt,application/pdf,application/vnd.openxmlformats-officedocument.wordprocessingml.document,text/plain"
                onChange={(e) => {
                  const f = e.target.files?.[0] ?? null;
                  setSyllabusFile(f);
                  setSyllabusError(validateSyllabusFile(f));
                }}
                className="mt-2 block w-full rounded-control border border-sand-strong bg-cream p-3 text-sm text-charcoal file:mr-3 file:rounded-control file:border file:border-sand-strong file:bg-sand-soft file:px-3 file:py-1.5 file:text-xs file:font-semibold file:text-charcoal"
              />
            </div>

            {syllabusError ? <AlertBanner variant="error" message={syllabusError} /> : null}

            {syllabusFile && !syllabusError ? (
              <div className="flex flex-wrap items-center justify-between gap-2 rounded-card border border-semantic-success/40 bg-semantic-success/10 p-3.5 text-sm">
                <div className="flex items-center gap-2.5">
                  <FileText className="h-4 w-4 text-semantic-success" aria-hidden="true" />
                  <span className="font-semibold text-charcoal">{syllabusFile.name}</span>
                  <span className="font-mono text-xs text-charcoal-muted">
                    ({formatFileSize(syllabusFile.size)})
                  </span>
                </div>
                <StatusPill label="Ready for Extraction" tone="success" />
              </div>
            ) : null}

            <div className="flex justify-end">
              <Button
                type="button"
                disabled={!syllabusFile || Boolean(syllabusError)}
                onClick={() => setStep(2)}
              >
                Continue to Study Materials
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Step B: Upload Study Materials */}
      {step === 2 ? (
        <Card>
          <CardHeader>
            <CardTitle>Step B — Upload University Study Materials (Optional)</CardTitle>
            <CardDescription>
              Attach faculty presentations (.pptx / .ppt up to 15 MB and 150 slides per file, 4500 total presentation
              slides) or reference PDFs (.pdf up to 10 MB per file). Up to {MAX_MATERIAL_FILES} files and{' '}
              {Math.round(MAX_TOTAL_UPLOAD_BYTES / (1024 * 1024))} MB total upload per course. AI preserves original
              file names and slide/page references inside lesson learning materials.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="flex flex-wrap items-center justify-between gap-2 rounded-control border border-sand-line bg-sand-soft px-3.5 py-2.5 text-xs">
              <div className="flex flex-wrap items-center gap-2">
                <StatusPill
                  label={`${studyMaterials.length} / ${MAX_MATERIAL_FILES} files selected`}
                  tone={studyMaterials.length > 0 ? 'lavender' : 'neutral'}
                />
                <span className="text-charcoal-muted">
                  Materials: <strong className="font-mono text-charcoal">{formatFileSize(studyMaterialsTotalBytes)}</strong>
                </span>
              </div>
              <span className="font-mono text-charcoal-muted">
                Total upload:{' '}
                <strong className={exceedsAggregateLimit ? 'text-terracotta' : 'text-charcoal'}>
                  {formatFileSize(totalUploadBytes)}
                </strong>{' '}
                / {Math.round(MAX_TOTAL_UPLOAD_BYTES / (1024 * 1024))} MB
              </span>
            </div>

            <div>
              <label htmlFor={materialsInputId} className="block text-sm font-semibold text-charcoal">
                Add Lecture Slides or Reference PDFs (Up to {MAX_MATERIAL_FILES} files, multiple selection supported)
              </label>
              <input
                ref={materialsInputRef}
                id={materialsInputId}
                type="file"
                multiple
                accept=".pdf,.ppt,.pptx,application/pdf,application/vnd.ms-powerpoint,application/vnd.openxmlformats-officedocument.presentationml.presentation"
                onChange={(e) => handleAddStudyMaterials(e.target.files)}
                className="mt-2 block w-full rounded-control border border-sand-strong bg-cream p-3 text-sm text-charcoal file:mr-3 file:rounded-control file:border file:border-sand-strong file:bg-sand-soft file:px-3 file:py-1.5 file:text-xs file:font-semibold file:text-charcoal"
              />
            </div>

            {exceedsAggregateLimit && !materialsError ? (
              <AlertBanner
                variant="error"
                message={`Aggregate upload size (${formatFileSize(totalUploadBytes)}) exceeds the ${Math.round(MAX_TOTAL_UPLOAD_BYTES / (1024 * 1024))} MB total request limit. Remove one or more files before continuing.`}
              />
            ) : null}

            {materialsError ? <AlertBanner variant="error" message={materialsError} /> : null}

            {studyMaterials.length === 0 ? (
              <div className="rounded-card border border-dashed border-sand-strong bg-sand-soft p-4 text-xs text-charcoal-muted">
                No study materials attached yet. Select up to {MAX_MATERIAL_FILES} lecture presentations or PDFs, or
                proceed using the syllabus alone.
              </div>
            ) : (
              <ul className="space-y-2" aria-label="Uploaded study materials">
                {studyMaterials.map((file) => {
                  const ext = file.name.split('.').pop()?.toUpperCase() ?? 'DOC';
                  return (
                    <li
                      key={`${file.name}-${file.size}`}
                      className="flex flex-wrap items-center justify-between gap-2 rounded-control border border-sand-line bg-cream px-3.5 py-2.5 text-sm"
                    >
                      <div className="flex flex-wrap items-center gap-2.5">
                        <Upload className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                        <span className="font-semibold text-charcoal">{file.name}</span>
                        <StatusPill label={ext} tone="lavender" />
                        <span className="font-mono text-xs text-charcoal-muted">
                          {formatFileSize(file.size)}
                        </span>
                        <StatusPill label="Ready" tone="success" />
                      </div>
                      <Button
                        type="button"
                        size="sm"
                        variant="ghost"
                        aria-label={`Remove ${file.name}`}
                        onClick={() => {
                          const remaining = studyMaterials.filter(
                            (f) => !(f.name === file.name && f.size === file.size),
                          );
                          setStudyMaterials(remaining);
                          setMaterialsError(null);
                          if (remaining.length === 0) {
                            setUseUploadedDocuments(false);
                          }
                        }}
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                        Remove
                      </Button>
                    </li>
                  );
                })}
              </ul>
            )}

            <div className="flex justify-between">
              <Button type="button" variant="outline" onClick={() => setStep(1)}>
                <ArrowLeft className="h-4 w-4" aria-hidden="true" />
                Back
              </Button>
              <Button
                type="button"
                disabled={studyMaterials.length > MAX_MATERIAL_FILES || exceedsAggregateLimit}
                onClick={() => setStep(3)}
              >
                Continue to Content Sources
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Step C: Select AI Content Sources */}
      {step === 3 ? (
        <Card>
          <CardHeader>
            <CardTitle>Step C — Select AI Content Sources</CardTitle>
            <CardDescription>
              The university syllabus is always used as the primary course structure. Choose how supplementary
              learning content is grounded.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <label className="flex cursor-pointer items-start gap-3 rounded-card border border-sand-strong bg-cream p-4">
              <input
                type="checkbox"
                checked={useUploadedDocuments}
                disabled={studyMaterials.length === 0}
                onChange={(e) => setUseUploadedDocuments(e.target.checked)}
                className="mt-1 h-4 w-4 rounded border-sand-strong text-lavender focus:ring-lavender"
              />
              <div>
                <span className="block text-sm font-semibold text-charcoal">
                  Use uploaded university PPTs and documents
                </span>
                <span className="mt-0.5 block text-xs text-charcoal-muted">
                  Generate lessons and learning materials using the syllabus and uploaded university documents.
                  {studyMaterials.length === 0
                    ? ' (Upload at least one study material in Step B to enable this option.)'
                    : ` (${studyMaterials.length} document(s) attached)`}
                </span>
              </div>
            </label>

            <label className="flex cursor-pointer items-start gap-3 rounded-card border border-sand-strong bg-cream p-4">
              <input
                type="checkbox"
                checked={useOnlineMaterials}
                onChange={(e) => setUseOnlineMaterials(e.target.checked)}
                className="mt-1 h-4 w-4 rounded border-sand-strong text-lavender focus:ring-lavender"
              />
              <div>
                <span className="flex items-center gap-1.5 text-sm font-semibold text-charcoal">
                  <Globe className="h-4 w-4 text-lavender-deep" aria-hidden="true" />
                  Use online learning materials
                </span>
                <span className="mt-0.5 block text-xs text-charcoal-muted">
                  Supplement the course with relevant online educational resources and official documentation.
                </span>
                {useOnlineMaterials ? (
                  <span className="mt-1.5 block rounded-control bg-mustard-tint px-2.5 py-1.5 text-[11px] text-charcoal">
                    Official documentation links suggested by AI are marked for Admin verification so no
                    unverified URLs are published automatically.
                  </span>
                ) : null}
              </div>
            </label>

            <div className="flex justify-between">
              <Button type="button" variant="outline" onClick={() => setStep(2)}>
                <ArrowLeft className="h-4 w-4" aria-hidden="true" />
                Back
              </Button>
              <Button type="button" onClick={() => setStep(4)}>
                Continue to Configuration
                <ArrowRight className="h-4 w-4" aria-hidden="true" />
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      {/* Step D: Generation Configuration & Summary */}
      {step === 4 ? (
        <Card>
          <CardHeader>
            <CardTitle>Step D — Generation Configuration &amp; Final Summary</CardTitle>
            <CardDescription>
              Confirm course defaults and launch full AI generation. Generated content opens in an unpublished draft
              for review before any faculty or student can see it.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-5">
            <div className="grid gap-4 md:grid-cols-3">
              <div>
                <label htmlFor={langId} className="block text-xs font-semibold text-charcoal">
                  Course Language
                </label>
                <select
                  id={langId}
                  value={courseLanguage}
                  onChange={(e) => setCourseLanguage(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal"
                >
                  <option value="English">English</option>
                </select>
              </div>
              <div>
                <label htmlFor={diffId} className="block text-xs font-semibold text-charcoal">
                  Difficulty Level
                </label>
                <select
                  id={diffId}
                  value={difficultyLevel}
                  onChange={(e) => setDifficultyLevel(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal"
                >
                  <option value="University undergraduate">University undergraduate</option>
                  <option value="Introductory undergraduate">Introductory undergraduate</option>
                  <option value="Advanced undergraduate">Advanced undergraduate</option>
                  <option value="Graduate">Graduate</option>
                </select>
              </div>
              <div>
                <label htmlFor={progLangId} className="block text-xs font-semibold text-charcoal">
                  Programming Language
                </label>
                <select
                  id={progLangId}
                  value={programmingLanguage}
                  onChange={(e) => setProgrammingLanguage(e.target.value)}
                  className="mt-1 w-full rounded-control border border-sand-strong bg-cream px-3 py-2 text-sm text-charcoal"
                >
                  <option value="Java 21">Java 21</option>
                </select>
              </div>
            </div>

            <div className="space-y-2 rounded-card border border-sand-line bg-sand-soft p-4 text-sm">
              <p className="font-mono text-xs font-bold uppercase text-charcoal-muted">Generation Summary</p>
              <dl className="grid gap-2 sm:grid-cols-2">
                <div>
                  <dt className="text-xs text-charcoal-muted">University Syllabus</dt>
                  <dd className="font-semibold text-charcoal">{syllabusFile?.name ?? 'None'}</dd>
                </div>
                <div>
                  <dt className="text-xs text-charcoal-muted">
                    Uploaded Study Materials ({studyMaterials.length} / {MAX_MATERIAL_FILES} ·{' '}
                    {formatFileSize(totalUploadBytes)} total)
                  </dt>
                  <dd className="font-semibold text-charcoal">
                    {studyMaterials.length > 0
                      ? studyMaterials.map((f) => f.name).join(', ')
                      : 'None attached'}
                  </dd>
                </div>
                <div>
                  <dt className="text-xs text-charcoal-muted">Selected Content Sources</dt>
                  <dd className="font-semibold text-charcoal">
                    Syllabus (Primary)
                    {useUploadedDocuments ? ' + Uploaded University Docs' : ''}
                    {useOnlineMaterials ? ' + Official Online Docs' : ''}
                  </dd>
                </div>
                <div>
                  <dt className="text-xs text-charcoal-muted">Course Settings</dt>
                  <dd className="font-semibold text-charcoal">
                    {courseLanguage} · {difficultyLevel} · {programmingLanguage}
                  </dd>
                </div>
              </dl>
            </div>

            {startGenerationMutation.isPending ? (
              <div className="space-y-1.5">
                <div className="flex justify-between text-xs font-semibold text-charcoal">
                  <span>Uploading &amp; extracting course sources...</span>
                  <span className="font-mono">{uploadPercent}%</span>
                </div>
                <div className="h-2 w-full overflow-hidden rounded-pill bg-sand">
                  <div className="h-full bg-lavender transition-all" style={{ width: `${uploadPercent}%` }} />
                </div>
              </div>
            ) : null}

            <div className="flex flex-wrap items-center justify-between gap-2">
              <Button
                type="button"
                variant="outline"
                disabled={startGenerationMutation.isPending}
                onClick={() => setStep(3)}
              >
                <ArrowLeft className="h-4 w-4" aria-hidden="true" />
                Back
              </Button>
              <Button
                type="button"
                disabled={
                  startGenerationMutation.isPending ||
                  !syllabusFile ||
                  studyMaterials.length > MAX_MATERIAL_FILES ||
                  exceedsAggregateLimit
                }
                onClick={() => startGenerationMutation.mutate()}
              >
                {startGenerationMutation.isPending ? (
                  <Loader2 className="h-4 w-4 animate-spin" aria-hidden="true" />
                ) : (
                  <Sparkles className="h-4 w-4" aria-hidden="true" />
                )}
                <FileUp className="hidden" aria-hidden="true" />
                Generate Complete Course
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}
    </div>
  );
}
