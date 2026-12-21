import { useState } from 'react';
import { AlertTriangle, ArrowUpRight, Check, Edit3, Sparkles } from 'lucide-react';
import {
  ArchitecturalCodeArt,
  BalancedTreeLineArt,
  SchemaWireframeArt,
} from '../components/EditorialArtwork';
import { INITIAL_AI_QUESTIONS, type FacultyAiQuestion } from '../data/conceptData';

export function FacultyScreen() {
  const [questions, setQuestions] = useState<FacultyAiQuestion[]>(INITIAL_AI_QUESTIONS);
  const pendingCount = questions.filter((q) => q.status === 'PENDING_REVIEW').length;

  const setQuestionStatus = (id: string, status: FacultyAiQuestion['status']) => {
    setQuestions((prev) => prev.map((q) => (q.id === id ? { ...q, status } : q)));
  };

  return (
    <div className="space-y-8">
      {/* Large Sand Hero: Faculty Welcome + 3 Course Visual Modules */}
      <section className="bg-sand p-6 sm:p-8">
        <div className="grid gap-6 lg:grid-cols-12 lg:items-center">
          <div className="lg:col-span-5">
            <p className="text-xs font-medium text-charcoal-muted">Welcome, Dr. Kavita Iyer</p>
            <h1 className="mt-2 font-display text-3xl font-bold tracking-[-0.03em] leading-[1.12] text-charcoal sm:text-4xl">
              {pendingCount} AI question drafts need faculty review
            </h1>
            <p className="mt-3 text-xs leading-relaxed text-charcoal-muted">
              Author chapters, review student Java 21 coding submissions, and verify AI-assisted
              assessment items before student publication.
            </p>
            <div className="mt-6 flex flex-wrap gap-2.5">
              <button
                type="button"
                className="inline-flex items-center gap-2 bg-charcoal px-4 py-2.5 text-xs font-semibold text-cream hover:bg-charcoal-ink"
              >
                <span>Create Assessment</span>
                <ArrowUpRight className="h-3.5 w-3.5" aria-hidden="true" />
              </button>
              <span className="inline-flex items-center gap-1.5 bg-mustard px-3.5 py-2.5 text-xs font-bold text-charcoal">
                {pendingCount} Awaiting Sign-Off
              </span>
            </div>
          </div>

          <div className="grid gap-3.5 sm:grid-cols-3 lg:col-span-7">
            <article className="flex flex-col justify-between bg-cream p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">CS-301</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Data Structures · 84% Mastery
                </h2>
              </div>
              <div className="mt-3">
                <BalancedTreeLineArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-mustard p-4">
              <div>
                <p className="font-mono text-xs font-semibold text-charcoal">CS-304</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug text-charcoal">
                  Database Systems · 79% Mastery
                </h2>
              </div>
              <div className="mt-3">
                <SchemaWireframeArt />
              </div>
            </article>

            <article className="flex flex-col justify-between bg-lavender p-4 text-cream">
              <div>
                <p className="font-mono text-xs font-semibold text-cream/90">CS-202</p>
                <h2 className="mt-1 font-display text-base font-bold leading-snug">
                  OOP Java 21 · 91% Mastery
                </h2>
              </div>
              <div className="mt-3">
                <ArchitecturalCodeArt />
              </div>
            </article>
          </div>
        </div>
      </section>

      {/* Below Hero Asymmetric Split */}
      <div className="grid gap-8 lg:grid-cols-12">
        {/* Left: AI-Generated Question Review Desk */}
        <section className="space-y-5 lg:col-span-8">
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div>
              <p className="inline-flex items-center gap-1.5 font-mono text-[11px] font-semibold uppercase tracking-wider text-lavender-deep">
                <Sparkles className="h-3.5 w-3.5" aria-hidden="true" />
                Mandatory Faculty Gate
              </p>
              <h2 className="mt-0.5 font-display text-2xl font-bold text-charcoal">
                AI-Generated Question Verification Queue
              </h2>
            </div>
          </div>

          {/* Explicit Mustard + Lavender Policy Banner */}
          <div className="flex items-start gap-3 border-l-4 border-lavender bg-mustard-tint p-4 text-xs text-charcoal">
            <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-charcoal" aria-hidden="true" />
            <div>
              <p className="font-bold">Faculty Approval Required Before Publication</p>
              <p className="mt-0.5 text-charcoal-muted">
                Questions drafted by the AI curriculum assistant stay hidden from students until an
                instructor explicitly approves accuracy and chapter alignment.
              </p>
            </div>
          </div>

          <div className="space-y-4">
            {questions.map((q) => (
              <article key={q.id} className="border border-sand-line bg-sand-soft p-5">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-mono text-xs font-semibold text-charcoal">
                    {q.id} · {q.courseCode} · {q.chapterLabel}
                  </span>
                  <span
                    className={`px-2.5 py-1 font-mono text-[10px] font-bold ${
                      q.status === 'PENDING_REVIEW'
                        ? 'bg-mustard text-charcoal'
                        : q.status === 'APPROVED'
                          ? 'bg-lavender text-cream'
                          : 'border border-terracotta-border bg-terracotta-tint text-terracotta'
                    }`}
                  >
                    {q.status === 'PENDING_REVIEW'
                      ? 'PENDING FACULTY REVIEW'
                      : q.status === 'APPROVED'
                        ? 'APPROVED & PUBLISHED'
                        : 'REVISION REQUESTED'}
                  </span>
                </div>

                <p className="mt-3 text-sm font-semibold leading-relaxed text-charcoal">
                  {q.prompt}
                </p>
                <p className="mt-1.5 text-xs text-charcoal-muted">Assessment note: {q.rationale}</p>

                <div className="mt-4 flex flex-wrap gap-2.5">
                  <button
                    type="button"
                    onClick={() => setQuestionStatus(q.id, 'APPROVED')}
                    className="inline-flex items-center gap-1.5 bg-charcoal px-3.5 py-2 text-xs font-semibold text-cream hover:bg-charcoal-ink"
                  >
                    <Check className="h-3.5 w-3.5" aria-hidden="true" />
                    Approve &amp; Publish
                  </button>
                  <button
                    type="button"
                    onClick={() => setQuestionStatus(q.id, 'REVISION_NEEDED')}
                    className="inline-flex items-center gap-1.5 border border-sand-strong bg-cream px-3.5 py-2 text-xs font-semibold text-charcoal hover:bg-sand"
                  >
                    <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />
                    Request Revision
                  </button>
                </div>
              </article>
            ))}
          </div>
        </section>

        {/* Right Contextual Rail: Submissions & Cohort Velocity */}
        <aside className="space-y-5 lg:col-span-4 lg:border-l lg:border-sand-line lg:pl-7">
          <div className="flex items-center justify-between">
            <h2 className="font-display text-xl font-bold text-charcoal">Recent Submissions</h2>
            <span className="text-xs font-medium text-charcoal-muted">Cohort Feed</span>
          </div>

          <div className="space-y-3">
            {[
              {
                student: 'Ananya Sharma',
                assessment: 'CS-301 · Ch. 3 Quiz',
                score: '88% Passed',
                dot: 'bg-lavender',
              },
              {
                student: 'Vikramaditya Rao',
                assessment: 'CS-301 · Ch. 3 Java AVL Lab',
                score: '55/100 · Hidden Case Fail',
                dot: 'bg-terracotta',
              },
              {
                student: 'Neha Kulkarni',
                assessment: 'CS-304 · Ch. 2 SQL Schema Lab',
                score: '100/100 Passed',
                dot: 'bg-mustard',
              },
            ].map((sub) => (
              <div key={sub.student} className="bg-sand p-4">
                <p className="font-display text-sm font-bold text-charcoal">{sub.student}</p>
                <p className="mt-0.5 text-xs text-charcoal-muted">{sub.assessment}</p>
                <span className="mt-2.5 inline-flex items-center gap-1.5 bg-cream px-2.5 py-1 font-mono text-[11px] font-semibold text-charcoal">
                  <span className={`h-2 w-2 rounded-full ${sub.dot}`} aria-hidden="true" />
                  {sub.score}
                </span>
              </div>
            ))}
          </div>
        </aside>
      </div>
    </div>
  );
}