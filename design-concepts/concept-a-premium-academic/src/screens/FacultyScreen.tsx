import { useState } from 'react';
import { AlertTriangle, Check, Edit3, FileCheck2, Sparkles } from 'lucide-react';
import { COURSE_CATALOG, INITIAL_AI_QUESTIONS, type AiDraftQuestion } from '../data/demoData';

export function FacultyScreen() {
  const [questions, setQuestions] = useState<AiDraftQuestion[]>(INITIAL_AI_QUESTIONS);
  const pendingCount = questions.filter((q) => q.status === 'PENDING_REVIEW').length;

  const updateQuestionStatus = (id: string, status: AiDraftQuestion['status']) => {
    setQuestions((prev) => prev.map((q) => (q.id === id ? { ...q, status } : q)));
  };

  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b-2 border-oxford-900 pb-5">
        <div>
          <p className="font-mono text-[11px] uppercase tracking-[0.08em] text-crimson-700">
            Faculty Chair · Department of Computer Science
          </p>
          <h1 className="mt-1 font-serif text-3xl font-bold tracking-tight text-oxford-900">
            Curriculum &amp; Assessment Stewardship
          </h1>
        </div>
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-sm bg-oxford-900 px-4 py-2 text-xs font-semibold text-ivory hover:bg-oxford-800"
          >
            + Author New Chapter
          </button>
          <button
            type="button"
            className="inline-flex items-center gap-2 rounded-sm border border-ruleDark bg-paper px-4 py-2 text-xs font-semibold text-charcoal hover:bg-parchment"
          >
            <FileCheck2 className="h-3.5 w-3.5 text-crimson-700" aria-hidden="true" />
            {pendingCount} Questions Awaiting Sign-Off
          </button>
        </div>
      </div>

      <div className="grid gap-8 lg:grid-cols-12">
        {/* Left: Course & Chapter Portfolio + Student Cohort Performance */}
        <section className="space-y-6 lg:col-span-7">
          <div>
            <h2 className="border-b border-rule pb-2 font-serif text-xl font-semibold text-oxford-900">
              Active Course Folios &amp; Completion Rates
            </h2>
            <div className="mt-4 divide-y divide-rule border border-rule bg-paper">
              {COURSE_CATALOG.map((course) => (
                <article key={course.code} className="p-5">
                  <div className="flex flex-wrap items-baseline justify-between gap-2">
                    <div>
                      <span className="font-mono text-xs font-semibold text-crimson-700">
                        {course.code}
                      </span>
                      <h3 className="font-serif text-lg font-bold text-oxford-900">{course.title}</h3>
                    </div>
                    <span className="font-mono text-xs text-graphite tabular-nums">
                      {course.enrolled} Students · {course.chapters} Chapters
                    </span>
                  </div>

                  {/* Minimal Editorial Ink Bar Visualization */}
                  <div className="mt-3">
                    <div className="flex justify-between text-xs text-graphite">
                      <span>Dual-Gate Cohort Mastery</span>
                      <span className="font-mono font-semibold text-oxford-900 tabular-nums">
                        {course.passRate}%
                      </span>
                    </div>
                    <div className="mt-1.5 h-1.5 w-full bg-parchment">
                      <div
                        className="h-full bg-oxford-900"
                        style={{ width: `${course.passRate}%` }}
                      />
                    </div>
                  </div>
                </article>
              ))}
            </div>
          </div>

          <div>
            <h2 className="border-b border-rule pb-2 font-serif text-xl font-semibold text-oxford-900">
              Recent Student Submissions
            </h2>
            <div className="mt-4 overflow-x-auto border border-rule bg-paper">
              <table className="min-w-full divide-y divide-rule text-left text-xs">
                <thead className="bg-parchment/70 font-mono text-[10px] uppercase tracking-wider text-graphite">
                  <tr>
                    <th className="px-4 py-2.5">Student</th>
                    <th className="px-4 py-2.5">Assessment</th>
                    <th className="px-4 py-2.5">Outcome</th>
                    <th className="px-4 py-2.5 text-right">Score</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-rule/70">
                  <tr>
                    <td className="px-4 py-3 font-semibold">Ananya Sharma</td>
                    <td className="px-4 py-3 text-graphite">CS-301 · Ch. III MCQ Quiz</td>
                    <td className="px-4 py-3 font-mono text-sage-700">PASSED</td>
                    <td className="px-4 py-3 text-right font-mono tabular-nums">88%</td>
                  </tr>
                  <tr>
                    <td className="px-4 py-3 font-semibold">Vikramaditya Rao</td>
                    <td className="px-4 py-3 text-graphite">CS-301 · Ch. III AVL Lab (Main.java)</td>
                    <td className="px-4 py-3 font-mono text-crimson-700">WRONG_ANSWER (Hidden 2/3)</td>
                    <td className="px-4 py-3 text-right font-mono tabular-nums">55/100</td>
                  </tr>
                  <tr>
                    <td className="px-4 py-3 font-semibold">Neha Kulkarni</td>
                    <td className="px-4 py-3 text-graphite">CS-304 · Ch. II Normalization Lab</td>
                    <td className="px-4 py-3 font-mono text-sage-700">PASSED</td>
                    <td className="px-4 py-3 text-right font-mono tabular-nums">100/100</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </div>
        </section>

        {/* Right: AI Question Review Desk */}
        <aside className="space-y-4 lg:col-span-5 lg:border-l lg:border-rule lg:pl-7">
          <div className="flex items-start justify-between gap-3 border-b border-rule pb-3">
            <div>
              <span className="inline-flex items-center gap-1 font-mono text-[10px] font-semibold uppercase tracking-wider text-crimson-700">
                <Sparkles className="h-3 w-3" aria-hidden="true" />
                AI-Assisted Draft Queue
              </span>
              <h2 className="mt-0.5 font-serif text-xl font-semibold text-oxford-900">
                Mandatory Faculty Proofing Desk
              </h2>
            </div>
          </div>

          <div className="border border-crimson-200 bg-crimson-50 p-3.5 text-xs text-crimson-800">
            <p className="flex items-center gap-2 font-semibold">
              <AlertTriangle className="h-4 w-4 shrink-0" aria-hidden="true" />
              Faculty Review Required Before Publication
            </p>
            <p className="mt-1 leading-relaxed">
              Students never see AI-generated items until a course instructor approves accuracy,
              rubric weighting, and edge cases.
            </p>
          </div>

          <div className="space-y-4">
            {questions.map((q) => (
              <article key={q.id} className="border border-rule bg-paper p-4">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className="font-mono text-[11px] font-semibold text-oxford-900">
                    {q.id} · {q.courseCode} · {q.chapterTitle}
                  </span>
                  <span
                    className={`rounded-sm border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                      q.status === 'PENDING_REVIEW'
                        ? 'border-ochre-200 bg-ochre-50 text-ochre-700'
                        : q.status === 'APPROVED'
                          ? 'border-sage-200 bg-sage-50 text-sage-700'
                          : 'border-crimson-200 bg-crimson-50 text-crimson-800'
                    }`}
                  >
                    {q.status === 'PENDING_REVIEW'
                      ? 'REVIEW REQUIRED'
                      : q.status === 'APPROVED'
                        ? 'PUBLISHED BY FACULTY'
                        : 'REVISION REQUESTED'}
                  </span>
                </div>

                <p className="mt-2.5 font-serif text-sm leading-relaxed text-charcoal">{q.prompt}</p>
                <p className="mt-2 font-mono text-[10px] text-ash">
                  {q.modelSource} · {q.createdAt}
                </p>

                <div className="mt-3 flex flex-wrap gap-2 border-t border-rule pt-3">
                  <button
                    type="button"
                    onClick={() => updateQuestionStatus(q.id, 'APPROVED')}
                    className="inline-flex items-center gap-1 rounded-sm bg-oxford-900 px-3 py-1.5 text-xs font-semibold text-ivory hover:bg-oxford-800"
                  >
                    <Check className="h-3.5 w-3.5" aria-hidden="true" />
                    Approve for Publication
                  </button>
                  <button
                    type="button"
                    onClick={() => updateQuestionStatus(q.id, 'REVISION_REQUESTED')}
                    className="inline-flex items-center gap-1 rounded-sm border border-ruleDark bg-ivory px-3 py-1.5 text-xs font-semibold text-charcoal hover:bg-parchment"
                  >
                    <Edit3 className="h-3.5 w-3.5" aria-hidden="true" />
                    Request Revision
                  </button>
                </div>
              </article>
            ))}
          </div>
        </aside>
      </div>
    </div>
  );
}