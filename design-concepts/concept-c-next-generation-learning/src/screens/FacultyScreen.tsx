import { useState } from 'react';
import { AlertTriangle, Check, Pause, Plus, Sparkles } from 'lucide-react';
import { LEARNING_AI_QUEUE, PATHWAY_COURSES, type LearningAiItem } from '../data/demoData';

export function FacultyScreen() {
  const [aiItems, setAiItems] = useState<LearningAiItem[]>(LEARNING_AI_QUEUE);

  const updateItem = (id: string, status: LearningAiItem['status']) => {
    setAiItems((prev) => prev.map((it) => (it.id === id ? { ...it, status } : it)));
  };

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="font-display text-2xl font-bold tracking-tight text-graphite">
            Faculty Course &amp; Question Studio
          </h1>
          <p className="mt-0.5 text-sm text-slateText">
            Manage interactive chapter pathways, approve AI question drafts, and inspect cohort progress.
          </p>
        </div>
        <button
          type="button"
          className="inline-flex items-center gap-2 rounded-xl bg-iris-600 px-4 py-2 text-xs font-semibold text-white hover:bg-iris-700"
        >
          <Plus className="h-4 w-4" aria-hidden="true" />
          Create Chapter Milestone
        </button>
      </div>

      {/* Course Pathway Cards with Visual Milestone Dots */}
      <section className="grid gap-4 md:grid-cols-3">
        {PATHWAY_COURSES.map((course) => (
          <article key={course.code} className="rounded-2xl border border-stroke bg-surface p-5">
            <div className="flex items-center justify-between">
              <span className="rounded-lg bg-iris-50 px-2.5 py-1 font-mono text-xs font-semibold text-iris-700">
                {course.code}
              </span>
              <span className="font-mono text-xs font-bold text-mint-700 tabular-nums">
                {course.percentComplete}% Avg Mastery
              </span>
            </div>
            <h2 className="mt-3 font-display text-base font-bold text-graphite">{course.title}</h2>
            <p className="mt-1 text-xs text-slateText">Active Milestone: {course.currentChapter}</p>

            {/* Visual Milestone Dots */}
            <div className="mt-4 flex items-center gap-2">
              {course.chapters.map((state, idx) => (
                <div
                  key={idx}
                  className={`h-2.5 flex-1 rounded-full ${
                    state === 'DONE'
                      ? 'bg-mint-600'
                      : state === 'ACTIVE'
                        ? 'bg-iris-600'
                        : 'bg-wash'
                  }`}
                />
              ))}
            </div>
          </article>
        ))}
      </section>

      <div className="grid gap-6 lg:grid-cols-12">
        {/* AI Question Verification Studio */}
        <section className="space-y-4 rounded-2xl border border-stroke bg-surface p-5 lg:col-span-7">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 className="inline-flex items-center gap-2 font-display text-lg font-bold text-graphite">
              <Sparkles className="h-4 w-4 text-iris-600" aria-hidden="true" />
              AI Question Draft Review
            </h2>
            <span className="inline-flex items-center gap-1.5 rounded-full border border-amberPulse-200 bg-amberPulse-50 px-3 py-1 text-[11px] font-semibold text-amberPulse-700">
              <AlertTriangle className="h-3.5 w-3.5" aria-hidden="true" />
              Faculty Approval Required Before Publish
            </span>
          </div>

          <div className="space-y-4">
            {aiItems.map((q) => (
              <div key={q.id} className="rounded-xl border border-stroke bg-alabaster p-4">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-xs font-semibold text-iris-700">
                    {q.id} · {q.course} · {q.chapter}
                  </span>
                  <span
                    className={`rounded-full border px-2.5 py-0.5 font-mono text-[10px] font-semibold ${
                      q.status === 'PENDING_FACULTY_REVIEW'
                        ? 'border-amberPulse-200 bg-amberPulse-50 text-amberPulse-700'
                        : q.status === 'PUBLISHED'
                          ? 'border-mint-200 bg-mint-50 text-mint-700'
                          : 'border-stroke bg-wash text-slateText'
                    }`}
                  >
                    {q.status === 'PENDING_FACULTY_REVIEW' ? 'REQUIRES VERIFICATION' : q.status}
                  </span>
                </div>

                <p className="mt-2.5 text-sm font-semibold text-graphite">{q.question}</p>
                <ul className="mt-2.5 space-y-1 text-xs">
                  {q.options.map((opt, idx) => (
                    <li
                      key={opt}
                      className={`rounded-lg border px-3 py-1.5 ${
                        idx === q.correctIdx
                          ? 'border-mint-200 bg-mint-50 font-semibold text-mint-700'
                          : 'border-stroke bg-surface text-slateText'
                      }`}
                    >
                      {idx === q.correctIdx ? 'Suggested Answer: ' : ''}
                      {opt}
                    </li>
                  ))}
                </ul>

                <div className="mt-3 flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={() => updateItem(q.id, 'PUBLISHED')}
                    className="inline-flex items-center gap-1 rounded-lg bg-iris-600 px-3 py-1.5 text-xs font-semibold text-white hover:bg-iris-700"
                  >
                    <Check className="h-3.5 w-3.5" aria-hidden="true" />
                    Approve &amp; Publish to Chapter
                  </button>
                  <button
                    type="button"
                    onClick={() => updateItem(q.id, 'HELD')}
                    className="inline-flex items-center gap-1 rounded-lg border border-strokeStrong bg-surface px-3 py-1.5 text-xs font-semibold text-slateText hover:bg-wash"
                  >
                    <Pause className="h-3.5 w-3.5" aria-hidden="true" />
                    Hold for Revision
                  </button>
                </div>
              </div>
            ))}
          </div>
        </section>

        {/* Cohort Submissions */}
        <section className="rounded-2xl border border-stroke bg-surface p-5 lg:col-span-5">
          <h2 className="font-display text-lg font-bold text-graphite">Recent Cohort Submissions</h2>
          <div className="mt-4 space-y-3">
            {[
              { name: 'Ananya Sharma', detail: 'CS-301 · Ch 3 Quiz', badge: 'PASSED 88%', ok: true },
              { name: 'Vikramaditya Rao', detail: 'CS-301 · Ch 3 AVL Lab', badge: 'WRONG_ANSWER 55/100', ok: false },
              { name: 'Neha Kulkarni', detail: 'CS-304 · Ch 2 Schema Lab', badge: 'PASSED 100/100', ok: true },
            ].map((sub) => (
              <div
                key={sub.name}
                className="flex items-center justify-between rounded-xl border border-stroke bg-alabaster p-3.5 text-xs"
              >
                <div>
                  <p className="font-semibold text-graphite">{sub.name}</p>
                  <p className="text-slateText">{sub.detail}</p>
                </div>
                <span
                  className={`rounded-full border px-2.5 py-0.5 font-mono text-[10px] font-semibold ${
                    sub.ok
                      ? 'border-mint-200 bg-mint-50 text-mint-700'
                      : 'border-red-200 bg-red-50 text-red-700'
                  }`}
                >
                  {sub.badge}
                </span>
              </div>
            ))}
          </div>
        </section>
      </div>
    </div>
  );
}