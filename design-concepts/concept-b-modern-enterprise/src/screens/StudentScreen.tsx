import { ArrowRight, CheckCircle2, Clock, TrendingUp } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

export function StudentScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded border border-steel bg-surface px-4 py-3">
        <div>
          <h1 className="text-base font-bold text-ink">
            Student Academic Operations — Ananya Sharma (B.Tech CSE)
          </h1>
          <p className="text-xs text-inkSub">
            Track dual-gate chapter clearances, pending coding evaluations, and graded transcripts.
          </p>
        </div>
        <button
          type="button"
          onClick={() => onNavigate('workspace')}
          className="inline-flex items-center gap-1.5 rounded bg-enterprise-700 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-enterprise-800"
        >
          Resume Next Action: CS-301 Ch. 3 Lab
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>

      {/* Course Operations Matrix Table */}
      <section className="rounded border border-steel bg-surface">
        <div className="flex items-center justify-between border-b border-steel px-4 py-2.5">
          <h2 className="text-xs font-bold uppercase tracking-wider text-ink">
            Enrolled Course &amp; Gate Status Matrix
          </h2>
          <span className="font-mono text-[11px] text-inkMuted">3 Active Enrollments</span>
        </div>
        <div className="overflow-x-auto">
          <table className="min-w-full divide-y divide-steel text-left text-xs">
            <thead className="bg-mist font-mono text-[10px] uppercase text-inkSub">
              <tr>
                <th className="px-4 py-2.5">Course</th>
                <th className="px-4 py-2.5">Current Chapter</th>
                <th className="px-4 py-2.5">Quiz Gate</th>
                <th className="px-4 py-2.5">Coding Gate</th>
                <th className="px-4 py-2.5">Completion</th>
                <th className="px-4 py-2.5 text-right">Next Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-steel/70">
              {[
                {
                  code: 'CS-301',
                  name: 'Data Structures and Algorithms',
                  chapter: 'Ch 3 · Balanced AVL Trees',
                  quiz: 'PASSED (88%)',
                  quizOk: true,
                  coding: 'PENDING',
                  codingOk: false,
                  pct: '2/5 Chapters',
                  cta: 'Submit AVL Lab',
                },
                {
                  code: 'CS-304',
                  name: 'Database Management Systems',
                  chapter: 'Ch 4 · BCNF & Locking',
                  chapterSub: 'Due Dec 06',
                  quiz: 'DUE DEC 06',
                  quizOk: false,
                  coding: 'LOCKED',
                  codingOk: false,
                  pct: '3/5 Chapters',
                  cta: 'Take Ch 4 Quiz',
                },
                {
                  code: 'CS-202',
                  name: 'Object-Oriented Programming',
                  chapter: 'Ch 5 · Executor Pools',
                  quiz: 'PASSED (94%)',
                  quizOk: true,
                  coding: 'PASSED (100/100)',
                  codingOk: true,
                  pct: '5/6 Chapters',
                  cta: 'Open Ch 6',
                },
              ].map((c) => (
                <tr key={c.code} className="hover:bg-tint/40">
                  <td className="px-4 py-3">
                    <p className="font-mono text-[11px] font-bold text-enterprise-700">{c.code}</p>
                    <p className="font-semibold text-ink">{c.name}</p>
                  </td>
                  <td className="px-4 py-3 text-inkSub">{c.chapter}</td>
                  <td className="px-4 py-3">
                    <span
                      className={`inline-flex items-center gap-1 font-mono text-[11px] font-semibold ${
                        c.quizOk ? 'text-tealOps-700' : 'text-amber-800'
                      }`}
                    >
                      {c.quizOk ? <CheckCircle2 className="h-3.5 w-3.5" /> : <Clock className="h-3.5 w-3.5" />}
                      {c.quiz}
                    </span>
                  </td>
                  <td className="px-4 py-3">
                    <span
                      className={`font-mono text-[11px] font-semibold ${
                        c.codingOk ? 'text-tealOps-700' : 'text-red-700'
                      }`}
                    >
                      {c.coding}
                    </span>
                  </td>
                  <td className="px-4 py-3 font-mono text-[11px] text-ink tabular-nums">{c.pct}</td>
                  <td className="px-4 py-3 text-right">
                    <button
                      type="button"
                      onClick={() => onNavigate('workspace')}
                      className="rounded border border-enterprise-600 bg-enterprise-50 px-2.5 py-1 text-[11px] font-semibold text-enterprise-700 hover:bg-enterprise-700 hover:text-white"
                    >
                      {c.cta}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      {/* Bottom Split: SVG Assessment Trendline + Deadlines & Recent Transcript */}
      <div className="grid gap-4 lg:grid-cols-12">
        <section className="rounded border border-steel bg-surface p-4 lg:col-span-7">
          <div className="flex items-center justify-between border-b border-steel pb-2">
            <h2 className="inline-flex items-center gap-1.5 text-xs font-bold uppercase tracking-wider text-ink">
              <TrendingUp className="h-3.5 w-3.5 text-enterprise-700" aria-hidden="true" />
              Assessment Score Trendline (Last 6 Verified Evaluations)
            </h2>
            <span className="font-mono text-[11px] font-semibold text-tealOps-700">Avg: 91.5%</span>
          </div>
          <svg
            viewBox="0 0 440 120"
            role="img"
            aria-label="Assessment score trendline chart"
            className="mt-3 w-full"
          >
            <line x1="25" y1="20" x2="420" y2="20" stroke="#EAEEF3" />
            <line x1="25" y1="55" x2="420" y2="55" stroke="#EAEEF3" />
            <line x1="25" y1="90" x2="420" y2="90" stroke="#EAEEF3" />
            <polyline
              fill="none"
              stroke="#1D4ED8"
              strokeWidth="2.5"
              points="40,42 115,35 190,48 265,28 340,22 410,30"
            />
            {[
              [40, 42, '85%'],
              [115, 35, '90%'],
              [190, 48, '81%'],
              [265, 28, '94%'],
              [340, 22, '100%'],
              [410, 30, '88%'],
            ].map(([cx, cy, lbl], i) => (
              <g key={i}>
                <circle cx={Number(cx)} cy={Number(cy)} r="4" fill="#0F766E" />
                <text
                  x={Number(cx)}
                  y={Number(cy) - 8}
                  textAnchor="middle"
                  fontSize="9"
                  fill="#0F172A"
                  fontFamily="IBM Plex Mono, monospace"
                >
                  {lbl}
                </text>
              </g>
            ))}
          </svg>
        </section>

        <section className="rounded border border-steel bg-surface p-4 lg:col-span-5">
          <h2 className="border-b border-steel pb-2 text-xs font-bold uppercase tracking-wider text-ink">
            Upcoming Activity &amp; Recent Submissions
          </h2>
          <ul className="mt-3 divide-y divide-steel/70 text-xs">
            <li className="flex justify-between py-2">
              <span className="font-medium text-ink">CS-301 Ch 3 AVL Lab (Required to unlock Ch 4)</span>
              <span className="font-mono text-amber-800">Due Tomorrow</span>
            </li>
            <li className="flex justify-between py-2">
              <span className="font-medium text-ink">CS-301 Ch 3 MCQ Quiz</span>
              <span className="font-mono text-tealOps-700">PASSED · 88%</span>
            </li>
            <li className="flex justify-between py-2">
              <span className="font-medium text-ink">CS-202 Ch 5 Executor Lab</span>
              <span className="font-mono text-tealOps-700">PASSED · 100/100</span>
            </li>
          </ul>
        </section>
      </div>
    </div>
  );
}