import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, BookOpen, FileText, Sparkles } from 'lucide-react';
import {
  buttonClasses,
  Card,
  CardContent,
  DetailList,
  LoadingState,
  PageHeader,
  StatusPill,
} from '../components/ui';
import { courseStudioService } from '../services/courseStudioService';

export function AdminAiStudioOverviewPage() {
  useEffect(() => {
    document.title = 'AI Course Studio | University Assessment Platform';
  }, []);

  const coursesQuery = useQuery({
    queryKey: ['admin', 'courses'],
    queryFn: () => courseStudioService.listCourses(),
  });

  const courses = coursesQuery.data ?? [];
  const aiCourses = courses.filter((c) => c.creationSource === 'AI_GENERATED');
  const recentCourse = aiCourses[0] ?? courses[0];

  if (coursesQuery.isLoading) {
    return <LoadingState label="Loading AI Course Studio..." rows={4} />;
  }

  return (
    <div className="space-y-5">
      <PageHeader
        title="AI Course Studio"
        description="Generate course blueprints and learning content from syllabus and slide decks"
        actions={
          <Link to="/admin/courses" className={buttonClasses({ variant: 'primary' })}>
            Open Course Catalog
          </Link>
        }
      />

      <div className="rounded-[9px] bg-[var(--lav)] px-4 py-3 text-[11px] font-medium text-[var(--lav-ink)]">
        AI Course Studio · Create a structured course from source materials, then review every generated chapter before publication.
      </div>

      <div className="grid grid-cols-1 gap-3.5 md:grid-cols-3">
        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <div className="flex items-center gap-2">
                <Sparkles className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
                <h2 className="font-display text-base font-bold text-[var(--ink)]">New AI course</h2>
              </div>
              <p className="mt-2 text-[11px] text-[var(--muted)]">
                Upload slides, documents or notes and generate a complete chapter blueprint, lessons, quizzes, and Java 21 coding labs.
              </p>
            </div>
            <Link
              to={recentCourse ? `/admin/courses/${recentCourse.id}/generate` : '/admin/courses'}
              className={buttonClasses({ variant: 'primary', className: 'w-fit' })}
            >
              <span>Start course generation</span>
              <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <div className="flex items-center justify-between gap-2">
                <h2 className="font-display text-base font-bold text-[var(--ink)]">Recent AI course</h2>
                {recentCourse ? (
                  <StatusPill
                    label={recentCourse.latestVersionStatus ?? 'DRAFT'}
                    tone={recentCourse.latestVersionStatus === 'PUBLISHED' ? 'success' : 'mustard'}
                  />
                ) : null}
              </div>
              {recentCourse ? (
                <div className="mt-2">
                  <p className="text-xs font-semibold text-[var(--ink)]">{recentCourse.title}</p>
                  <p className="mt-0.5 text-[11px] text-[var(--muted)]">
                    {recentCourse.code} · {recentCourse.versionCount} version(s)
                  </p>
                </div>
              ) : (
                <p className="mt-2 text-[11px] text-[var(--muted)]">No AI-generated courses yet.</p>
              )}
            </div>
            <Link to="/admin/courses" className={buttonClasses({ variant: 'outline', className: 'w-fit' })}>
              Open Course Studio →
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <div className="flex items-center gap-2">
                <FileText className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
                <h2 className="font-display text-base font-bold text-[var(--ink)]">AI-authored catalog</h2>
              </div>
              <p className="mt-2 font-display text-2xl font-bold text-[var(--ink)]">{aiCourses.length} courses</p>
              <p className="mt-0.5 text-[11px] text-[var(--muted)]">
                Supports PPTX, DOCX, and PDF syllabus + study materials
              </p>
            </div>
            <Link to="/admin/courses" className={buttonClasses({ variant: 'outline', className: 'w-fit' })}>
              Manage courses
            </Link>
          </CardContent>
        </Card>
      </div>

      <div className="grid grid-cols-1 gap-3.5 lg:grid-cols-2">
        <Card>
          <CardContent>
            <h2 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Generation pipeline</h2>
            <DetailList
              items={[
                { label: '1 · Source extraction', value: 'PPTX, DOCX & PDF' },
                { label: '2 · Course blueprint', value: 'Chapter structure & objectives' },
                { label: '3 · Chapter generation', value: 'Lessons, MCQs & Java 21 labs' },
                { label: '4 · Coding validation', value: 'Automated Java 21 code checking' },
                { label: '5 · Review & publish', value: 'Admin approval checklist' },
              ]}
            />
          </CardContent>
        </Card>

        <Card>
          <CardContent>
            <div className="mb-3 flex items-center gap-2">
              <BookOpen className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
              <h2 className="font-display text-base font-bold text-[var(--ink)]">AI-generated courses</h2>
            </div>
            {aiCourses.length === 0 ? (
              <p className="text-[11px] text-[var(--muted)]">No AI-generated courses in the catalog yet.</p>
            ) : (
              <DetailList
                items={aiCourses.slice(0, 5).map((c) => ({
                  id: c.id,
                  label: `${c.code} · ${c.title}`,
                  value: c.latestVersionStatus ?? 'DRAFT',
                }))}
              />
            )}
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
