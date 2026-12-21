import { useState } from 'react';
import { AlertTriangle, CheckCircle2, FilePlus2, RotateCcw, Sparkles } from 'lucide-react';
import { AI_MODERATION_QUEUE, DEPT_METRICS, type AiModerationItem } from '../data/demoData';

export function FacultyScreen() {
  const [queue, setQueue] = useState<AiModerationItem[]>(AI_MODERATION_QUEUE);
  const pendingCount = queue.filter((i) => i.status === 'UNVERIFIED_DRAFT').length;

  const setStatus = (id: string, status: AiModerationItem['status']) => {
    setQueue((prev) => prev.map((item) => (item.id === id ? { ...item, status } : item)));
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded border border-steel bg-surface px-4 py-3">
        <div>
          <h1 className="text-base font-bold text-ink">
            Faculty Assessment Studio &amp; AI Question Moderation
          </h1>
          <p className="text-xs text-inkSub">
            Manage courses, chapter gates, AI question drafts, and cohort evaluation metrics.
          </p>
        </div>
        <div className="flex gap-2">
          <button
            type="button"
            className="inline-flex items-center gap-1.5 rounded bg-enterprise-700 px-3 py-1.5 text-xs font-semibold text-white hover:bg-enterprise-800"
          >
            <FilePlus2 className="h-3.5 w-3.5" aria-hidden="true" />
            New Assessment
          </button>
          <span className="inline-flex items-center gap-1.5 rounded border border-amber-300 bg-amber-50 px-3 py-1.5 font-mono text-[11px] font-semibold text-amber-900">
            <AlertTriangle className="h-3.5 w-3.5" aria-hidden="true" />
            {pendingCount} AI Drafts Require Sign-Off
          </span>
        </div>
      </div>

      {/* Top Split: Course & Chapter Table + Student Cohort Score Histogram */}
      <div className="grid gap-4 lg:grid-cols-12">
        <section className="rounded border border-steel bg-surface p-4 lg:col-span-7">
          <h2 className="border-b border-steel pb-2 text-xs font-bold uppercase tracking-wider text-ink">
            Course &amp; Chapter Control Matrix
          </h2>
          <div className="mt-3 overflow-x-auto">
            <table className="min-w-full divide-y divide-steel text-left text-xs">
              <thead className="bg-mist font-mono text-[10px] uppercase text-inkSub">
                <tr>
                  <th className="px-3 py-2">Course</th>
                  <th className="px-3 py-2">Cohort Size</th>
                  <th className="px-3 py-2">Pass Rate</th>
                  <th className="px-3 py-2">Pending Labs</th>
                  <th className="px-3 py-2 text-right">Action</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-steel/70">
                {DEPT_METRICS.slice(0, 3).map((c) => (
                  <tr key={c.dept} className="hover:bg-tint/40">
                    <td className="px-3 py-2.5 font-semibold text-ink">{c.dept}</td>
                    <td className="px-3 py-2.5 font-mono tabular-nums">{c.enrolled}</td>
                    <td className="px-3 py-2.5 font-mono font-semibold text-tealOps-700 tabular-nums">
                      {c.passedRate}%
                    </td>
                    <td className="px-3 py-2.5 font-mono tabular-nums">{c.activeRuns} Queued</td>
                    <td className="px-3 py-2.5 text-right">
                      <button
                        type="button"
                        className="font-semibold text-enterprise-700 hover:underline"
                      >
                        Manage Chapters
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>

          {/* Cohort Submissions */}
          <h3 className="mt-5 border-b border-steel pb-1.5 text-xs font-bold uppercase tracking-wider text-ink">
            Recent Student Submissions
          </h3>
          <div className="mt-2 divide-y divide-steel/70 text-xs">
            {[
              { student: 'Ananya Sharma', lab: 'CS-301 · Ch. 3 Quiz', result: 'PASSED · 88%', tone: 'text-tealOps-700' },
              { student: 'Vikramaditya Rao', lab: 'CS-301 · Ch. 3 AVL Java Lab', result: 'FAILED · 55/100', tone: 'text-red-700' },
              { student: 'Neha Kulkarni', lab: 'CS-304 · Ch. 2 Schema Lab', result: 'PASSED · 100/100', tone: 'text-tealOps-700' },
            ].map((s) => (
              <div key={s.student} className="flex items-center justify-between py-2">
                <div>
                  <span className="font-semibold text-ink">{s.student}</span>
                  <span className="ml-2 font-mono text-[11px] text-inkMuted">{s.lab}</span>
                </div>
                <span className={`font-mono font-semibold ${s.tone}`}>{s.result}</span>
              </div>
            ))}
          </div>
        </section>

        {/* AI Moderation Queue */}
        <section className="rounded border border-steel bg-surface p-4 lg:col-span-5">
          <div className="flex items-center justify-between border-b border-steel pb-2">
            <h2 className="inline-flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-ink">
              <Sparkles className="h-3.5 w-3.5 text-enterprise-700" aria-hidden="true" />
              AI-Generated Question Review Queue
            </h2>
            <span className="font-mono text-[10px] text-amber-800">Mandatory QA</span>
          </div>

          <div className="mt-3 rounded border border-amber-300 bg-amber-50 p-2.5 text-[11px] text-amber-900">
            <strong>Policy Gate:</strong> AI drafts remain blocked from student assessments until
            explicitly approved by course faculty.
          </div>

          <div className="mt-3 space-y-3">
            {queue.map((item) => (
              <article key={item.id} className="rounded border border-steel bg-mist/60 p-3">
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-[11px] font-bold text-ink">
                    {item.id} · {item.course} · {item.chapter}
                  </span>
                  <span
                    className={`rounded border px-2 py-0.5 font-mono text-[10px] font-semibold ${
                      item.status === 'UNVERIFIED_DRAFT'
                        ? 'border-amber-300 bg-amber-50 text-amber-900'
                        : item.status === 'APPROVED'
                          ? 'border-tealOps-200 bg-tealOps-50 text-tealOps-700'
                          : 'border-red-200 bg-red-50 text-red-700'
                    }`}
                  >
                    {item.status}
                  </span>
                </div>
                <p className="mt-1.5 text-xs leading-relaxed text-ink">{item.question}</p>
                <div className="mt-2.5 flex flex-wrap gap-2">
                  <button
                    type="button"
                    onClick={() => setStatus(item.id, 'APPROVED')}
                    className="inline-flex items-center gap-1 rounded bg-enterprise-700 px-2.5 py-1 text-[11px] font-semibold text-white hover:bg-enterprise-800"
                  >
                    <CheckCircle2 className="h-3 w-3" aria-hidden="true" />
                    Approve &amp; Publish
                  </button>
                  <button
                    type="button"
                    onClick={() => setStatus(item.id, 'RETURNED')}
                    className="inline-flex items-center gap-1 rounded border border-steelStrong bg-surface px-2.5 py-1 text-[11px] font-semibold text-inkSub hover:bg-tint"
                  >
                    <RotateCcw className="h-3 w-3" aria-hidden="true" />
                    Return Draft
                  </button>
                </div>
              </article>
            ))}
          </div>
        </section>
      </div>
    </div>
  );
}