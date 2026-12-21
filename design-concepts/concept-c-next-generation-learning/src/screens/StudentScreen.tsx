import { ArrowRight, CheckCircle2, Clock, Code2, Trophy } from 'lucide-react';
import { PATHWAY_COURSES, type ScreenKey } from '../data/demoData';

export function StudentScreen({ onNavigate }: { onNavigate: (screen: ScreenKey) => void }) {
  const radius = 34;
  const circumference = 2 * Math.PI * radius;
  const dashOffset = circumference - 0.64 * circumference;

  return (
    <div className="space-y-6">
      {/* Hero Next-Action Learning Journey Card */}
      <section className="rounded-2xl border border-iris-100 bg-surface p-6 shadow-sm">
        <div className="flex flex-wrap items-center justify-between gap-6">
          <div className="flex flex-wrap items-center gap-5">
            <svg width="88" height="88" viewBox="0 0 88 88" className="shrink-0" aria-hidden="true">
              <circle cx="44" cy="44" r={radius} fill="none" stroke="#EEF2FF" strokeWidth="8" />
              <circle
                cx="44"
                cy="44"
                r={radius}
                fill="none"
                stroke="#4F46E5"
                strokeWidth="8"
                strokeLinecap="round"
                strokeDasharray={circumference}
                strokeDashoffset={dashOffset}
                transform="rotate(-90 44 44)"
              />
              <text
                x="44"
                y="49"
                textAnchor="middle"
                fontSize="16"
                fontWeight="700"
                fill="#111827"
                fontFamily="Space Grotesk, sans-serif"
              >
                64%
              </text>
            </svg>

            <div>
              <span className="inline-block rounded-full bg-iris-50 px-3 py-0.5 text-[11px] font-semibold text-iris-700">
                Recommended Next Step · CS-301
              </span>
              <h1 className="mt-1.5 font-display text-2xl font-bold tracking-tight text-graphite">
                Chapter 3: Balanced Search Trees &amp; AVL Labs
              </h1>
              <p className="mt-1 text-sm text-slateText">
                Complete the Java 21 AVL Preorder Lab to finish Chapter 3 and unlock Chapter 4: Binary Heaps.
              </p>

              <div className="mt-3 flex flex-wrap gap-2.5 text-xs">
                <span className="inline-flex items-center gap-1.5 rounded-full border border-mint-200 bg-mint-50 px-3 py-1 font-semibold text-mint-700">
                  <CheckCircle2 className="h-3.5 w-3.5" aria-hidden="true" />
                  Quiz Gate Passed (88%)
                </span>
                <span className="inline-flex items-center gap-1.5 rounded-full border border-amberPulse-200 bg-amberPulse-50 px-3 py-1 font-semibold text-amberPulse-700">
                  <Clock className="h-3.5 w-3.5" aria-hidden="true" />
                  Java Coding Gate Pending
                </span>
              </div>
            </div>
          </div>

          <button
            type="button"
            onClick={() => onNavigate('workspace')}
            className="inline-flex items-center gap-2 rounded-xl bg-iris-600 px-5 py-3 text-sm font-semibold text-white hover:bg-iris-700"
          >
            <Code2 className="h-4 w-4" aria-hidden="true" />
            Launch Coding Studio
            <ArrowRight className="h-4 w-4" aria-hidden="true" />
          </button>
        </div>
      </section>

      {/* Visual Course Pathway Cards */}
      <section aria-labelledby="courses-heading" className="space-y-3">
        <div className="flex items-center justify-between">
          <h2 id="courses-heading" className="font-display text-lg font-bold text-graphite">
            Your Enrolled Learning Pathways
          </h2>
          <span className="text-xs font-medium text-mutedText">Dual-gate progression active</span>
        </div>

        <div className="grid gap-4 md:grid-cols-3">
          {PATHWAY_COURSES.map((c) => (
            <article
              key={c.code}
              className="flex flex-col justify-between rounded-2xl border border-stroke bg-surface p-5"
            >
              <div>
                <div className="flex items-center justify-between">
                  <span className="rounded-lg bg-wash px-2.5 py-1 font-mono text-xs font-semibold text-iris-700">
                    {c.code}
                  </span>
                  <span className="font-display text-sm font-bold text-graphite tabular-nums">
                    {c.percentComplete}%
                  </span>
                </div>
                <h3 className="mt-3 font-display text-base font-bold text-graphite">{c.title}</h3>
                <p className="mt-1 text-xs text-slateText">{c.currentChapter}</p>

                {/* Chapter Node Progress Strip */}
                <div className="mt-4 flex items-center gap-1.5">
                  {c.chapters.map((st, idx) => (
                    <div
                      key={idx}
                      className={`h-2 flex-1 rounded-full ${
                        st === 'DONE'
                          ? 'bg-mint-600'
                          : st === 'ACTIVE'
                            ? 'bg-iris-600'
                            : 'bg-wash'
                      }`}
                    />
                  ))}
                </div>
              </div>

              <div className="mt-5 flex items-center justify-between border-t border-stroke pt-3.5 text-xs">
                <span className="font-mono text-[11px] text-slateText">
                  Quiz: {c.quizGate} · Code: {c.codingGate}
                </span>
                <button
                  type="button"
                  onClick={() => onNavigate('workspace')}
                  className="font-semibold text-iris-600 hover:underline"
                >
                  Open →
                </button>
              </div>
            </article>
          ))}
        </div>
      </section>

      {/* Recent Results & Upcoming Activity */}
      <div className="grid gap-4 md:grid-cols-2">
        <div className="rounded-2xl border border-stroke bg-surface p-5">
          <h2 className="inline-flex items-center gap-2 font-display text-base font-bold text-graphite">
            <Trophy className="h-4 w-4 text-mint-600" aria-hidden="true" />
            Recent Verified Achievements
          </h2>
          <ul className="mt-3 space-y-2.5 text-xs">
            <li className="flex justify-between rounded-xl bg-alabaster px-3.5 py-2.5">
              <span className="font-semibold text-graphite">CS-301 · Ch 3 Conceptual Quiz</span>
              <span className="font-mono font-bold text-mint-700">88% PASSED</span>
            </li>
            <li className="flex justify-between rounded-xl bg-alabaster px-3.5 py-2.5">
              <span className="font-semibold text-graphite">CS-202 · Ch 5 Executor Lab</span>
              <span className="font-mono font-bold text-mint-700">100/100 PASSED</span>
            </li>
          </ul>
        </div>

        <div className="rounded-2xl border border-stroke bg-surface p-5">
          <h2 className="font-display text-base font-bold text-graphite">Upcoming Academic Milestones</h2>
          <ul className="mt-3 space-y-2.5 text-xs">
            <li className="flex justify-between rounded-xl bg-alabaster px-3.5 py-2.5">
              <span className="font-semibold text-graphite">CS-301 Ch 3 Java AVL Lab</span>
              <span className="font-mono font-semibold text-amberPulse-700">Required to unlock Ch 4</span>
            </li>
            <li className="flex justify-between rounded-xl bg-alabaster px-3.5 py-2.5">
              <span className="font-semibold text-graphite">CS-304 Ch 4 Normalization Quiz</span>
              <span className="font-mono text-slateText">Due Dec 06</span>
            </li>
          </ul>
        </div>
      </div>
    </div>
  );
}