import { useState } from 'react';
import { CheckCircle2, Lock, Play, RotateCcw, Terminal } from 'lucide-react';
import { CHAPTER_NODES, JAVA_EDITOR_SAMPLE } from '../data/demoData';

export function CourseWorkspaceScreen() {
  const [selectedChapter, setSelectedChapter] = useState(3);
  const [centerTab, setCenterTab] = useState<'problem' | 'guide' | 'quiz'>('problem');
  const [code, setCode] = useState(JAVA_EDITOR_SAMPLE);
  const [execState, setExecState] = useState<'COMPLETED_PASS' | 'COMPLETED_FAIL'>('COMPLETED_PASS');

  return (
    <div className="space-y-3">
      {/* Top Dual-Gate Status Bar */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded border border-steel bg-surface px-4 py-2.5">
        <div>
          <div className="flex items-center gap-2">
            <span className="font-mono text-xs font-bold text-enterprise-700">CS-301</span>
            <h1 className="text-sm font-bold text-ink">
              Data Structures and Algorithms · Chapter {selectedChapter}: Balanced AVL Trees
            </h1>
          </div>
          <p className="text-[11px] text-inkSub">
            Dual-Gate Requirement: Pass <strong>both</strong> Chapter 3 Quiz (88% ✓) and Java 21
            Coding Test (≥ 70%) to unlock Chapter 4.
          </p>
        </div>
        <span className="rounded border border-steel bg-mist px-2.5 py-1 font-mono text-[10px] font-semibold text-inkSub">
          WORKBENCH MOCKUP · EXECUTION SIMULATED
        </span>
      </div>

      {/* 3-Pane IDE Workbench Layout */}
      <div className="grid gap-3 lg:grid-cols-12">
        {/* Pane 1: Chapter Tree */}
        <aside className="rounded border border-steel bg-surface p-3 lg:col-span-3">
          <p className="font-mono text-[10px] font-bold uppercase tracking-wider text-inkMuted">
            Chapter Progression Tree
          </p>
          <div className="mt-2.5 space-y-1.5">
            {CHAPTER_NODES.map((ch) => {
              const active = ch.id === selectedChapter;
              return (
                <button
                  key={ch.id}
                  type="button"
                  disabled={ch.status === 'LOCKED'}
                  onClick={() => setSelectedChapter(ch.id)}
                  className={`w-full rounded border p-2.5 text-left text-xs transition-colors ${
                    ch.status === 'LOCKED'
                      ? 'cursor-not-allowed border-steel/60 bg-mist/60 opacity-75'
                      : active
                        ? 'border-enterprise-600 bg-enterprise-50/70'
                        : 'border-steel bg-surface hover:bg-tint/40'
                  }`}
                >
                  <div className="flex items-center justify-between">
                    <span className="font-semibold text-ink">{ch.title}</span>
                    {ch.status === 'COMPLETED' ? (
                      <CheckCircle2 className="h-3.5 w-3.5 shrink-0 text-tealOps-700" />
                    ) : ch.status === 'LOCKED' ? (
                      <Lock className="h-3.5 w-3.5 shrink-0 text-inkMuted" />
                    ) : (
                      <span className="h-2 w-2 rounded-full bg-enterprise-600" />
                    )}
                  </div>
                  <div className="mt-1 flex gap-2 font-mono text-[10px] text-inkMuted">
                    <span>Quiz: {ch.quiz}</span>
                    <span>·</span>
                    <span>Code: {ch.code}</span>
                  </div>
                </button>
              );
            })}
          </div>
        </aside>

        {/* Pane 2: Material / Quiz / Problem Specification */}
        <section className="flex flex-col rounded border border-steel bg-surface lg:col-span-4">
          <div className="flex border-b border-steel bg-mist px-2 pt-1.5">
            {(
              [
                ['problem', 'Problem & I/O'],
                ['guide', 'Study Guide'],
                ['quiz', 'Quiz (88% ✓)'],
              ] as const
            ).map(([k, lbl]) => (
              <button
                key={k}
                type="button"
                onClick={() => setCenterTab(k)}
                className={`border-b-2 px-3 py-2 text-xs font-semibold ${
                  centerTab === k
                    ? 'border-enterprise-700 bg-surface text-enterprise-700'
                    : 'border-transparent text-inkSub hover:text-ink'
                }`}
              >
                {lbl}
              </button>
            ))}
          </div>

          <div className="flex-1 space-y-4 p-4 text-xs">
            {centerTab === 'problem' ? (
              <>
                <div>
                  <span className="font-mono text-[10px] font-semibold text-enterprise-700">
                    TEST ID: AVL-PREORDER · TIME LIMIT: 1000 MS
                  </span>
                  <h2 className="mt-1 text-sm font-bold text-ink">
                    Insert &amp; Serialize Balanced AVL Tree
                  </h2>
                  <p className="mt-1.5 leading-relaxed text-inkSub">
                    Read integer <code className="font-mono">N</code> followed by{' '}
                    <code className="font-mono">N</code> keys. Perform standard AVL insertions (LL,
                    RR, LR, RL rotations) and print the final preorder traversal on stdout.
                  </p>
                </div>

                <div className="rounded border border-steel bg-mist p-3 font-mono text-[11px]">
                  <p className="font-semibold text-inkSub">Sample Input #1</p>
                  <pre className="mt-1 text-ink">5{'\n'}10 20 30 40 50</pre>
                  <p className="mt-2 font-semibold text-inkSub">Expected Output #1</p>
                  <pre className="mt-1 font-semibold text-tealOps-700">20 10 40 30 50</pre>
                </div>

                <div className="rounded border border-steel bg-mist p-3 font-mono text-[11px]">
                  <p className="font-semibold text-inkSub">Sample Input #2</p>
                  <pre className="mt-1 text-ink">3{'\n'}30 10 20</pre>
                  <p className="mt-2 font-semibold text-inkSub">Expected Output #2</p>
                  <pre className="mt-1 font-semibold text-tealOps-700">20 10 30</pre>
                </div>
              </>
            ) : centerTab === 'guide' ? (
              <div className="space-y-3 leading-relaxed text-inkSub">
                <h2 className="text-sm font-bold text-ink">Chapter 3 Reading: Rotations</h2>
                <p>
                  Maintain node heights bottom-up after recursive BST insertion. Recompute balance
                  factor <code className="font-mono">bf = height(left) - height(right)</code>.
                </p>
                <p>
                  When <code className="font-mono">bf &gt; 1</code> and inserted key exceeds left
                  child key, perform Left-Right double rotation in <code className="font-mono">O(1)</code>.
                </p>
              </div>
            ) : (
              <div className="space-y-3">
                <div className="flex items-center justify-between rounded border border-tealOps-200 bg-tealOps-50 p-2.5 text-tealOps-700">
                  <span className="font-semibold">Chapter 3 Quiz Passed</span>
                  <span className="font-mono font-bold">88% (Pass ≥ 75%)</span>
                </div>
                <p className="text-inkSub">
                  4/5 conceptual items verified on AVL height bounds and rotation counts.
                </p>
              </div>
            )}
          </div>
        </section>

        {/* Pane 3: Java Editor + Bottom Console Feedback */}
        <section className="flex flex-col rounded border border-steel bg-surface lg:col-span-5">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-steel bg-mist px-3 py-2">
            <div className="flex items-center gap-2 font-mono text-xs">
              <span className="rounded bg-ink px-2 py-0.5 text-[10px] font-semibold text-white">
                Main.java
              </span>
              <span className="text-inkMuted">Java 21</span>
            </div>
            <div className="flex gap-1.5">
              <button
                type="button"
                onClick={() => setCode(JAVA_EDITOR_SAMPLE)}
                className="inline-flex items-center gap-1 rounded border border-steelStrong bg-surface px-2.5 py-1 text-[11px] font-medium text-inkSub hover:bg-tint"
              >
                <RotateCcw className="h-3 w-3" /> Reset
              </button>
              <button
                type="button"
                onClick={() =>
                  setExecState((s) =>
                    s === 'COMPLETED_PASS' ? 'COMPLETED_FAIL' : 'COMPLETED_PASS',
                  )
                }
                className="inline-flex items-center gap-1 rounded bg-enterprise-700 px-3 py-1 text-[11px] font-semibold text-white hover:bg-enterprise-800"
              >
                <Play className="h-3 w-3" /> Toggle Run Result
              </button>
            </div>
          </div>

          <textarea
            aria-label="Main.java enterprise editor"
            value={code}
            onChange={(e) => setCode(e.target.value)}
            rows={13}
            spellCheck={false}
            className="w-full resize-none bg-surface p-3 font-mono text-[11px] leading-relaxed text-ink focus:outline-none"
          />

          {/* Docked Test-Case & Execution Result Panel */}
          <div className="border-t border-steel bg-mist/80 p-3">
            <div className="flex items-center justify-between">
              <span className="inline-flex items-center gap-1.5 font-mono text-[11px] font-bold text-ink">
                <Terminal className="h-3.5 w-3.5 text-enterprise-700" aria-hidden="true" />
                EXECUTION STATUS: {execState === 'COMPLETED_PASS' ? 'PASSED' : 'FAILED'}
              </span>
              <span
                className={`rounded border px-2 py-0.5 font-mono text-[10px] font-bold ${
                  execState === 'COMPLETED_PASS'
                    ? 'border-tealOps-200 bg-tealOps-50 text-tealOps-700'
                    : 'border-red-200 bg-red-50 text-red-700'
                }`}
              >
                {execState === 'COMPLETED_PASS' ? 'SCORE 100 / 100 · CH. 4 UNLOCKED' : 'SCORE 40 / 100 · RETRY'}
              </span>
            </div>

            <div className="mt-2 grid gap-1.5 font-mono text-[10px]">
              <div className="flex justify-between rounded border border-tealOps-200 bg-surface px-2.5 py-1.5 text-tealOps-700">
                <span>Public #1 · Output matches "20 10 40 30 50"</span>
                <span>PASS · 14 ms</span>
              </div>
              <div
                className={`flex justify-between rounded border px-2.5 py-1.5 ${
                  execState === 'COMPLETED_PASS'
                    ? 'border-tealOps-200 bg-surface text-tealOps-700'
                    : 'border-red-200 bg-red-50 text-red-700'
                }`}
              >
                <span>Hidden Grading Suite (Inputs &amp; Outputs Withheld)</span>
                <span>{execState === 'COMPLETED_PASS' ? '3 / 3 PASSED' : '0 / 3 PASSED'}</span>
              </div>
            </div>
          </div>
        </section>
      </div>
    </div>
  );
}