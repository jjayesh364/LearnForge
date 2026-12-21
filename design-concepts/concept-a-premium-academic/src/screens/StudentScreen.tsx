import { ArrowRight, CheckCircle2, Clock, Code2, FileText } from 'lucide-react';
import type { ScreenKey } from '../data/demoData';

export function StudentScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4 border-b-2 border-oxford-900 pb-5">
        <div>
          <p className="font-mono text-[11px] uppercase tracking-[0.08em] text-crimson-700">
            Student Transcript &amp; Study Folio · B.Tech CSE Sem V
          </p>
          <h1 className="mt-1 font-serif text-3xl font-bold tracking-tight text-oxford-900">
            Welcome back, Ananya Sharma
          </h1>
        </div>
        <button
          type="button"
          onClick={() => onNavigate('workspace')}
          className="inline-flex items-center gap-2 rounded-sm bg-oxford-900 px-4 py-2.5 text-xs font-semibold text-ivory hover:bg-oxford-800"
        >
          Resume CS-301 · Chapter III
          <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
        </button>
      </div>

      {/* Primary Editorial "Next Learning Action" Spotlight */}
      <section className="border-l-4 border-crimson-700 border border-rule bg-paper p-6">
        <div className="flex flex-wrap items-start justify-between gap-6">
          <div className="max-w-2xl">
            <p className="font-mono text-[11px] font-semibold uppercase tracking-wider text-crimson-700">
              Immediate Next Academic Requirement
            </p>
            <h2 className="mt-1 font-serif text-2xl font-bold text-oxford-900">
              CS-301 · Chapter III: Balanced Search Trees &amp; Rotations
            </h2>
            <p className="mt-2 text-sm leading-relaxed text-graphite">
              You have completed the conceptual reading and passed the Chapter III Quiz (88%). Submit
              a passing Java 21 solution in <code className="font-mono text-xs">Main.java</code> to
              unlock Chapter IV: Priority Queues &amp; Binary Heaps.
            </p>
          </div>

          <div className="flex flex-col gap-2.5 sm:min-w-[260px]">
            <div className="flex items-center justify-between border border-sage-200 bg-sage-50 px-3 py-2 text-xs">
              <span className="inline-flex items-center gap-1.5 font-semibold text-sage-700">
                <CheckCircle2 className="h-4 w-4" aria-hidden="true" />
                Quiz Assessment
              </span>
              <span className="font-mono font-semibold text-sage-700">PASSED · 88%</span>
            </div>
            <div className="flex items-center justify-between border border-ochre-200 bg-ochre-50 px-3 py-2 text-xs">
              <span className="inline-flex items-center gap-1.5 font-semibold text-ochre-700">
                <Clock className="h-4 w-4" aria-hidden="true" />
                Java Coding Test
              </span>
              <span className="font-mono font-semibold text-ochre-700">PENDING</span>
            </div>
            <button
              type="button"
              onClick={() => onNavigate('workspace')}
              className="mt-1 inline-flex items-center justify-center gap-2 rounded-sm bg-oxford-900 px-4 py-2 text-xs font-semibold text-ivory hover:bg-oxford-800"
            >
              <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
              Open Coding Laboratory
            </button>
          </div>
        </div>
      </section>

      {/* Split Syllabus Ledger & Recent Evaluations */}
      <div className="grid gap-8 lg:grid-cols-12">
        <section className="space-y-4 lg:col-span-8">
          <h2 className="border-b border-rule pb-2 font-serif text-xl font-semibold text-oxford-900">
            Enrolled Courses &amp; Chapter Progression
          </h2>
          <div className="divide-y divide-rule border border-rule bg-paper">
            {[
              {
                code: 'CS-301',
                title: 'Data Structures and Algorithms',
                chapter: 'Ch. III · Balanced Search Trees',
                completed: '2 of 5 Chapters Unlocked & Passed',
                pct: 40,
                quiz: 'Ch. III Passed (88%)',
                coding: 'Ch. III Pending',
              },
              {
                code: 'CS-304',
                title: 'Database Management Systems',
                chapter: 'Ch. IV · BCNF & Conflict Serializability',
                completed: '3 of 5 Chapters Unlocked & Passed',
                pct: 60,
                quiz: 'Ch. IV Due Dec 06',
                coding: 'Ch. IV Locked until Quiz',
              },
              {
                code: 'CS-202',
                title: 'Object-Oriented Programming',
                chapter: 'Ch. V · Concurrency & Executor Pools',
                completed: '5 of 6 Chapters Unlocked & Passed',
                pct: 83,
                quiz: 'Ch. V Passed (94%)',
                coding: 'Ch. V Passed (100/100)',
              },
            ].map((course) => (
              <div key={course.code} className="p-5">
                <div className="flex flex-wrap items-start justify-between gap-4">
                  <div>
                    <p className="font-mono text-xs font-semibold text-crimson-700">{course.code}</p>
                    <h3 className="font-serif text-lg font-bold text-oxford-900">{course.title}</h3>
                    <p className="mt-1 text-xs text-graphite">Current Focus: {course.chapter}</p>
                  </div>
                  <button
                    type="button"
                    onClick={() => onNavigate('workspace')}
                    className="rounded-sm border border-ruleDark bg-ivory px-3 py-1.5 text-xs font-semibold text-oxford-900 hover:bg-parchment"
                  >
                    Enter Folio →
                  </button>
                </div>

                <div className="mt-4">
                  <div className="flex flex-wrap justify-between gap-2 text-xs">
                    <span className="text-graphite">{course.completed}</span>
                    <span className="font-mono text-oxford-900 tabular-nums">{course.pct}%</span>
                  </div>
                  <div className="mt-1.5 h-1.5 w-full bg-parchment">
                    <div className="h-full bg-oxford-900" style={{ width: `${course.pct}%` }} />
                  </div>
                  <div className="mt-2.5 flex flex-wrap gap-4 font-mono text-[11px] text-ash">
                    <span>Quiz: {course.quiz}</span>
                    <span>·</span>
                    <span>Java Lab: {course.coding}</span>
                  </div>
                </div>
              </div>
            ))}
          </div>
        </section>

        <aside className="space-y-6 lg:col-span-4 lg:border-l lg:border-rule lg:pl-7">
          <div>
            <h2 className="border-b border-rule pb-2 font-serif text-lg font-semibold text-oxford-900">
              Recent Graded Results
            </h2>
            <ul className="mt-4 divide-y divide-rule border border-rule bg-paper">
              {[
                { title: 'CS-301 Ch. III MCQ Quiz', status: 'PASSED · 88%', date: 'Dec 03' },
                { title: 'CS-202 Ch. V Java Pool Lab', status: 'PASSED · 100/100', date: 'Dec 02' },
                { title: 'CS-304 Ch. III SQL Index Quiz', status: 'PASSED · 81%', date: 'Nov 30' },
              ].map((res) => (
                <li key={res.title} className="flex items-center justify-between gap-2 p-3.5 text-xs">
                  <div>
                    <p className="font-semibold text-charcoal">{res.title}</p>
                    <p className="text-[11px] text-ash">{res.date}</p>
                  </div>
                  <span className="font-mono font-semibold text-sage-700">{res.status}</span>
                </li>
              ))}
            </ul>
          </div>

          <div className="border border-rule bg-parchment/50 p-4">
            <p className="flex items-center gap-1.5 text-xs font-semibold text-oxford-900">
              <FileText className="h-4 w-4" aria-hidden="true" />
              Upcoming Calendar
            </p>
            <p className="mt-2 text-xs text-graphite">
              Dec 06 · CS-304 Chapter IV Quiz &amp; Relational Lab deadline (23:59 IST)
            </p>
          </div>
        </aside>
      </div>
    </div>
  );
}