import { useEffect } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { ArrowRight, BookOpen } from 'lucide-react';
import {
  buttonClasses,
  Card,
  CardContent,
  DetailList,
  EmptyState,
  ErrorState,
  LoadingState,
  PageHeader,
  ProgressRow,
  StatusPill,
} from '../../components/ui';
import { studentLearningService } from '../../services/studentLearningService';

export function StudentLearningRedirectPage() {
  useEffect(() => {
    document.title = 'Learning Workspace | LearnForge';
  }, []);

  const offeringsQuery = useQuery({
    queryKey: ['student', 'offerings'],
    queryFn: () => studentLearningService.listOfferings(),
  });

  const offerings = offeringsQuery.data ?? [];
  const active = offerings.find((o) => o.accessibleForLearning) ?? offerings[0];

  const workspaceQuery = useQuery({
    queryKey: ['student', 'workspace', active?.offeringId],
    enabled: Boolean(active?.offeringId),
    queryFn: () => studentLearningService.getWorkspace(active!.offeringId),
  });

  if (offeringsQuery.isLoading || (active && workspaceQuery.isLoading)) {
    return <LoadingState label="Loading your learning workspace..." rows={5} />;
  }

  if (offeringsQuery.isError) {
    return <ErrorState message="Unable to load your enrolled courses." />;
  }

  if (!active) {
    return (
      <div className="space-y-5">
        <PageHeader title="Learning Workspace" description="Lessons, resources and course content" />
        <EmptyState
          title="No enrolled courses yet"
          description="Once you are enrolled in a course offering, your chapters and lessons will appear here."
          action={
            <Link to="/student/courses" className={buttonClasses({ variant: 'primary' })}>
              View My Courses
            </Link>
          }
        />
      </div>
    );
  }

  const ws = workspaceQuery.data;
  const chapters = ws?.chapters ?? [];
  const unlockedCount = chapters.filter((c) => c.unlocked).length;
  const pct = chapters.length > 0 ? Math.round((unlockedCount / chapters.length) * 100) : 0;
  const nextChapter = chapters.find((c) => c.unlocked) ?? chapters[0];

  return (
    <div className="space-y-5">
      <PageHeader
        title="Learning Workspace"
        description="Lessons, resources and course content"
        actions={
          <Link to={`/student/offerings/${active.offeringId}`} className={buttonClasses({ variant: 'primary' })}>
            <span>Open Full Course Workspace</span>
            <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
          </Link>
        }
      />

      <Card>
        <CardContent className="flex flex-col gap-5 sm:flex-row sm:items-center">
          <div className="flex h-[110px] w-[145px] shrink-0 flex-col items-center justify-center rounded-[12px] bg-gradient-to-br from-[#25213f] to-[#7657d9] p-3 text-center text-white">
            <span className="font-display text-lg font-bold">{active.courseCode ?? 'COURSE'}</span>
            <span className="mt-0.5 text-[10px] opacity-85">{active.academicTerm || 'Active Term'}</span>
          </div>
          <div className="min-w-0 flex-1">
            <StatusPill label={active.accessibleForLearning ? 'In progress' : active.offeringStatus} tone="success" />
            <h2 className="mt-2 font-display text-2xl font-bold text-[var(--ink)]">{active.offeringTitle}</h2>
            <p className="mt-1 text-xs text-[var(--muted)]">
              {chapters.length} chapter(s) · {unlockedCount} unlocked
            </p>
            <ProgressRow label="Course progress" valueText={`${pct}% complete`} percent={pct} />
          </div>
        </CardContent>
      </Card>

      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card>
          <CardContent>
            <h3 className="mb-3 font-display text-base font-bold text-[var(--ink)]">Course contents</h3>
            {chapters.length === 0 ? (
              <p className="text-xs text-[var(--muted)]">No chapters available yet.</p>
            ) : (
              <DetailList
                items={chapters.map((ch) => ({
                  id: ch.chapterId,
                  label: `${String(ch.chapterOrder).padStart(2, '0')} · ${ch.title}`,
                  value: ch.unlocked ? 'Unlocked' : 'Locked',
                }))}
              />
            )}
          </CardContent>
        </Card>

        <Card>
          <CardContent className="flex h-full flex-col justify-between gap-4">
            <div>
              <div className="flex items-center gap-2">
                <BookOpen className="h-4 w-4 text-[var(--purple)]" aria-hidden="true" />
                <h3 className="font-display text-base font-bold text-[var(--ink)]">Your next chapter</h3>
              </div>
              {nextChapter ? (
                <>
                  <p className="mt-3 text-sm font-semibold text-[var(--ink)]">
                    Chapter {nextChapter.chapterOrder}: {nextChapter.title}
                  </p>
                  <p className="mt-1 text-xs text-[var(--muted)]">
                    {nextChapter.summary || 'Continue reading lessons and completing chapter assessments.'}
                  </p>
                </>
              ) : (
                <p className="mt-2 text-xs text-[var(--muted)]">All chapters are ready to review.</p>
              )}
            </div>
            <Link
              to={`/student/offerings/${active.offeringId}`}
              className={buttonClasses({ variant: 'primary', className: 'w-fit' })}
            >
              Continue lesson →
            </Link>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
